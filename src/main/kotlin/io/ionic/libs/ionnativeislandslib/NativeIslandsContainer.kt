package io.ionic.libs.ionnativeislandslib

import android.animation.ValueAnimator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.webkit.WebView
import android.widget.FrameLayout
import android.view.animation.LinearInterpolator
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Document-space rect (mirrors the web `Rect`), in CSS px. */
data class IslandRectK(val x: Float, val y: Float, val w: Float, val h: Float, val r: Float)

data class IslandComponentK(
    val id: String,
    val type: String,
    val rect: IslandRectK?,
    val z: Int,
    val interactive: Boolean,
    val active: Boolean,
    /** Composites ABOVE the WebView (overlay island, §6.1 — the glass sheet). */
    val overlay: Boolean = false,
    /** `rect` is in VIEWPORT coords (fixed/sticky web ancestry) — pin, never translate. */
    val fixedPos: Boolean = false,
)

data class IslandAnimationFrameK(val at: Float, val rect: IslandRectK)
data class IslandAnimationExclusionK(val island: String, val index: Int)
data class IslandAnimationTrackK(
    val id: String,
    val durationMs: Long,
    val frames: List<IslandAnimationFrameK>,
    val exclusionTargets: List<IslandAnimationExclusionK> = emptyList(),
)

/**
 * Android web + native-host container, ported from the device-verified Gate-1/WYWH
 * prototype. Island host views sit below a transparent WebView; islands reposition on
 * scroll by pure translation (observed via the public `setOnScrollChangeListener`), so
 * scroll never crosses the bridge. CSS-px doc rects are scaled by display density.
 */
class NativeIslandsContainer(context: Context) : FrameLayout(context) {

    private var webView: WebView? = null
    private val hosts = LinkedHashMap<String, View>()
    private val docRects = HashMap<String, IslandRectK>()
    /** OVERLAY islands (§6.1): hosted ABOVE the WebView child. In-flow overlays still translate
     *  with scroll via docRects; `fixedIds` are viewport-pinned and skipped in repositionAll. */
    private val overlayIds = HashSet<String>()
    private val fixedIds = HashSet<String>()
    private val layoutAnimators = HashMap<String, ValueAnimator>()
    private var order: List<String> = emptyList()
    private var interactiveIds: List<String> = emptyList()
    private var excludeDoc: Map<String, List<IslandRectK>> = emptyMap()
    private val gestureRoute = NIGestureRouteState<View>()
    private var lastRoute: NIHitDecision? = null
    private val density = resources.displayMetrics.density
    private var initialWebScale = 1f
    private var lastWebScale = 1f
    private var scaleObserver: ViewTreeObserver.OnPreDrawListener? = null
    private var systemGestureInsets = NISystemGestureInsets()
    // Native bleed epsilon (§4.2): render each island a hair LARGER than its knockout rect so the
    // opaque native always covers the web clip-path's anti-aliased boundary — otherwise a ~1px seam
    // (web edge / map leaking through) shows where web meets a native. Hit-testing still uses the
    // true rect (screenRectOf), so this only affects painting.
    private val bleed = maxOf(1, (density * 0.75f).roundToInt())

