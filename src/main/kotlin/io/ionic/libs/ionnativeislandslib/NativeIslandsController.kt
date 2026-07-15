package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The islands runtime behind any bridge: owns the container, island instances, and
 * lifecycle state; parses layout/animation/reposition payloads; dispatches commands with
 * the security policy; and emits native→web events through the injected sink. The
 * Capacitor and Cordova plugin classes are thin marshalling shells over this type — one
 * runtime, two transports.
 */
class NativeIslandsController(
    private val security: NIBridgeSecurity,
    private val events: (event: String, payload: JSONObject) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var container: NativeIslandsContainer? = null
    private val islands = HashMap<String, NativeIsland>()
    private val lifecycleState = NIIslandLifecycleState<Map<String, Any?>>()

    private var webViewRef = WeakReference<WebView>(null)
    private var activityRef = WeakReference<Activity>(null)

    /** Record the host references; call at plugin load and before layout marshalling. */
    fun bind(webView: WebView?, activity: Activity?) {
        if (webView != null) webViewRef = WeakReference(webView)
        if (activity != null) activityRef = WeakReference(activity)
    }

    // MARK: container

    /** Idempotent Path-A install: wraps the WebView in the container (WebView on top of the
     *  island hosts). Self-no-ops until the WebView is parented; retried from applyLayout. */
    fun ensureContainer() {
        if (container != null) return
        val wv = webViewRef.get() ?: return
        val parent = wv.parent as? ViewGroup ?: return
        val c = NativeIslandsContainer(wv.context)
        val index = parent.indexOfChild(wv)
        val lp = wv.layoutParams
        parent.removeView(wv)
        c.addView(wv)
        parent.addView(c, index, lp)
        c.attach(wv)
        NIStartupTrace.mark("containerInstalled")
        // BATTERY: islands pause live sensors while scrolled offscreen (container reports changes).
        c.onIslandVisibility = { id, visible -> islands[id]?.setViewportVisible(visible) }
        container = c
    }

    // MARK: layout operations (inputs are the bridge's JSON payloads)

    fun applyLayout(componentsArr: JSONArray, orderArr: JSONArray, excludeObj: JSONObject) {
        NIStartupTrace.mark("firstApplyLayout")
        val parsedComponents = ArrayList<IslandComponentK>()
        for (i in 0 until componentsArr.length()) {
            val o = componentsArr.getJSONObject(i)
            parsedComponents.add(
                IslandComponentK(
                    o.optString("id"), o.optString("type"), rectFrom(o.optJSONObject("rect")),
                    o.optInt("z"), o.optBoolean("interactive"), o.optBoolean("active"),
                    o.optBoolean("overlay"), o.optBoolean("fixedPos"),
                )
            )
        }
        val order = ArrayList<String>()
        for (i in 0 until orderArr.length()) order.add(orderArr.getString(i))
        val exclude = HashMap<String, List<IslandRectK>>()
        val excludeKeys = excludeObj.keys()
        while (excludeKeys.hasNext()) {
            val key = excludeKeys.next()
            val arr = excludeObj.optJSONArray(key) ?: continue
            val rects = ArrayList<IslandRectK>()
            for (i in 0 until arr.length()) rectFrom(arr.optJSONObject(i))?.let { rects.add(it) }
            exclude[key] = rects
        }

        mainHandler.post {
            val components = ArrayList<IslandComponentK>()
            for (component in parsedComponents) {
                if (!lifecycleState.registerType(component.id, component.type)) {
                    reportIslandErrorOnMain(component.id, "invalid_request: ledger type does not match the command registration")
                    continue
                }
                // Create on FIRST ACTIVATION: hidden-tab engines must not tax page boot. Keeping
                // identity, factory creation, and pending-command drain on main removes
                // cross-thread HashMap races between bridge calls and T1 dispatch.
                if (component.active) {
                    try {
                        val custom = NativeIslandsRegistry.entry(component.type)
                        security.validateActivation(component.type, currentOrigin(), custom?.capability)
                        ensureIslandOnMain(component.id, component.type, custom)
                    } catch (error: NIBridgeSecurityError) {
                        reportIslandErrorOnMain(component.id, "${error.code}: ${error.message}")
                    } catch (_: Exception) {
                        reportIslandErrorOnMain(component.id, "internal_error: activation validation failed")
                    }
                }
                components.add(component)
            }
            val liveIds = components.mapTo(HashSet()) { it.id }
            val iterator = islands.entries.iterator()
            while (iterator.hasNext()) {
                val (id, island) = iterator.next()
                if (id in liveIds) continue
                if (NativeIslandsRegistry.isPersistent(lifecycleState.type(id))) {
                    if (!lifecycleState.isAwaitingAdoption(id)) island.onPause()
                    lifecycleState.markAwaitingAdoption(id)
                } else {
                    island.onDestroy()
                    iterator.remove()
                    lifecycleState.removeType(id)
                    container?.removeIsland(id)
                }
            }
            ensureContainer()
            container?.applyLedger(components, order, exclude)
            // Zero active islands → opaque WebView (no full-screen alpha blend to pay).
            container?.setCompositingActive(components.any { it.active })
        }
    }

    fun animateLayout(animations: JSONArray) {
        val tracks = ArrayList<IslandAnimationTrackK>()
        for (i in 0 until animations.length()) {
            val item = animations.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val duration = item.optDouble("durationMs", 0.0).toLong()
            val frameArray = item.optJSONArray("frames") ?: continue
            val frames = ArrayList<IslandAnimationFrameK>()
            for (j in 0 until frameArray.length()) {
                val frame = frameArray.optJSONObject(j) ?: continue
                val rect = rectFrom(frame.optJSONObject("rect")) ?: continue
                frames.add(IslandAnimationFrameK(frame.optDouble("at", 0.0).toFloat(), rect))
            }
            val exclusions = ArrayList<IslandAnimationExclusionK>()
            val exclusionArray = item.optJSONArray("exclusionTargets") ?: JSONArray()
            for (j in 0 until exclusionArray.length()) {
                val target = exclusionArray.optJSONObject(j) ?: continue
                val island = target.optString("island")
                val index = target.optInt("index", -1)
                if (island.isNotBlank() && index >= 0) exclusions.add(IslandAnimationExclusionK(island, index))
            }
            if (id.isNotBlank() && duration in 1..30_000 && frames.size in 2..121) {
                tracks.add(IslandAnimationTrackK(id, duration, frames, exclusions))
            }
        }
        mainHandler.post { container?.animateLayout(tracks) }
    }

    /** Drag fast-path: reposition islands by pure translation, no full ledger re-apply. */
    fun reposition(movesObj: JSONObject) {
        val moves = HashMap<String, Pair<Float, Float>>()
        val keys = movesObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val o = movesObj.optJSONObject(k) ?: continue
            moves[k] = Pair(o.optDouble("x").toFloat(), o.optDouble("y").toFloat())
        }
        mainHandler.post { container?.reposition(moves) }
    }

    /** Page navigation/reload: the incoming page's runtime calls this FIRST so islands from
     *  the previous document never linger behind the new one. Persistent-type engines pause
     *  and await adoption instead of dying. */
    fun reset() {
        mainHandler.post {
            val kept = HashSet<String>()
            val it = islands.entries.iterator()
            while (it.hasNext()) {
                val (id, island) = it.next()
                if (NativeIslandsRegistry.isPersistent(lifecycleState.type(id))) {
                    island.onPause()
                    kept.add(id)
                } else {
                    island.onDestroy()
                    lifecycleState.removeType(id)
                    it.remove()
                }
            }
            lifecycleState.reset(keeping = kept)
            container?.removeAllIslands(keep = kept)
        }
    }

    // MARK: command dispatch

    /** The one command dispatcher — shared by every transport (Capacitor call, T1 virtual
     *  HTTP, Cordova exec), so a command behaves identically whichever carried it.
     *  Completes on main. */
    /** Publish the dispatcher on the virtual-HTTP endpoint (T1): commands arriving as
     *  `fetch()` on the intercepted origin route into the same dispatch (and answer with
     *  canonical wire JSON) as every other transport. Host apps own WebView interception;
     *  this only installs the router. */
    fun installVirtualHttpRouter() {
        NIVirtualHttp.commandRouter = { version, contractDigest, island, type, method, params, origin, respond ->
            dispatchCommand(version, contractDigest, island, type, method, params, origin) { result ->
                respond(NIWireCodec.encodeToString(result))
            }
        }
    }

    fun dispatchCommand(
        version: Int, contractDigest: String, island: String, requestedType: String,
        method: String, params: Map<String, Any?>, origin: String?,
        complete: (JSONObject) -> Unit,
    ) {
        mainHandler.post {
            val registeredType = lifecycleState.type(island)
            if (registeredType != null && registeredType != requestedType) {
                complete(JSONObject().put("code", "invalid_request").put("error", "island type does not match registered ledger type"))
                return@post
            }
            val type = requestedType
            val custom = NativeIslandsRegistry.entry(type)
            try {
                security.validateCommand(
                    version, contractDigest, island, type, method, params, origin,
                    custom?.allowedCommands, custom?.capability,
                    custom?.permission, custom?.commandPermissions,
                )
            } catch (error: NIBridgeSecurityError) {
                complete(JSONObject().put("code", error.code).put("error", error.message))
                return@post
            } catch (_: Exception) {
                complete(JSONObject().put("code", "internal_error").put("error", "command validation failed"))
                return@post
            }
            // A rejected command must never reserve/poison an island id. Register only after
            // the complete security policy accepts it.
            lifecycleState.registerType(island, requestedType)

            if (island == "__page" && type == "__page" && method == "setBackdrop") {
                (params["color"] as? String)?.let { container?.setBackdrop(it) }
                complete(JSONObject().put("value", true))
                return@post
            }
            val target = islands[island]
            // Value-returning commands (a capture, a measurement) resolve when ready.
            if (target is NativeIslandResponding) {
                val handled = target.command(method, params) { result ->
                    val ret = JSONObject()
                    if (result != null) {
                        for ((k, v) in result) ret.put(k, v ?: JSONObject.NULL)
                    }
                    try {
                        security.validateResponse(ret)
                        complete(ret)
                    } catch (error: NIBridgeSecurityError) {
                        complete(JSONObject().put("code", error.code).put("error", error.message))
                    }
                }
                if (handled) return@post
            }
            if (target != null) {
                try {
                    target.command(method, params)
                } catch (error: Throwable) {
                    complete(JSONObject().put("code", "handler_failed").put("error", error.message ?: "native command handler failed"))
                    return@post
                }
            } else if (lifecycleState.isErrored(island)) {
                // This island's mount already failed. Answering with an error makes the failure
                // DETERMINISTIC: the element's mountCommand rejects → degradeToFallback,
                // independent of the one-shot `islandError` event's delivery.
                complete(JSONObject().put("code", "handler_failed").put("error", "mount_failed: island $island has no native side"))
                return@post
            } else {
                lifecycleState.buffer(island, method, params)
            }
            complete(JSONObject().put("value", JSONObject.NULL))
        }
    }

    // MARK: island creation

    private fun ensureIslandOnMain(
        id: String,
        type: String,
        custom: NIIslandFactoryRegistry.Entry<(Context, Activity) -> NativeIsland>?,
    ) {
        islands[id]?.let { existing ->
            // persistent island adopted by a new page: resume it and drain the fresh page's
            // buffered commands (its mount command is a no-op on the already-started island)
            if (lifecycleState.consumeAdoption(id)) existing.onResume()
            lifecycleState.drain(id).forEach { existing.command(it.method, it.payload) }
            return
        }
        val webView = webViewRef.get()
        val activity = activityRef.get()
        val factory: (() -> NativeIsland)? =
            if (custom != null && webView != null && activity != null) {
                { custom.factory(webView.context, activity) }
            } else null
        val island = when (val construction = NIFactoryConstruction.run(factory)) {
            is NIFactoryConstruction.Created -> construction.value
            NIFactoryConstruction.Missing -> {
                // B5 native half: version-skew/unknown types become explicit web fallback.
                reportIslandErrorOnMain(id, "unknown_type:$type")
                return
            }
            is NIFactoryConstruction.Failed -> {
                // Do not expose an app exception message across the bridge; its class is enough
                // for diagnosis. A fallible factory may log private detail natively first.
                reportIslandErrorOnMain(id, "handler_failed: factory_failed:$type:${construction.errorType}")
                return
            }
        }
        islands[id] = island
        lifecycleState.registerType(id, type)
        // Native→web events: the sink injects the island id, so every payload satisfies the
        // `{island, ...payload}` envelope regardless of what the island emits.
        if (island is NativeIslandEventEmitting) {
            island.eventSink = { event, payload ->
                val data = JSONObject()
                data.put("island", id)
                for ((k, v) in payload) data.put(k, v ?: JSONObject.NULL)
                events(event, data)
            }
        }
        ensureContainer()
        val accessibilityOwner = custom?.accessibilityOwner
            ?: NIBridgeContract.ACCESSIBILITY_OWNERS[type]
            ?: "web"
        container?.registerIsland(id, island.view, island.overlay, accessibilityOwner)
        island.onResume() // the activity is already resumed by first-layout time
        lifecycleState.drain(id).forEach { island.command(it.method, it.payload) }
    }

    private fun reportIslandErrorOnMain(id: String, reason: String) {
        if (lifecycleState.markErrored(id)) {
            events("islandError", JSONObject().put("island", id).put("reason", reason))
        }
    }

    /** Per-island event emission for islands that outlive a sink (persistent engines). */
    fun emit(island: String, event: String, payload: JSONObject) {
        payload.put("island", island)
        events(event, payload)
    }

    // MARK: captures + diagnostics

    /** Capture the COMPOSED scene — islands + transparent WebView as actually rendered.
     *  PixelCopy is the sanctioned window capture that INCLUDES SurfaceView (map) and
     *  TextureView (camera) content — a software draw would render them black. */
    fun captureScene(complete: (JSONObject) -> Unit) {
        mainHandler.post {
            val c = container
            val act = activityRef.get()
            if (c == null || act == null || c.width < 2 || c.height < 2) { complete(JSONObject()); return@post }
            // Window PixelCopy exists from API 26; older devices answer the debug
            // capture with an empty result instead of a scene.
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
                complete(JSONObject())
                return@post
            }
            val loc = IntArray(2)
            c.getLocationInWindow(loc)
            val rect = android.graphics.Rect(loc[0], loc[1], loc[0] + c.width, loc[1] + c.height)
            val scale = minOf(1f, 800f / maxOf(c.width, c.height))
            val bmp = Bitmap.createBitmap(
                (c.width * scale).toInt().coerceAtLeast(1),
                (c.height * scale).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            try {
                android.view.PixelCopy.request(act.window, rect, bmp, { result ->
                    if (result == android.view.PixelCopy.SUCCESS) {
                        // encode OFF-MAIN: on-main JPEG encoding causes visible device lag
                        Thread {
                            val out = java.io.ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 55, out)
                            complete(JSONObject().put(
                                "value",
                                "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP),
                            ))
                        }.start()
                    } else {
                        complete(JSONObject())
                    }
                }, mainHandler)
            } catch (e: Exception) {
                complete(JSONObject())
            }
        }
    }

    /** Per-island view snapshots (never the window → feedback-immune). */
    fun captureIslands(complete: (JSONArray) -> Unit) {
        mainHandler.post {
            val targets = islands.entries.toList()
            if (targets.isEmpty()) { complete(JSONArray()); return@post }
            val out = JSONArray()
            var remaining = targets.size
            fun done() {
                remaining--
                if (remaining == 0) complete(out)
            }
            // STAGGERED: one island per main-loop message, so UI frames interleave between
            // captures instead of eating one long main-thread burst per tick.
            fun captureAt(index: Int) {
                if (index >= targets.size) return
                val (id, island) = targets[index]
                island.captureView { bmp ->
                    if (bmp != null) {
                        Thread {
                            try {
                                val outS = java.io.ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 60, outS)
                                val o = JSONObject()
                                o.put("island", id)
                                o.put("frame", "data:image/jpeg;base64," + android.util.Base64.encodeToString(outS.toByteArray(), android.util.Base64.NO_WRAP))
                                synchronized(out) { out.put(o) }
                            } catch (_: Exception) {}
                            mainHandler.post { done() }
                        }.start()
                    } else done()
                }
                mainHandler.post { captureAt(index + 1) }
            }
            captureAt(0)
        }
    }

    fun diagnosticSnapshot(complete: (JSONObject) -> Unit) {
        mainHandler.post {
            val diagnostic = container?.diagnosticSnapshot() ?: JSONObject()
                .put("platform", "android")
                .put("containerInstalled", false)
                .put("mounted", JSONArray())
                .put("visible", JSONArray())
                .put("order", JSONArray())
                .put("interactive", JSONArray())
                .put("overlay", JSONArray())
                .put("fixed", JSONArray())
                .put("animations", JSONArray())
                .put("excludeCounts", JSONObject())
                .put("route", JSONObject.NULL)
                .put("scroll", JSONObject().put("x", 0).put("y", 0).put("scale", 1))
            complete(diagnostic)
        }
    }

    fun currentOrigin(): String? {
        val webView = webViewRef.get() ?: return null
        val rawUrl = if (Looper.myLooper() == Looper.getMainLooper()) {
            webView.url
        } else {
            val value = AtomicReference<String?>()
            val ready = CountDownLatch(1)
            webView.post {
                value.set(webView.url)
                ready.countDown()
            }
            if (!ready.await(500, TimeUnit.MILLISECONDS)) null else value.get()
        } ?: return null
        val uri = try { android.net.Uri.parse(rawUrl) } catch (_: Exception) { return null }
        val scheme = uri.scheme ?: return null
        val host = uri.host ?: return null
        return if (uri.port >= 0) "$scheme://$host:${uri.port}" else "$scheme://$host"
    }

    // MARK: host lifecycle (forwarded by the plugin shell)

    fun onHostResume() {
        islands.forEach { (id, island) ->
            if (!lifecycleState.isAwaitingAdoption(id)) island.onResume()
        }
    }

    fun onHostPause() {
        islands.values.forEach { it.onPause() }
    }

    fun dispose() {
        islands.values.forEach { it.onDestroy() }
        islands.clear()
        lifecycleState.clear()
        container?.let { c ->
            val parent = c.parent as? ViewGroup
            val webView = webViewRef.get()
            val index = parent?.indexOfChild(c) ?: -1
            val layout = c.layoutParams
            c.dispose()
            if (parent != null && webView != null && webView.parent === c) {
                c.removeView(webView)
                parent.removeView(c)
                parent.addView(webView, index.coerceAtLeast(0).coerceAtMost(parent.childCount), layout)
            }
        }
        container = null
    }

    private fun rectFrom(o: JSONObject?): IslandRectK? {
        if (o == null) return null
        return IslandRectK(
            o.optDouble("x").toFloat(), o.optDouble("y").toFloat(),
            o.optDouble("w").toFloat(), o.optDouble("h").toFloat(),
            o.optDouble("r", 0.0).toFloat(),
        )
    }
}
