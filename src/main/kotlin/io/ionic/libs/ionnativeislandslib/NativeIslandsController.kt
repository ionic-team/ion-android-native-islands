package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.annotation.MainThread
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

internal fun nativeIslandEventPayload(id: String, payload: Map<String, Any?>): JSONObject =
    (nativeIslandJsonValue(payload) as JSONObject).put("island", id)

private fun nativeIslandJsonValue(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is Map<*, *> -> JSONObject().apply {
        value.forEach { (key, item) -> put(key.toString(), nativeIslandJsonValue(item)) }
    }
    is List<*> -> JSONArray().apply {
        value.forEach { put(nativeIslandJsonValue(it)) }
    }
    else -> value
}

class NativeIslandsController(
    private val events: (event: String, payload: JSONObject) -> Unit,
) {
    private val mainHandler =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Handler.createAsync(Looper.getMainLooper())
        else Handler(Looper.getMainLooper())
    private val security = NIBridgeSecurity()
    private val islands = HashMap<String, NativeIsland>()
    private val lifecycle = NIIslandLifecycleState<Map<String, Any?>>()
    private var container: NativeIslandsContainer? = null
    private val pageClock = NIPageClock()
    private val lastScrollSamples = HashMap<String, NIScrollSample>()
    private val scrollVelocities = HashMap<String, NIScrollVelocity>()
    private var scrollLeadFramePosted = false
    private val scrollLeadFrame = Choreographer.FrameCallback { frameTimeNanos ->
        scrollLeadFramePosted = false
        if (disposed) {
            scrollVelocities.clear()
            return@FrameCallback
        }
        val stepped = stepScrollOffsets(frameTimeNanos, scrollVelocities)
        if (stepped.isNotEmpty()) {
            container?.stepScrollOffsets(stepped)
        }
        scheduleScrollLeadFrame()
    }

    var lastLayoutAppliedAt: Double? = null
        private set
    private var webViewRef = WeakReference<WebView>(null)
    private var activityRef = WeakReference<Activity>(null)
    private var hostResumed = false
    @Volatile private var disposed = false

    private class PendingOffsets(
        val layoutSeq: Long,
        val sequence: Long,
        val offsets: List<NIScrollOffset>,
        val settled: Boolean,
        val documentOffsetY: Float?,
    )

    private var pendingOffsets: PendingOffsets? = null

    fun bind(webView: WebView?, activity: Activity?) {
        if (disposed) return
        if (webView != null) webViewRef = WeakReference(webView)
        if (activity != null) activityRef = WeakReference(activity)
    }

    fun ensureContainer() {
        if (disposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::ensureContainer)
            return
        }
        if (container != null) return
        val webView = webViewRef.get() ?: return
        val parent = webView.parent as? ViewGroup ?: return
        val newContainer = NativeIslandsContainer(webView.context)
        val index = parent.indexOfChild(webView)
        val layoutParams = webView.layoutParams
        parent.removeView(webView)
        newContainer.addView(
            webView,
            layoutParams as? FrameLayout.LayoutParams ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        parent.addView(newContainer, index, layoutParams)
        newContainer.attach(webView)
        newContainer.pageClock = pageClock
        newContainer.onIslandVisibility = { id, visible ->
            islands[id]?.setViewportVisible(visible)
        }
        container = newContainer
        NativeIslandsScenes.register(webView, newContainer)
    }

    @Suppress("UNUSED_PARAMETER")
    fun validateLayout(
        components: JSONArray,
        order: JSONArray,
        exclusions: JSONObject,
        cutouts: JSONObject,
        scrollContainers: JSONArray,
        documentRange: Float = 0f,
        motions: JSONArray? = null,
        tints: JSONObject? = null,
    ): String? {
        val (motionIds, motionError) = NIMotionPayload.validate(motions)
        if (motionError != null) return motionError
        for (index in 0 until scrollContainers.length()) {
            val container = scrollContainers.optJSONObject(index) ?: continue
            NIMotionPayload.pathError(container.opt("motionPath"), motionIds, "scroll container $index")
                ?.let { return it }
        }
        if (!documentRange.isFinite() || documentRange < 0f) return "invalid document range"
        val scrollContainerPaths = validateScrollContainers(scrollContainers)
            .let { result ->
                if (result.error != null) return result.error
                result.paths
        }
        val ids = HashSet<String>()
        val activeIds = HashSet<String>()
        val componentMotionDependencies = HashMap<String, Set<String>>()
        for (index in 0 until components.length()) {
            val component =
                components.optJSONObject(index) ?: return "component $index must be an object"
            val id =
                component.opt("id") as? String
                    ?: return "component $index has an invalid id"
            val type =
                component.opt("type") as? String
                    ?: return "component $index has an invalid type"
            if (!validIdentifier(id)) return "component $index has an invalid id"
            if (!validIdentifier(type)) return "component $index has an invalid type"
            if (!ids.add(id)) return "duplicate component id '$id'"
            val active =
                component.opt("active") as? Boolean
                    ?: return "component '$id' active must be a boolean"
            if (component.opt("interactive") !is Boolean) {
                return "component '$id' interactive must be a boolean"
            }
            val plane =
                component.opt("plane") as? String
                    ?: return "component '$id' plane must be a string"
            if (plane != "underlay" && plane != "overlay") {
                return "component '$id' has an invalid plane"
            }
            val coordinateSpace =
                component.opt("coordinateSpace") as? String
                    ?: return "component '$id' coordinateSpace must be a string"
            if (coordinateSpace != "document" && coordinateSpace != "viewport") {
                return "component '$id' has an invalid coordinateSpace"
            }
            if (component.has("opacity")) {
                val opacity = (component.opt("opacity") as? Number)?.toDouble()
                if (opacity == null || !opacity.isFinite() || opacity < 0.0 || opacity > 1.0) {
                    return "component '$id' has an invalid opacity"
                }
            }
            NIMotionPayload.pathError(component.opt("motionPath"), motionIds, "component '$id'")?.let { return it }
            val scrollPath = validatePath(component.opt("scrollPath"), "component '$id' scrollPath")
                .let { result ->
                    if (result.error != null) return result.error
                    result.ids
                }
            validateTopologyPath(scrollPath, scrollContainerPaths, "component '$id' scrollPath")
                ?.let { return it }
            val motionDependencies =
                validatePath(
                    component.opt("motionDependencies"),
                    "component '$id' motionDependencies",
                ).let { result ->
                    if (result.error != null) return result.error
                    result.ids
                }
            val unknownDependency =
                motionDependencies.firstOrNull { it !in scrollContainerPaths }
            if (unknownDependency != null) {
                return "component '$id' motionDependencies references unknown scroll container '$unknownDependency'"
            }
            if (!motionDependencies.containsAll(scrollPath)) {
                return "component '$id' motionDependencies must include its scrollPath"
            }
            componentMotionDependencies[id] = motionDependencies.toSet()
            if (!component.has("rect")) return "component '$id' must include rect"
            if (component.isNull("rect")) {
                if (active) return "active component '$id' must include a valid rect"
            } else {
                val rect =
                    component.optJSONObject("rect")
                        ?: return "component '$id' rect must be an object"
                if (!NIGeometryValidation.validRect(rect)) {
                    return "component '$id' has an invalid rect"
                }
            }
            if (active) activeIds.add(id)
        }
        val ordered = HashSet<String>()
        for (index in 0 until order.length()) {
            val id =
                order.opt(index) as? String
                    ?: return "paint order entry $index must be a component id"
            if (id !in ids) return "paint order references unknown component '$id'"
            if (!ordered.add(id)) return "duplicate paint-order component '$id'"
        }
        if (ordered != activeIds) {
            return "paint order must contain every active component and no inactive components"
        }
        validateRegions(
            "exclusion",
            exclusions,
            ids,
            scrollContainerPaths,
            componentMotionDependencies,
            motionIds,
        )?.let { return it }
        validateRegions(
            "cutout",
            cutouts,
            ids,
            scrollContainerPaths,
            componentMotionDependencies,
            motionIds,
        )?.let { return it }
        if (tints != null) {
            validateRegions(
                "tint",
                tints,
                ids,
                scrollContainerPaths,
                componentMotionDependencies,
                motionIds,
            )?.let { return it }
        }
        return null
    }

    private fun validateRegions(
        name: String,
        values: JSONObject,
        componentIds: Set<String>,
        scrollContainerPaths: Map<String, List<String>>,
        componentMotionDependencies: Map<String, Set<String>>,
        motionIds: Set<String>,
    ): String? {
        val keys = values.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            if (id !in componentIds) return "${name}s reference unknown component '$id'"
            val regions =
                values.optJSONArray(id) ?: return "${name}s for '$id' must be an array"
            for (index in 0 until regions.length()) {
                val region =
                    regions.optJSONObject(index)
                        ?: return "$name $index for '$id' must be an object"
                val rect =
                    region.optJSONObject("rect")
                        ?: return "$name $index for '$id' rect must be an object"
                if (!NIGeometryValidation.validRect(rect)) {
                    return "$name $index for '$id' has an invalid rect"
                }
                val coordinateSpace =
                    region.opt("coordinateSpace") as? String
                        ?: return "$name $index for '$id' coordinateSpace must be a string"
                if (coordinateSpace != "document" && coordinateSpace != "viewport") {
                    return "$name $index for '$id' has an invalid coordinateSpace"
                }
                val scrollPath =
                    validatePath(
                        region.opt("scrollPath"),
                        "$name $index for '$id' scrollPath",
                    ).let { result ->
                        if (result.error != null) return result.error
                        result.ids
                    }
                validateTopologyPath(
                    scrollPath,
                    scrollContainerPaths,
                    "$name $index for '$id' scrollPath",
                )?.let { return it }
                if (!componentMotionDependencies[id].orEmpty().containsAll(scrollPath)) {
                    return "component '$id' motionDependencies must include its $name scrollPath"
                }
                NIMotionPayload.pathError(region.opt("motionPath"), motionIds, "$name $index for '$id'")
                    ?.let { return it }
                if (name == "tint" && colorFrom(region.opt("color")) == null) {
                    return "$name $index for '$id' has an invalid color"
                }
                if (name == "tint" && region.has("alphaStops") && alphaStopsFrom(region.opt("alphaStops")) == null) {
                    return "$name $index for '$id' has invalid alphaStops"
                }
                if (region.has("sticky")) {
                    NIGeometryValidation.stickyError(
                        region.opt("sticky"),
                        scrollPath,
                        coordinateSpace,
                    )?.let { return "$name $index for '$id' $it" }
                }
            }
        }
        return null
    }

    fun applyLayout(
        components: JSONArray,
        order: JSONArray,
        exclusions: JSONObject,
        cutouts: JSONObject,
        scrollContainers: JSONArray,
        documentRange: Float = 0f,
        layoutSeq: Long = -1L,
        offsetSeq: Long = -1L,
        canvasColor: String? = null,
        motions: JSONArray? = null,
        sentAt: Double? = null,
        tints: JSONObject? = null,
        failure: (code: String, message: String) -> Unit = { _, _ -> },
        immediate: Boolean = false,
        complete: () -> Unit = {},
    ) {
        if (sentAt != null) pageClock.sample(sentAt, System.nanoTime())
        val parsedMotions = NIMotionPayload.parse(motions)
        val parsedComponents = ArrayList<IslandComponent>()
        for (index in 0 until components.length()) {
            val value = components.getJSONObject(index)
            parsedComponents.add(
                IslandComponent(
                    id = value.getString("id"),
                    type = value.getString("type"),
                    rect = rectFrom(value.optJSONObject("rect")),
                    interactive = value.optBoolean("interactive"),
                    active = value.optBoolean("active"),
                    opacity = value.optDouble("opacity", 1.0).toFloat(),
                    motionPath = NIMotionPayload.path(value.opt("motionPath")),
                    scrollPath = stringList(value.getJSONArray("scrollPath")),
                    motionDependencies =
                        stringList(value.getJSONArray("motionDependencies")).toSet(),
                    plane =
                        if (value.getString("plane") == "overlay") {
                            NIHostPlane.OVERLAY
                        } else {
                            NIHostPlane.UNDERLAY
                        },
                    coordinateSpace =
                        if (value.getString("coordinateSpace") == "viewport") {
                            NICoordinateSpace.VIEWPORT
                        } else {
                            NICoordinateSpace.DOCUMENT
                        },
                ),
            )
        }
        val parsedOrder = ArrayList<String>()
        for (index in 0 until order.length()) parsedOrder.add(order.getString(index))
        val parsedExclusions = parseRegions(exclusions)
        val parsedCutouts = parseRegions(cutouts)
        val parsedTints = tints?.let(::parseRegions).orEmpty()
        val parsedScrollContainers = ArrayList<NIScrollContainer>()
        for (index in 0 until scrollContainers.length()) {
            val value = scrollContainers.getJSONObject(index)
            parsedScrollContainers.add(
                NIScrollContainer(
                    id = value.getString("id"),
                    rect = requireNotNull(rectFrom(value.optJSONObject("rect"))),
                    contentWidth = value.getDouble("contentWidth").toFloat(),
                    contentHeight = value.getDouble("contentHeight").toFloat(),
                    offsetX = value.getDouble("offsetX").toFloat(),
                    offsetY = value.getDouble("offsetY").toFloat(),
                    scrollPath = stringList(value.getJSONArray("scrollPath")),
                    viewportFixed = value.optBoolean("viewportFixed", false),
                    motionPath = NIMotionPayload.path(value.opt("motionPath")),
                    coordinateSpace =
                        if (value.optString("coordinateSpace") == "viewport") {
                            NICoordinateSpace.VIEWPORT
                        } else {
                            NICoordinateSpace.DOCUMENT
                        },
                ),
            )
        }

        val applyOnMain = apply@{
            lastLayoutAppliedAt = null
            if (disposed) {
                failure("internal_error", "Native Islands controller is disposed.")
                return@apply
            }
            ensureContainer()
            if (!adoptSessionFormat(layoutSeq >= 0L)) {
                failure(
                    "invalid_request",
                    "layout generation format does not match the rest of this session",
                )
                return@apply
            }
            if (container?.acceptsLayout(layoutSeq) == false) {
                complete()
                return@apply
            }
            if (
                parsedComponents.any { it.active && it.rect != null } &&
                !hasUsableContainer()
            ) {
                failure(
                    "internal_error",
                    "Native Islands could not install its native host because the WebView is not attached.",
                )
                return@apply
            }
            lifecycle.retain(parsedComponents.mapTo(HashSet()) { it.id })
            val accepted = ArrayList<IslandComponent>()
            for (component in parsedComponents) {
                when (lifecycle.registerType(component.id, component.type)) {
                    NITypeRegistration.REGISTERED,
                    NITypeRegistration.MATCHED,
                    -> Unit
                    NITypeRegistration.TYPE_MISMATCH -> {
                        reportError(
                            component.id,
                            "invalid_request: component type does not match its registered layout type",
                        )
                        continue
                    }
                }
                val registration = NativeIslandsRegistry.entry(component.type)
                val surfaceCutouts = parsedCutouts[component.id].orEmpty()
                if (
                    component.active &&
                    registration?.requiresUnobscuredSurface == true &&
                    (
                        component.plane != NIHostPlane.OVERLAY ||
                            parsedExclusions[component.id].orEmpty().any { it !in surfaceCutouts }
                    )
                ) {
                    reportError(
                        component.id,
                        "unsupported_surface: protected native surface is below the WebView or shown where it cannot take touches",
                    )
                    accepted.add(component.copy(rect = null, active = false))
                    continue
                }
                if (component.active) {
                    if (!ensureIsland(component.id, component.type)) {
                        accepted.add(component.copy(rect = null, active = false))
                        continue
                    }
                }
                accepted.add(component)
            }
            val liveIds = accepted.mapTo(HashSet()) { it.id }
            val iterator = islands.entries.iterator()
            while (iterator.hasNext()) {
                val (id, island) = iterator.next()
                if (id in liveIds) continue
                // Detach first so an active native gesture receives ACTION_CANCEL
                // while its component is still alive.
                container?.removeIsland(id)
                island.onDestroy()
                iterator.remove()
                lifecycle.removeType(id)
            }
            lifecycle.retain(liveIds)
            val ledScrollContainers = parsedScrollContainers.map { sc ->
                val prev = lastScrollSamples[sc.id]
                if (prev != null && !prev.settled && prev.x == sc.offsetX && prev.y == sc.offsetY) {
                    sc.copy(offsetX = prev.ledX, offsetY = prev.ledY)
                } else {
                    if (pendingOffsets == null) {
                        scrollVelocities.remove(sc.id)
                        lastScrollSamples[sc.id] = NIScrollSample(
                            ms = sentAt ?: prev?.ms ?: 0.0,
                            x = sc.offsetX,
                            y = sc.offsetY,
                            settled = true,
                        )
                    }
                    sc
                }
            }
            if (pendingOffsets == null) {
                val activeScrollIds = parsedScrollContainers.mapTo(HashSet()) { it.id }
                scrollVelocities.keys.retainAll(activeScrollIds)
                if (scrollVelocities.isEmpty()) clearScrollLead()
            }
            container?.applyLedger(
                accepted,
                parsedOrder,
                parsedExclusions,
                parsedCutouts,
                ledScrollContainers,
                documentRange,
                layoutSeq,
                offsetSeq,
                canvasColor?.let(android.graphics.Color::parseColor),
                parsedMotions,
                parsedTints,
            )
            container?.setCompositingActive(accepted.any { it.active })
            NITrace.layoutInstalled(layoutSeq)
            container?.let(::drainPendingOffsets)
            lastLayoutAppliedAt = pageClock.pageTime(System.nanoTime())
            complete()
        }
        if (immediate) applyOnMain() else mainHandler.post(applyOnMain)
    }

    private fun scheduleScrollLeadFrame() {
        if (scrollLeadFramePosted || scrollVelocities.isEmpty() || disposed) return
        scrollLeadFramePosted = true
        Choreographer.getInstance().postFrameCallback(scrollLeadFrame)
    }

    private fun clearScrollLead() {
        scrollVelocities.clear()
        if (scrollLeadFramePosted) {
            Choreographer.getInstance().removeFrameCallback(scrollLeadFrame)
            scrollLeadFramePosted = false
        }
    }

    fun applyScrollOffsets(
        sequence: Long,
        offsets: JSONArray,
        settled: Boolean,
        layoutSeq: Long = -1L,
        documentOffsetY: Float? = null,
        sentAt: Double? = null,
        failure: (code: String, message: String) -> Unit = { _, _ -> },
        complete: () -> Unit = {},
    ) {
        if (sentAt != null) pageClock.sample(sentAt, System.nanoTime())
        val parsedOffsets = parseOffsets(offsets)
        NITrace.offsetQueued(sequence, layoutSeq)
        mainHandler.post {
            applyOffsetsOnMain(sequence, parsedOffsets, settled, layoutSeq, documentOffsetY, failure, complete)
        }
    }

    @MainThread
    fun receiveScrollOffsets(message: String) {
        val directReply = currentDirectReply.get()
        if (directReply != null) {
            currentDirectReply.remove()
            receiveDirect(message, directReply)
            return
        }
        if (disposed) return
        val receivedAt = System.nanoTime()
        val envelope = try {
            JSONObject(message)
        } catch (_: org.json.JSONException) {
            reportScrollRejected("scroll offsets must be a JSON object")
            return
        }
        NativeIslandsBridgeValidator.validateScrollOffsetsOperation(envelope)?.let { error ->
            reportScrollRejected(error.message)
            return
        }
        val layoutSeq = NativeIslandsBridgeValidator.readGenerations(envelope, "layoutSeq")?.get(0)
        if (layoutSeq == null) {
            reportScrollRejected("layoutSeq must be a non-negative integer")
            return
        }
        val sequence = (envelope.opt("sequence") as Number).toLong()
        (envelope.opt("sentAt") as? Number)?.let { pageClock.sample(it.toDouble(), receivedAt) }
        NITrace.offsetQueued(sequence, layoutSeq)
        val settled = envelope.optBoolean("settled", false)
        val refreshRate = container?.display?.refreshRate?.takeIf { it > 1f } ?: 60f
        applyOffsetsOnMain(
            sequence,
            leadScrollOffsets(
                parseOffsets(envelope.getJSONArray("offsets")),
                (envelope.opt("sentAt") as? Number)?.toDouble(),
                settled,
                1000.0 / refreshRate,
                lastScrollSamples,
                scrollVelocities,
            ),
            settled,
            layoutSeq,
            (envelope.opt("documentOffsetY") as? Number)?.toFloat(),
            failure = { _, reason -> reportScrollRejected(reason) },
        )
        scheduleScrollLeadFrame()
    }

    @MainThread
    fun receiveDirect(
        message: String,
        reply: (String) -> Unit,
    ) {
        val outer = try {
            JSONObject(message)
        } catch (_: org.json.JSONException) {
            reply(directError(null, "invalid_request", "operation payload must be a JSON object"))
            return
        }
        val id = (outer.opt("id") as? Number)?.toLong()
        if (disposed) {
            reply(directError(id, "internal_error", "Native Islands controller is disposed."))
            return
        }
        val operation = outer.opt("operation") as? String
        val envelope = outer.optJSONObject("payload")
        if (operation == null || envelope == null) {
            reply(directError(id, "invalid_request", "operation payload must be an object"))
            return
        }
        when (operation) {
            "applyLayout" -> receiveDirectLayout(id, envelope, reply)
            "command" -> receiveDirectCommand(id, envelope, reply)
            else -> reply(directError(id, "invalid_request", "unknown operation"))
        }
    }

    private fun receiveDirectLayout(
        id: Long?,
        envelope: JSONObject,
        reply: (String) -> Unit,
    ) {
        NativeIslandsBridgeValidator.validateLayoutOperation(envelope)?.let { error ->
            reply(directError(id, error.code, error.message))
            return
        }
        val components = envelope.opt("components") as JSONArray
        val order = envelope.opt("order") as JSONArray
        val exclusions = envelope.opt("exclusions") as JSONObject
        val cutouts = envelope.opt("cutouts") as JSONObject
        val scrollContainers = envelope.opt("scrollContainers") as JSONArray
        val documentRange = envelope.optDouble("documentRange", 0.0).toFloat()
        val generations = NativeIslandsBridgeValidator.readGenerations(envelope, "layoutSeq", "offsetSeq")
        if (generations == null) {
            reply(
                directError(
                    id,
                    "invalid_request",
                    "layout generations must be non-negative integers sent together",
                ),
            )
            return
        }
        val (layoutSeq, offsetSeq) = generations
        validateLayout(
            components,
            order,
            exclusions,
            cutouts,
            scrollContainers,
            documentRange,
            envelope.optJSONArray("motions"),
            tints = envelope.optJSONObject("tints"),
        )?.let { reason ->
            reply(directError(id, "invalid_request", reason))
            return
        }
        applyLayout(
            components,
            order,
            exclusions,
            cutouts,
            scrollContainers,
            documentRange,
            layoutSeq,
            offsetSeq,
            envelope.optString("canvasColor").takeIf(String::isNotEmpty),
            envelope.optJSONArray("motions"),
            (envelope.opt("sentAt") as? Number)?.toDouble(),
            tints = envelope.optJSONObject("tints"),
            failure = { code, reason -> reply(directError(id, code, reason)) },
            immediate = true,
        ) {
            reply(
                directResult(
                    id,
                    NativeIslandsCapabilities.layoutAcknowledgement(lastLayoutAppliedAt),
                ),
            )
        }
    }

    private fun receiveDirectCommand(
        id: Long?,
        envelope: JSONObject,
        reply: (String) -> Unit,
    ) {
        NativeIslandsBridgeValidator.validateCommandOperation(envelope)?.let { error ->
            reply(directError(id, error.code, error.message))
            return
        }
        val island = envelope.opt("island") as String
        val component = envelope.opt("islandType") as String
        val method = envelope.opt("method") as String
        val params = envelope.opt("params") as? JSONObject ?: JSONObject()
        dispatchCommand(
            island,
            component,
            method,
            jsonToMap(params),
            NativeIslandsBridgeValidator.commandInstance(envelope),
            immediate = true,
        ) { result ->
            val code = result.optString("code")
            if (code.isNotEmpty()) {
                reply(directError(id, code, result.optString("error", code)))
            } else {
                reply(directResult(id, JSONObject()))
            }
        }
    }

    private fun parseOffsets(offsets: JSONArray): List<NIScrollOffset> =
        List(offsets.length()) { index ->
            val value = offsets.getJSONObject(index)
            NIScrollOffset(
                id = value.getString("id"),
                x = value.getDouble("x").toFloat(),
                y = value.getDouble("y").toFloat(),
            )
        }

    private fun applyOffsetsOnMain(
        sequence: Long,
        parsedOffsets: List<NIScrollOffset>,
        settled: Boolean,
        layoutSeq: Long,
        documentOffsetY: Float?,
        failure: (code: String, message: String) -> Unit,
        complete: () -> Unit = {},
    ) {
        NITrace.offsetDequeued(sequence, layoutSeq)
        if (disposed) {
            failure("internal_error", "Native Islands controller is disposed.")
            return
        }
        val target = container
        if (!adoptSessionFormat(layoutSeq >= 0L)) {
            failure(
                "invalid_request",
                "scroll offsets must use the same generation format as this session",
            )
            return
        }
        if (target == null) {
            holdOffsets(layoutSeq, sequence, parsedOffsets, settled, documentOffsetY)
            complete()
            return
        }
        NITrace.offsets(sequence, layoutSeq) {
            when (val result = target.applyScrollOffsets(sequence, parsedOffsets, settled, layoutSeq, documentOffsetY)) {
                NIScrollOffsetResult.Applied -> {
                    NITrace.offsetOutcome(sequence, "applied")
                    complete()
                }

                NIScrollOffsetResult.Stale -> {
                    NITrace.offsetOutcome(sequence, "stale")
                    complete()
                }

                NIScrollOffsetResult.Future -> {
                    NITrace.offsetOutcome(sequence, "held")
                    holdOffsets(layoutSeq, sequence, parsedOffsets, settled, documentOffsetY)
                    complete()
                }

                is NIScrollOffsetResult.Invalid -> {
                    NITrace.offsetOutcome(sequence, "refused")
                    failure("invalid_request", result.message)
                }
            }
        }
    }

    private fun holdOffsets(
        layoutSeq: Long,
        sequence: Long,
        offsets: List<NIScrollOffset>,
        settled: Boolean,
        documentOffsetY: Float?,
    ) {
        if (layoutSeq < 0L) return
        val held = pendingOffsets
        if (held != null && (held.layoutSeq > layoutSeq ||
                (held.layoutSeq == layoutSeq && held.sequence >= sequence))
        ) {
            return
        }
        pendingOffsets = PendingOffsets(layoutSeq, sequence, offsets, settled, documentOffsetY)
    }

    private fun drainPendingOffsets(target: NativeIslandsContainer) {
        val held = pendingOffsets ?: return
        val installed = target.installedLayoutSeq
        if (installed < 0L) {
            if (!sessionIsVersioned) {
                pendingOffsets = null
                reportScrollError(held.offsets, "scroll offsets were captured for a generation this session never uses")
            }
            return
        }
        if (held.layoutSeq > installed) return
        pendingOffsets = null
        if (held.layoutSeq < installed) return
        NITrace.heldDrained(held.sequence, installed)
        val result = target.applyScrollOffsets(held.sequence, held.offsets, held.settled, held.layoutSeq, held.documentOffsetY)
        if (result is NIScrollOffsetResult.Invalid) reportScrollError(held.offsets, result.message)
    }

    private var sessionVersioned: Boolean? = null

    private fun adoptSessionFormat(versioned: Boolean): Boolean {
        val current = sessionVersioned ?: run {
            sessionVersioned = versioned
            return true
        }
        return current == versioned
    }

    private val sessionIsVersioned: Boolean
        get() = sessionVersioned == true

    private fun reportScrollRejected(reason: String) {
        events("scrollRejected", JSONObject().put("reason", reason))
    }

    private fun reportScrollError(offsets: List<NIScrollOffset>, reason: String) {
        events(
            "scrollError",
            JSONObject()
                .put("containers", JSONArray(offsets.map(NIScrollOffset::id)))
                .put("reason", reason),
        )
    }

    private fun colorFrom(value: Any?): NIColor? {
        val channels = value as? JSONArray ?: return null
        if (channels.length() != 4) return null
        val numbers = (0 until 4).map { (channels.opt(it) as? Number)?.toDouble() ?: return null }
        if (numbers.any { !it.isFinite() }) return null
        if (numbers.take(3).any { it < 0 || it > 255 || it % 1.0 != 0.0 } || numbers[3] < 0 || numbers[3] > 1) return null
        return NIColor(numbers[0].toInt(), numbers[1].toInt(), numbers[2].toInt(), numbers[3])
    }

    private fun alphaStopsFrom(value: Any?): List<Pair<Float, Double>>? {
        val values = value as? JSONArray ?: return null
        if (values.length() !in 2..8) return null
        var previous = 0.0
        val stops = (0 until values.length()).map { index ->
            val stop = values.optJSONArray(index) ?: return null
            if (stop.length() != 2) return null
            val offset = (stop.opt(0) as? Number)?.toDouble() ?: return null
            val alpha = (stop.opt(1) as? Number)?.toDouble() ?: return null
            if (!offset.isFinite() || !alpha.isFinite() || offset !in previous..1.0 || alpha !in 0.0..1.0) return null
            if (index == 0 && offset != 0.0 || index == values.length() - 1 && offset != 1.0) return null
            previous = offset
            offset.toFloat() to alpha
        }
        return stops
    }

    private fun parseRegions(values: JSONObject): Map<String, List<NIRegion>> {
        val parsed = HashMap<String, List<NIRegion>>()
        val keys = values.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entries = values.getJSONArray(id)
            val regions = ArrayList<NIRegion>()
            for (index in 0 until entries.length()) {
                val value = entries.getJSONObject(index)
                val rect = rectFrom(value.optJSONObject("rect")) ?: continue
                regions.add(
                    NIRegion(
                        rect = rect,
                        scrollPath = stringList(value.getJSONArray("scrollPath")),
                        coordinateSpace =
                            if (value.getString("coordinateSpace") == "viewport") {
                                NICoordinateSpace.VIEWPORT
                            } else {
                                NICoordinateSpace.DOCUMENT
                            },
                        motionPath = NIMotionPayload.path(value.opt("motionPath")),
                        color = colorFrom(value.opt("color")),
                        alphaStops = alphaStopsFrom(value.opt("alphaStops")),
                        sticky = value.optJSONObject("sticky")?.let { sticky ->
                            fun inset(name: String) =
                                sticky.takeIf { it.has(name) }?.getDouble(name)?.toFloat()
                            NISticky(
                                scroller = sticky.optString("scroller").takeIf(String::isNotEmpty),
                                natural = rectFrom(sticky.getJSONObject("natural")) ?: return@let null,
                                bounds = rectFrom(sticky.getJSONObject("bounds")) ?: return@let null,
                                top = inset("top"),
                                right = inset("right"),
                                bottom = inset("bottom"),
                                left = inset("left"),
                            )
                        },
                    ),
                )
            }
            parsed[id] = regions
        }
        return parsed
    }

    fun reset(complete: () -> Unit = {}) {
        mainHandler.post {
            if (disposed) {
                complete()
                return@post
            }
            // Preserve pointer ownership through reset: cancel the live native
            // target before destroying it, then swallow the orphaned stream until
            // the original gesture ends.
            container?.removeAllIslands()
            islands.values.forEach(NativeIsland::onDestroy)
            islands.clear()
            lifecycle.reset()
            pendingOffsets = null
            lastScrollSamples.clear()
            clearScrollLead()
            sessionVersioned = null
            pageClock.clear()
            container?.setCompositingActive(false)
            complete()
        }
    }

    fun dispatchCommand(
        island: String,
        requestedType: String,
        method: String,
        params: Map<String, Any?>,
        instance: Int?,
        immediate: Boolean = false,
        complete: (JSONObject) -> Unit,
    ) {
        val dispatchOnMain = dispatch@{
            if (disposed) {
                complete(error("internal_error", "Native Islands controller is disposed."))
                return@dispatch
            }
            val registeredType = lifecycle.type(island)
            if (registeredType != null && registeredType != requestedType) {
                complete(
                    error(
                        "invalid_request",
                        "component type does not match its registered layout type",
                    ),
                )
                return@dispatch
            }
            try {
                security.validateCommand(
                    island,
                    requestedType,
                    method,
                    params,
                )
            } catch (exception: NIBridgeSecurityError) {
                complete(error(exception.code, exception.message))
                return@dispatch
            } catch (_: Exception) {
                complete(error("internal_error", "command validation failed"))
                return@dispatch
            }
            when (lifecycle.registerType(island, requestedType)) {
                NITypeRegistration.REGISTERED,
                NITypeRegistration.MATCHED,
                -> Unit
                NITypeRegistration.TYPE_MISMATCH -> {
                    complete(
                        error(
                            "invalid_request",
                            "component type does not match its registered layout type",
                        ),
                    )
                    return@dispatch
                }
            }
            val target = islands[island]
            if (target != null) {
                try {
                    deliver(island, target, method, params, instance)
                } catch (throwable: Throwable) {
                    failIsland(island, target, throwable)
                    complete(
                        error(
                            "handler_failed",
                            throwable.message ?: "native command handler failed",
                        ),
                    )
                    return@dispatch
                }
            } else if (lifecycle.isErrored(island)) {
                complete(error("handler_failed", "native component failed to mount"))
                return@dispatch
            } else {
                lifecycle.buffer(island, method, params, instance)
            }
            complete(JSONObject().put("value", JSONObject.NULL))
        }
        if (immediate) dispatchOnMain() else mainHandler.post(dispatchOnMain)
    }

    fun onHostResume() {
        if (disposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::onHostResume)
            return
        }
        hostResumed = true
        islands.values.forEach(NativeIsland::onResume)
    }

    fun onHostPause() {
        if (disposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::onHostPause)
            return
        }
        hostResumed = false
        islands.values.forEach(NativeIsland::onPause)
    }

    fun dispose() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::dispose)
            return
        }
        if (disposed) return
        disposed = true
        // The container must synthesize ACTION_CANCEL before component teardown.
        // Terminal disposal may clear the orphan latch immediately afterward.
        container?.removeAllIslands()
        islands.values.forEach(NativeIsland::onDestroy)
        islands.clear()
        lifecycle.clear()
        pendingOffsets = null
        lastScrollSamples.clear()
        clearScrollLead()
        sessionVersioned = null
        container?.let { current ->
            val parent = current.parent as? ViewGroup
            val webView = webViewRef.get()
            val index = parent?.indexOfChild(current) ?: -1
            val layoutParams = current.layoutParams
            if (webView != null) NativeIslandsScenes.unregister(webView)
            current.dispose()
            if (parent != null && webView != null && webView.parent === current) {
                current.removeView(webView)
                parent.removeView(current)
                parent.addView(
                    webView,
                    index.coerceAtLeast(0).coerceAtMost(parent.childCount),
                    layoutParams,
                )
            }
        }
        container = null
    }

    private fun ensureIsland(
        id: String,
        type: String,
    ): Boolean {
        if (lifecycle.isErrored(id)) return false
        if ((islands[id] ?: constructIsland(id, type)) == null) return false
        return deliverPending(id)
    }

    private fun constructIsland(
        id: String,
        type: String,
        replacing: Boolean = false,
    ): NativeIsland? {
        val registration = NativeIslandsRegistry.entry(type)
        val webView = webViewRef.get()
        val activity = activityRef.get()
        val factory: (() -> NativeIsland)? =
            if (registration != null && webView != null && activity != null) {
                { registration.factory(webView.context, activity) }
            } else {
                null
            }
        val component = when (val construction = NIFactoryConstruction.run(factory)) {
            is NIFactoryConstruction.Created -> construction.value
            NIFactoryConstruction.Missing -> {
                reportError(id, "unknown_type:$type")
                return null
            }
            is NIFactoryConstruction.Failed -> {
                reportError(
                    id,
                    "handler_failed: factory_failed:$type:${construction.errorType}",
                )
                return null
            }
        }
        islands[id] = component
        if (component is NativeIslandEventEmitting) {
            component.eventSink = { event, payload ->
                val data = nativeIslandEventPayload(id, payload)
                val emit = Runnable {
                    if (islands[id] !== component) return@Runnable
                    lifecycle.instance(id)?.let { data.put("instance", it) }
                    events(event, data)
                }
                if (Looper.myLooper() == Looper.getMainLooper()) emit.run() else mainHandler.post(emit)
            }
        }
        ensureContainer()
        val surface = if (registration?.requiresUnobscuredSurface == true) component as? NativeIslandSurfaceClip else null
        if (replacing) {
            container?.replaceIslandView(id, component.view, surface)
        } else {
            container?.registerIsland(
                id,
                component.view,
                registration?.accessibility ?: NativeIslandAccessibility.WEB,
                surface,
            )
        }
        if (hostResumed) component.onResume() else component.onPause()
        return component
    }

    private fun hasUsableContainer(): Boolean {
        val current = container ?: return false
        return current.parent != null && webViewRef.get()?.parent === current
    }

    private fun deliverPending(
        id: String,
    ): Boolean {
        for (command in lifecycle.drain(id)) {
            val target = islands[id] ?: return false
            try {
                deliver(id, target, command.method, command.payload, command.instance)
            } catch (throwable: Throwable) {
                failIsland(id, target, throwable)
                return false
            }
        }
        return true
    }

    private fun failIsland(
        id: String,
        island: NativeIsland,
        throwable: Throwable,
    ) {
        NIFailedIslandRemoval.remove(
            islands,
            id,
            island,
            beforeDestroy = { failed ->
                if (failed is NativeIslandEventEmitting) failed.eventSink = null
                container?.removeIsland(id)
            },
            destroy = NativeIsland::onDestroy,
        )
        reportError(
            id,
            "handler_failed:${throwable.message ?: "native command handler failed"}",
        )
    }

    private fun deliver(
        id: String,
        island: NativeIsland,
        method: String,
        properties: Map<String, Any?>,
        instance: Int?,
    ) {
        when (method) {
            "create" -> when (lifecycle.create(id, instance!!)) {
                NICreation.CREATE -> island.create(properties)
                NICreation.UPDATE -> island.update(properties)
                NICreation.RECREATE -> {
                    if (island is NativeIslandEventEmitting) island.eventSink = null
                    val replacement = constructIsland(id, lifecycle.type(id)!!, replacing = true)
                    if (replacement == null) {
                        container?.removeIsland(id)
                        islands.remove(id)
                    }
                    island.onDestroy()
                    replacement?.create(properties)
                }
            }
            "update" -> island.update(properties)
            else -> throw IllegalArgumentException(
                "unsupported native component command '$method'",
            )
        }
    }

    private fun reportError(id: String, reason: String) {
        if (lifecycle.markErrored(id)) {
            events(
                "islandError",
                JSONObject().put("island", id).put("reason", reason),
            )
        }
    }

    private fun error(code: String, message: String): JSONObject =
        JSONObject().put("code", code).put("error", message)

    private fun validIdentifier(value: String): Boolean =
        NIBridgeSecurity.isValidIdentifier(value)

    private data class ScrollContainerValidation(
        val paths: Map<String, List<String>> = emptyMap(),
        val error: String? = null,
    )

    private fun validateScrollContainers(values: JSONArray): ScrollContainerValidation {
        val paths = LinkedHashMap<String, List<String>>()
        for (index in 0 until values.length()) {
            val value = values.optJSONObject(index)
                ?: return ScrollContainerValidation(
                    error = "scroll container $index must be an object",
                )
            val id = value.opt("id") as? String
                ?: return ScrollContainerValidation(
                    error = "scroll container $index has an invalid id",
                )
            if (!validIdentifier(id)) {
                return ScrollContainerValidation(
                    error = "scroll container $index has an invalid id",
                )
            }
            if (id in paths) {
                return ScrollContainerValidation(
                    error = "duplicate scroll container id '$id'",
                )
            }
            val scrollPath =
                validatePath(
                    value.opt("scrollPath"),
                    "scroll container '$id' scrollPath",
                ).let { result ->
                    if (result.error != null) {
                        return ScrollContainerValidation(error = result.error)
                    }
                    result.ids
                }
            paths[id] = scrollPath
            if (value.has("coordinateSpace")) {
                val space = value.opt("coordinateSpace") as? String
                    ?: return ScrollContainerValidation(
                        error = "scroll container '$id' coordinateSpace must be a string",
                    )
                if (space != "document" && space != "viewport") {
                    return ScrollContainerValidation(
                        error = "scroll container '$id' has an invalid coordinateSpace",
                    )
                }
            }
            val rect = value.optJSONObject("rect")
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' rect must be an object",
                )
            if (!NIGeometryValidation.validRect(rect)) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid rect",
                )
            }
            val contentWidth = strictNumber(value.opt("contentWidth"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid contentWidth",
                )
            val contentHeight = strictNumber(value.opt("contentHeight"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid contentHeight",
                )
            val offsetX = strictNumber(value.opt("offsetX"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid offsetX",
                )
            val offsetY = strictNumber(value.opt("offsetY"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid offsetY",
                )
            val width = rect.getDouble("w")
            val height = rect.getDouble("h")
            if (
                contentWidth < width ||
                !NIGeometryValidation.validContentExtent(contentWidth) ||
                contentHeight < height ||
                !NIGeometryValidation.validContentExtent(contentHeight)
            ) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' has invalid content dimensions",
                )
            }
            if (
                !NIGeometryValidation.validCoordinate(offsetX) ||
                !NIGeometryValidation.validCoordinate(offsetY)
            ) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' has offsets outside the safe coordinate range",
                )
            }
        }
        for ((id, path) in paths) {
            validateTopologyPath(path, paths, "scroll container '$id' scrollPath")
                ?.let { return ScrollContainerValidation(error = it) }
            if (id in path) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' scrollPath cannot contain itself",
                )
            }
        }
        return ScrollContainerValidation(paths = paths)
    }

    private data class PathValidation(
        val ids: List<String> = emptyList(),
        val error: String? = null,
    )

    private fun validatePath(
        value: Any?,
        label: String,
    ): PathValidation {
        val array = value as? JSONArray
            ?: return PathValidation(error = "$label must be an array")
        val ids = ArrayList<String>(array.length())
        val seen = HashSet<String>()
        for (index in 0 until array.length()) {
            val id = array.opt(index) as? String
                ?: return PathValidation(error = "$label entry $index has an invalid id")
            if (!validIdentifier(id)) {
                return PathValidation(error = "$label entry $index has an invalid id")
            }
            if (!seen.add(id)) {
                return PathValidation(error = "$label contains duplicate scroll container '$id'")
            }
            ids.add(id)
        }
        return PathValidation(ids = ids)
    }

    private fun validateTopologyPath(
        path: List<String>,
        topology: Map<String, List<String>>,
        label: String,
    ): String? {
        for ((index, id) in path.withIndex()) {
            val ancestors =
                topology[id] ?: return "$label references unknown scroll container '$id'"
            if (ancestors != path.take(index)) {
                return "$label is inconsistent with scroll container '$id'"
            }
        }
        return null
    }

    private fun stringList(values: JSONArray): List<String> =
        List(values.length()) { index -> values.getString(index) }

    private fun strictNumber(value: Any?): Double? =
        (value as? Number)?.toDouble()?.takeIf(Double::isFinite)

    private fun jsonToMap(value: JSONObject): Map<String, Any?> {
        val result = HashMap<String, Any?>()
        val keys = value.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            result[key] = normalizeJsonValue(value.opt(key))
        }
        return result
    }

    private fun normalizeJsonValue(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonToMap(value)
        is JSONArray -> List(value.length()) { index -> normalizeJsonValue(value.opt(index)) }
        else -> value
    }

    private fun directResult(id: Long?, result: JSONObject): String =
        JSONObject().apply {
            if (id != null) put("id", id)
            put("result", result)
        }.toString()

    private fun directError(id: Long?, code: String, message: String): String =
        JSONObject().apply {
            if (id != null) put("id", id)
            put("error", JSONObject().put("code", code).put("message", message))
        }.toString()

    internal companion object {
        private val currentDirectReply = ThreadLocal<(String) -> Unit>()

        internal inline fun withDirectReply(
            noinline reply: (String) -> Unit,
            block: () -> Unit,
        ) {
            currentDirectReply.set(reply)
            try {
                block()
            } finally {
                currentDirectReply.remove()
            }
        }
    }

    private fun rectFrom(value: JSONObject?): IslandRect? {
        if (value == null) return null
        return IslandRect(
            x = value.getDouble("x").toFloat(),
            y = value.getDouble("y").toFloat(),
            width = value.getDouble("w").toFloat(),
            height = value.getDouble("h").toFloat(),
            cornerRadii = value.optJSONArray("r")?.let {
                NICornerRadii(
                    it.getDouble(0).toFloat(),
                    it.getDouble(1).toFloat(),
                    it.getDouble(2).toFloat(),
                    it.getDouble(3).toFloat(),
                )
            } ?: NICornerRadii.SQUARE,
        )
    }
}