    fun attach(webView: WebView) {
        this.webView = webView
        webView.setBackgroundColor(Color.TRANSPARENT)
        // Dark backdrop behind the transparent WebView: where the page is transparent AND no opaque island
        // sits behind (e.g. the visualizer's transparent above-bar area, above the comb knockout), this
        // shows instead of Android's white default window — matching iOS and keeping the island "bars only".
        setBackgroundColor(Color.rgb(10, 12, 22)) // #0a0c16
        initialWebScale = currentWebScale(webView)
        lastWebScale = initialWebScale
        webView.setOnScrollChangeListener { _, scrollX, scrollY, _, _ -> repositionAll(scrollX, scrollY) }
        scaleObserver?.let { webView.viewTreeObserver.removeOnPreDrawListener(it) }
        scaleObserver = ViewTreeObserver.OnPreDrawListener {
            val scale = currentWebScale(webView)
            if (kotlin.math.abs(scale - lastWebScale) > 0.0001f) {
                lastWebScale = scale
                repositionAll(webView.scrollX, webView.scrollY)
            }
            true
        }.also { webView.viewTreeObserver.addOnPreDrawListener(it) }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val system = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
            systemGestureInsets = NISystemGestureInsets(
                system.left.toFloat(), system.top.toFloat(),
                system.right.toFloat(), system.bottom.toFloat(),
            )
            insets
        }
        ViewCompat.requestApplyInsets(this)
    }

    /** Terminal plugin teardown: break WebView/listener references before the host is restored. */
    fun dispose() {
        layoutAnimators.values.toList().forEach { it.cancel() }
        layoutAnimators.clear()
        val view = webView
        val observer = scaleObserver
        if (view != null) {
            view.setOnScrollChangeListener(null)
            if (observer != null && view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.removeOnPreDrawListener(observer)
            }
        }
        scaleObserver = null
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        systemGestureInsets = NISystemGestureInsets()
        onIslandVisibility = null
        gestureRoute.clear()
        lastRoute = null
        removeAllIslands()
        webView = null
    }

    @JvmOverloads
    fun registerIsland(
        id: String,
        view: View,
        overlay: Boolean = false,
        accessibilityOwner: String = "web",
    ) {
        hosts[id]?.let { removeView(it) }
        hosts[id] = view
        view.visibility = View.GONE
        view.pivotX = 0f
        view.pivotY = 0f
        view.clipToOutline = true
        // Single-control/decorative islands mirror semantics onto the DOM face. Multi-control
        // engines retain their real TalkBack subtree instead of collapsing into one broad proxy.
        view.importantForAccessibility = if (accessibilityOwner == "native") {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        if (overlay) {
            overlayIds.add(id)
            addView(view, LayoutParams(1, 1)) // appended = ABOVE the WebView (§6.1 overlay sheet)
        } else {
            addView(view, 0, LayoutParams(1, 1)) // index 0 = below the WebView
        }
    }

    fun island(id: String): View? = hosts[id]

    fun removeIsland(id: String) {
        hosts.remove(id)?.let { removeView(it) }
        visibleIds.remove(id)
        docRects.remove(id)
        overlayIds.remove(id)
        fixedIds.remove(id)
        interactiveIds = interactiveIds.filterNot { it == id }
        excludeDoc = excludeDoc - id
        order = order.filterNot { it == id }
        if (gestureRoute.current?.parent == null) {
            gestureRoute.clear()
        }
    }

    /** BATTERY: islands with live sensors pause them offscreen; the container reports CHANGES only. */
    var onIslandVisibility: ((String, Boolean) -> Unit)? = null
    private val visibleIds = HashSet<String>()

    private fun notifyVisibility() {
        // Generous margin (hysteresis): pausing sensors is for islands scrolled WELL away — a pip
        // dragged along the edge must not flap the camera session on/off per frame.
        val m = 0.5f * height
        for ((id, host) in hosts) {
            val renderedWidth = host.width * host.scaleX
            val renderedHeight = host.height * host.scaleY
            val vis = host.visibility == View.VISIBLE &&
                host.x + renderedWidth > -m && host.x < width + m &&
                host.y + renderedHeight > -m && host.y < height + m
            if (vis != visibleIds.contains(id)) {
                if (vis) visibleIds.add(id) else visibleIds.remove(id)
                onIslandVisibility?.invoke(id, vis)
            }
        }
    }

    /** C8 (council): zero active islands → opaque WebView (no full-screen alpha blend to pay).
     *  Change-guarded: applyLayout fires per frame during live resizes — an unconditional
     *  setBackgroundColor would invalidate the WebView every frame for nothing. */
    private var compositingActive = true
    fun setCompositingActive(active: Boolean) {
        if (active == compositingActive) return
        compositingActive = active
        webView?.setBackgroundColor(if (active) Color.TRANSPARENT else Color.rgb(10, 12, 22))
    }

    /** Page navigation/reload: tear down every island host and all ledger state. */
    /** Page backdrop color (NativeIslands.setBackdrop): lag/settle gaps reveal page-colored
     *  backing instead of black. */
    fun setBackdrop(hex: String) {
        try { setBackgroundColor(android.graphics.Color.parseColor(hex)) } catch (_: Exception) {}
    }

    fun removeAllIslands(keep: Set<String> = emptySet()) {
        // Persistent islands (process-singleton engines: Godot terminates on ANY window detach)
        // stay parented here — hidden until the next page's ledger re-frames them.
        for ((id, host) in hosts) {
            if (id in keep) host.visibility = View.INVISIBLE else removeView(host)
        }
        hosts.keys.retainAll(keep)
        visibleIds.clear()
        docRects.keys.retainAll(keep)
        overlayIds.retainAll(keep)
        fixedIds.retainAll(keep)
        order = emptyList()
        interactiveIds = emptyList()
        excludeDoc = emptyMap()
        gestureRoute.clear()
        lastRoute = null
    }

    fun applyLedger(
        components: List<IslandComponentK>,
        order: List<String>,
        exclude: Map<String, List<IslandRectK>>,
    ) {
        // A ledger is authoritative (animation settle or an unrelated scene change).
        layoutAnimators.values.toList().forEach { it.cancel() }
        layoutAnimators.clear()
        this.order = order
        this.excludeDoc = exclude
        val activeInteractive = components
            .filter { it.interactive && it.active && it.rect != null }
            .map { it.id }
            .toSet()
        interactiveIds = order.filter { it in activeInteractive }
        // An island REMOVED from the page vanishes from the ledger — hide its host or it ghosts.
        val liveIds = components.mapTo(HashSet()) { it.id }
        for ((id, host) in hosts) {
            if (id !in liveIds) {
                host.visibility = View.GONE
                docRects.remove(id)
            }
        }
        for (c in components) {
            val host = hosts[c.id] ?: continue
            val rect = c.rect
            if (!c.active || rect == null || rect.w < 1f) {
                host.visibility = View.GONE
                docRects.remove(c.id)
                fixedIds.remove(c.id)
                continue
            }
            // OVERLAY hosts (§6.1) sit above the WebView. No bleed (no knockout seam to cover).
            // Fixed ones pin to the viewport rect once and never translate with scroll.
            if (c.id in overlayIds) {
                host.visibility = View.VISIBLE
                val ow = (rect.w * density).roundToInt()
                val oh = (rect.h * density).roundToInt()
                val olp = host.layoutParams as LayoutParams
                if (olp.width != ow || olp.height != oh) {
                    olp.width = ow; olp.height = oh
                    host.layoutParams = olp
                }
                val oRadius = rect.r * density
                host.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        outline.setRoundRect(0, 0, v.width, v.height, oRadius)
                    }
                }
                if (c.fixedPos) {
                    fixedIds.add(c.id)
                    docRects[c.id] = rect // screen coords for occlusion checks
                } else {
                    fixedIds.remove(c.id)
                    docRects[c.id] = rect // doc coords; repositionAll translates
                }
                continue
            }
            docRects[c.id] = rect
            host.visibility = View.VISIBLE
            val w = (rect.w * density).roundToInt() + 2 * bleed
            val h = (rect.h * density).roundToInt() + 2 * bleed
            val lp = host.layoutParams as LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                host.layoutParams = lp
            }
            val radius = rect.r * density + bleed
            host.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radius)
                }
            }
        }
        applyOrder()
        webView?.let { repositionAll(it.scrollX, it.scrollY) }
    }

    /** Drag fast-path: update only the given islands' doc positions + retranslate. No re-size /
     *  re-order / re-outline / exclude recompute — keeps a finger-tracked island smooth. */
    fun reposition(moves: Map<String, Pair<Float, Float>>) {
        for ((id, pos) in moves) {
            val existing = docRects[id] ?: continue
            docRects[id] = existing.copy(x = pos.first, y = pos.second)
        }
        webView?.let { repositionAll(it.scrollX, it.scrollY) }
    }

    /** One-shot browser-sampled CSS/WAAPI replay. ValueAnimator advances geometry and hit state
     * natively; no frame crosses the Capacitor bridge. */
    fun animateLayout(tracks: List<IslandAnimationTrackK>) {
        for (track in tracks) {
            val host = hosts[track.id] ?: continue
            if (track.frames.size < 2 || track.durationMs < 1 || track.id in overlayIds) continue
            layoutAnimators.remove(track.id)?.cancel()
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = track.durationMs
                interpolator = LinearInterpolator()
                addUpdateListener { value ->
                    val progress = value.animatedValue as Float
                    val upper = track.frames.indexOfFirst { it.at >= progress }.let {
                        if (it < 0) track.frames.lastIndex else it
                    }
                    val left = track.frames[maxOf(0, upper - 1)]
                    val right = track.frames[upper]
                    val span = (right.at - left.at).takeIf { it > 0f } ?: 1f
                    val t = ((progress - left.at) / span).coerceIn(0f, 1f)
                    fun mix(a: Float, b: Float) = a + (b - a) * t
                    val r = IslandRectK(
                        mix(left.rect.x, right.rect.x), mix(left.rect.y, right.rect.y),
                        mix(left.rect.w, right.rect.w), mix(left.rect.h, right.rect.h),
                        mix(left.rect.r, right.rect.r),
                    )
                    docRects[track.id] = r
                    for (target in track.exclusionTargets) {
                        val rects = excludeDoc[target.island]?.toMutableList() ?: continue
                        if (target.index !in rects.indices) continue
                        rects[target.index] = r
                        excludeDoc = excludeDoc + (target.island to rects)
                    }
                    val lp = host.layoutParams as LayoutParams
                    val w = (r.w * density).roundToInt() + 2 * bleed
                    val h = (r.h * density).roundToInt() + 2 * bleed
                    if (lp.width != w || lp.height != h) {
                        lp.width = w; lp.height = h; host.layoutParams = lp
                    }
                    val radius = r.r * density + bleed
                    host.outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, outline: Outline) {
                            outline.setRoundRect(0, 0, v.width, v.height, radius)
                        }
                    }
                    host.invalidateOutline()
                    webView?.let { repositionAll(it.scrollX, it.scrollY) }
                }
            }
            layoutAnimators[track.id] = animator
            animator.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (layoutAnimators[track.id] === animator) layoutAnimators.remove(track.id)
                }
            })
            animator.start()
        }
    }

    private fun applyOrder() {
        // The ledger's order names EVERY island on the page; hosts exist only for the ones whose
        // native side mounted (unknown types degrade web-side, B5). Walk the order but assign
        // COMPACT child indices — using the ledger index raw overflows childCount and crashes
        // (IndexOutOfBounds caught by the 13-island demo2, 2026-07-04).
        var childIndex = 0
        order.forEach { id ->
            val host = hosts[id] ?: return@forEach
            // Overlay hosts stay where registration put them — ABOVE the WebView. Reordering them
            // into the below-WebView compact range would drag the glass under the page.
            if (id in overlayIds) return@forEach
            val target = childIndex.coerceAtMost(childCount - 1)
            if (indexOfChild(host) != target) {
                removeView(host)
                addView(host, target.coerceAtMost(childCount))
            }
            childIndex++
        }
    }

    private fun repositionAll(scrollX: Int, scrollY: Int) {
        val scale = cssScale()
        val zoom = scale / density
        for ((id, host) in hosts) {
            if (host.visibility != View.VISIBLE) continue
            val r = docRects[id] ?: continue
            val b = if (id in overlayIds) 0 else bleed // overlays carry no bleed
            host.scaleX = zoom
            host.scaleY = zoom
            val screen = NIContainerGeometry.screenRect(
                r,
                scale,
                scrollX.toFloat(),
                scrollY.toFloat(),
                id in fixedIds,
            )
            // Integral-pixel positions: a fractional translation composites the WHOLE island
            // through bilinear resampling — the "components look blurry" report (2026-07-04).
            host.translationX = Math.round(screen.left).toFloat() - b * zoom
            host.translationY = Math.round(screen.top).toFloat() - b * zoom
        }
        notifyVisibility()
    }

    @Suppress("DEPRECATION")
    private fun currentWebScale(view: WebView): Float = view.scale.takeIf { it.isFinite() && it > 0f } ?: 1f

    private fun cssScale(): Float = NIContainerGeometry.cssScale(
        density,
        initialWebScale,
        webView?.let(::currentWebScale) ?: lastWebScale,
    )

    private fun screenRectOf(id: String, r: IslandRectK): NIViewRect {
        val sx = (webView?.scrollX ?: 0).toFloat()
        val sy = (webView?.scrollY ?: 0).toFloat()
        return NIContainerGeometry.screenRect(r, cssScale(), sx, sy, id in fixedIds)
    }

    /**
     * Sentinel-lite (ported from the Gate-1/WYWH prototype): decide ownership at
     * touch-down. A point inside an interactive island's screen rect — and NOT inside any
     * web/native rect stacked above it (`exclude`) — routes the whole gesture into that
     * island (offset coords, so pinch's later pointers work too); else it flows to the
     * WebView on top. So a pan on the map pans the map; a pan starting on web scrolls.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val routeAction = when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> NIGestureRouteState.Action.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> NIGestureRouteState.Action.POINTER_DOWN
            MotionEvent.ACTION_POINTER_UP -> NIGestureRouteState.Action.POINTER_UP
            MotionEvent.ACTION_UP -> NIGestureRouteState.Action.UP
            MotionEvent.ACTION_CANCEL -> NIGestureRouteState.Action.CANCEL
            else -> NIGestureRouteState.Action.MOVE
        }
        var downTarget: View? = null
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val decision = pickTarget(ev.x, ev.y)
            lastRoute = decision
            downTarget = decision.island?.let { hosts[it] }
        }
        // OBSERVE-TEE: forward coordinates to observer islands under the point, whoever owns
        // the gesture. Native-rate, zero bridge; ownership/routing below is untouched.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN ||
            ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
            ev.actionMasked == MotionEvent.ACTION_MOVE
        ) {
            for (pointerIndex in 0 until ev.pointerCount) {
                val pointerDown = (ev.actionMasked == MotionEvent.ACTION_DOWN && pointerIndex == 0) ||
                    (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN && pointerIndex == ev.actionIndex)
                for ((id, host) in hosts) {
                    if (host is TouchObserver && host.isShown) {
                        val local = NIContainerGeometry.localPoint(
                            ev.getX(pointerIndex), ev.getY(pointerIndex),
                            host.x, host.y, host.scaleX, host.scaleY,
                        )
                        val excluded = excludeDoc[id]?.any { screenRectOf(id, it).contains(ev.getX(pointerIndex), ev.getY(pointerIndex)) } ?: false
                        val inHost = local.x >= 0f && local.y >= 0f && local.x < host.width && local.y < host.height
                        if (NIObserverRouting.shouldObserve(inHost, excluded)) {
                            host.observeTouch(local.x, local.y, pointerDown)
                        }
                    }
                }
            }
        }
        // route() returns the latched target for UP/CANCEL and only then clears it, so the native
        // owner always receives the terminal event. POINTER_DOWN never repicks ownership.
        val target = gestureRoute.route(routeAction, downTarget)
        val handled = if (target != null) {
            val copy = MotionEvent.obtain(ev)
            copy.offsetLocation(-target.x, -target.y)
            val sx = target.scaleX.takeIf { it.isFinite() && it > 0f } ?: 1f
            val sy = target.scaleY.takeIf { it.isFinite() && it > 0f } ?: 1f
            if (sx != 1f || sy != 1f) {
                copy.transform(Matrix().apply { setScale(1f / sx, 1f / sy) })
            }
            val result = target.dispatchTouchEvent(copy)
            copy.recycle()
            result
        } else {
            super.dispatchTouchEvent(ev)
        }
        return handled
    }

    private fun pickTarget(x: Float, y: Float): NIHitDecision {
        if (systemGestureInsets.contains(x, y, width.toFloat(), height.toFloat())) {
            return NIHitDecision("web", reason = "system_gesture_edge")
        }
        val candidates = ArrayList<NIHitCandidate>()
        // Walk the complete paint order. A topmost non-interactive island still occludes lower
        // interactive islands; skipping it would route through pixels the user cannot see.
        for (id in order.asReversed()) {
            val host = hosts[id] ?: continue
            if (host.visibility != View.VISIBLE) continue
            val r = docRects[id] ?: continue
            if (!screenRectOf(id, r).contains(x, y)) continue
            val excluded = excludeDoc[id]?.any { screenRectOf(id, it).contains(x, y) } ?: false
            candidates.add(NIHitCandidate(id, id in overlayIds, id in interactiveIds, excluded))
        }
        return NIHitRouting.decide(candidates)
    }

    /** Content-free snapshot for copyable visual-order/input-routing bug reports. */
    fun diagnosticSnapshot(): JSONObject {
        val view = webView
        val excluded = JSONObject()
        for ((id, rects) in excludeDoc.toSortedMap()) excluded.put(id, rects.size)
        val route = lastRoute?.let {
            JSONObject()
                .put("owner", it.owner)
                .put("reason", it.reason)
                .put("active", gestureRoute.current != null)
                .also { obj -> it.island?.let { id -> obj.put("island", id) } }
        }
        return JSONObject()
            .put("platform", "android")
            .put("containerInstalled", view != null)
            .put("mounted", JSONArray(hosts.keys.sorted()))
            .put("visible", JSONArray(hosts.filterValues { it.visibility == View.VISIBLE }.keys.sorted()))
            .put("order", JSONArray(order))
            .put("interactive", JSONArray(interactiveIds))
            .put("overlay", JSONArray(overlayIds.sorted()))
            .put("fixed", JSONArray(fixedIds.sorted()))
            .put("animations", JSONArray(layoutAnimators.keys.sorted()))
            .put("excludeCounts", excluded)
            .put("systemGestureInsets", JSONObject()
                .put("left", systemGestureInsets.left)
                .put("top", systemGestureInsets.top)
                .put("right", systemGestureInsets.right)
                .put("bottom", systemGestureInsets.bottom))
            .put("route", route ?: JSONObject.NULL)
            .put("scroll", JSONObject()
                .put("x", view?.scrollX ?: 0)
                .put("y", view?.scrollY ?: 0)
                .put("scale", if (view != null) cssScale() else density))
    }

    override fun onDetachedFromWindow() {
        val view = webView
        val observer = scaleObserver
        if (view != null && observer != null && view.viewTreeObserver.isAlive) {
            view.viewTreeObserver.removeOnPreDrawListener(observer)
        }
        scaleObserver = null
        super.onDetachedFromWindow()
    }
}
