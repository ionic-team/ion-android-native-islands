package io.ionic.libs.ionnativeislandslib

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val UNDERLAY_BLEED_PX = 2

/**
 * Wraps the WebView and keeps each island's native view under or over it where the page lays the
 * island out, through the page's scroll, zoom and motions; routes touches between them.
 */
// Made only by [wrap], never inflated.
@SuppressLint("ViewConstructor")
internal class NativeIslandsContainer(
    context: Context,
    /** The time every placement in a frame is made for. */
    private val clock: NIFrameClock,
) : FrameLayout(context), NIIslandStage {
    /** The WebView this container wraps, and what goes back to it when the container lets go. */
    private class Attachment(
        val webView: WebView,
        val pageClock: NIPageClock,
        val onIslandVisibility: (id: String, visible: Boolean) -> Unit,
        val originalBackground: Drawable?,
        val initialWebScale: Float,
        val preDraw: ViewTreeObserver.OnPreDrawListener,
    )

    /** The page scroll and zoom the islands were last placed for. */
    private class Viewport(val scrollX: Int, val scrollY: Int, val webScale: Float)

    private var attachment: Attachment? = null
    private val webView: WebView? get() = attachment?.webView
    private var placedFor: Viewport? = null

    private val hosts = LinkedHashMap<String, NativeIslandHost>()

    /** The layout the islands are placed from, and its components by id. */
    private var layout = NILayout.EMPTY
    private var components: Map<String, IslandComponent> = emptyMap()
    private val scrollers = NIInnerScrollState()
    private var bridgeDocumentOffsetY: Float? = null
    private val visibleIds = HashSet<String>()
    private var systemGestureInsets = NISystemGestureInsets()
    private val density = resources.displayMetrics.density

    private val fingers = NIFingerTracker()
    private val touches = NITouchRouter(ViewConfiguration.get(context).scaledTouchSlop.toFloat()) { event ->
        fingers.trackFinger(event, ::scrollerAt)
    }
    /** Whether the host app is in the foreground; the page's motions are not followed while it is not. */
    private var resumed = true

    /** The motions that ran at the last placement: the islands they move are placed once more as they end. */
    private var runningMotions: Set<String> = emptySet()
    private val motionFrames = NIFrameLoop(clock) { frameTimeNanos ->
        val view = webView ?: return@NIFrameLoop false
        val running = motionsRunningAfter(frameTimeNanos)
        val moving = runningMotions + running
        runningMotions = running
        repositionHosts(hosts.keys.filter { movesWith(it, moving) }, projection(view, frameTimeNanos))
        running.isNotEmpty()
    }

    /** The newest layout generation applied; -1 before one, or when layouts carry none. */
    val installedLayoutSeq: Long get() = layout.layoutSeq

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        webView?.measure(
            MeasureSpec.makeMeasureSpec(measuredWidth - paddingLeft - paddingRight, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(measuredHeight - paddingTop - paddingBottom, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        webView?.layout(paddingLeft, paddingTop, width - paddingRight, height - paddingBottom)
    }

    /** Whether this container is on screen around `webView`. */
    fun wraps(webView: WebView?): Boolean = parent != null && webView?.parent === this

    private fun attach(webView: WebView, pageClock: NIPageClock, onIslandVisibility: (String, Boolean) -> Unit) {
        val preDraw = ViewTreeObserver.OnPreDrawListener {
            if (viewportChanged(webView)) repositionAll(webView)
            true
        }
        attachment = Attachment(webView, pageClock, onIslandVisibility, webView.background, currentWebScale(webView), preDraw)
        restoreContainerBackground()
        webView.viewTreeObserver.addOnPreDrawListener(preDraw)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val system = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
            systemGestureInsets = NISystemGestureInsets(
                system.left.toFloat(),
                system.top.toFloat(),
                system.right.toFloat(),
                system.bottom.toFloat(),
            )
            insets
        }
        ViewCompat.requestApplyInsets(this)
    }

    /** Puts the WebView back where the container was and lets go of it and every island. */
    fun unwrap() {
        val webView = webView
        val parent = parent as? ViewGroup
        val index = parent?.indexOfChild(this) ?: -1
        val layoutParams = layoutParams
        if (webView != null) NativeIslandsScenes.unregister(webView)
        fingers.release()
        attachment?.let { current ->
            val observer = current.webView.viewTreeObserver
            if (observer.isAlive) observer.removeOnPreDrawListener(current.preDraw)
            current.webView.background = current.originalBackground
        }
        attachment = null
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        removeAllIslands()
        touches.clear()
        background = null
        if (parent != null && webView != null && webView.parent === this) {
            removeView(webView)
            parent.removeView(this)
            parent.addView(webView, index.coerceAtLeast(0).coerceAtMost(parent.childCount), layoutParams)
        }
    }

    override val viewContext: Context get() = context

    override fun setIslandView(
        id: String,
        view: View,
        accessibility: NativeIslandAccessibility,
        protectedSurface: NativeIslandSurfaceClip?,
    ) {
        val host = hosts[id]
        if (host != null) {
            touches.detach(host)
            host.replace(view, protectedSurface)
            return
        }
        val added = NativeIslandHost(context, view, accessibility, protectedSurface)
        hosts[id] = added
        addView(added, 0, LayoutParams(1, 1))
    }

    override fun removeIsland(id: String) {
        hosts.remove(id)?.let { host ->
            touches.detach(host)
            removeView(host)
        }
        forget(id)
    }

    override fun transferIsland(oldId: String, newId: String) {
        if (oldId == newId) return
        hosts.remove(oldId)?.let { hosts[newId] = it }
        forget(oldId)
    }

    override fun removeAllIslands() {
        restoreContainerBackground()
        for (host in hosts.values.toList()) {
            touches.detach(host)
            removeView(host)
        }
        hosts.clear()
        visibleIds.clear()
        install(NILayout.EMPTY)
        motionFrames.cancel()
        scrollers.clear()
        bridgeDocumentOffsetY = null
        composite(false)
    }

    private fun install(next: NILayout) {
        layout = next
        components = next.components.associateBy { it.id }
    }

    private fun forget(id: String) {
        visibleIds.remove(id)
        install(
            layout.copy(
                components = layout.components.filterNot { it.id == id },
                order = layout.order.filterNot { it == id },
                exclusions = layout.exclusions - id,
                cutouts = layout.cutouts - id,
                tints = layout.tints - id,
            ),
        )
    }

    fun acceptsLayout(layoutSeq: Long): Boolean = layoutSeq < 0L || layoutSeq > installedLayoutSeq

    fun applyLedger(next: NILayout) {
        if (!acceptsLayout(next.layoutSeq)) return
        install(next)
        val canvas = next.canvasArgb
        if (canvas == null) restoreContainerBackground() else setBackgroundColor(canvas)
        scrollers.replaceTopology(next.scrollContainers, next.offsetSeq)
        if (next.scrollContainers.isEmpty()) bridgeDocumentOffsetY = null
        for ((id, host) in hosts) {
            val component = components[id]
            val rect = component?.shownRect
            if (component == null || rect == null) host.stow() else layOut(component, rect, host)
        }
        applyOrder()
        webView?.let(::repositionAll)
        followMotions()
        composite(next.components.any { it.active })
    }

    /** Lays `component`'s island out at its own size and shape for `rect`; [place] puts it on screen. */
    private fun layOut(component: IslandComponent, rect: IslandRect, host: NativeIslandHost) {
        host.visibility = View.VISIBLE
        val transform = component.transform
        // An underlay drawn square reaches past its box, under the page's edge.
        val bleed = if (transform == null && component.plane == NIHostPlane.UNDERLAY) UNDERLAY_BLEED_PX else 0
        val width = transform?.width ?: rect.width
        val height = transform?.height ?: rect.height
        host.layOutBody(
            (width * density).roundToInt() + bleed,
            (height * density).roundToInt() + bleed,
            rect.cornerRadii.fitted(width, height) * density,
        )
    }

    private fun applyOrder() {
        fun hostsOn(plane: NIHostPlane) = layout.order.filter { components[it]?.plane == plane }.mapNotNull(hosts::get)
        val front = hostsOn(NIHostPlane.UNDERLAY) + listOfNotNull(webView) + hostsOn(NIHostPlane.OVERLAY)
        val start = childCount - front.size
        if (start >= 0 && front.indices.all { getChildAt(start + it) === front[it] }) return
        for (child in front) bringChildToFront(child)
    }

    /** The motions that still run after `frameTimeNanos`. */
    private fun motionsRunningAfter(frameTimeNanos: Long): Set<String> {
        val now = pageTime(frameTimeNanos) ?: return emptySet()
        return layout.motions.filterValues { it.runsAfter(now) }.keys
    }

    /** Follows the page's running motions on every frame while the host app is in the foreground. */
    private fun followMotions() {
        runningMotions = motionsRunningAfter(clock.now())
        if (resumed && runningMotions.isNotEmpty()) motionFrames.post() else motionFrames.cancel()
    }

    /** Stops following the page's motions while the host app is in the background, and catches up after. */
    fun setResumed(resumed: Boolean) {
        this.resumed = resumed
        if (resumed) webView?.let(::repositionAll)
        followMotions()
    }

    /** Whether one of `motions` moves island `id`: its box, a clip, cut or tint, or a scroller they sit in. */
    private fun movesWith(id: String, motions: Set<String>): Boolean {
        val component = components[id] ?: return false
        fun scrollerMoves(scrollPath: List<String>) =
            scrollPath.any { scroller -> scrollers.container(scroller)?.motionPath?.any(motions::contains) == true }
        fun regionMoves(region: NIRegion) = region.motionPath.any(motions::contains) || scrollerMoves(region.scrollPath)
        return component.motionPath.any(motions::contains) ||
            scrollerMoves(component.scrollPath) ||
            component.clips.any(::regionMoves) ||
            layout.cutouts[id].orEmpty().any(::regionMoves) ||
            layout.tints[id].orEmpty().any(::regionMoves)
    }

    private fun pageTime(frameTimeNanos: Long): Double? = attachment?.pageClock?.pageTime(frameTimeNanos)

    /**
     * Moves the islands to `report`'s scroller offsets, as `follow` carries them on, when it fits the
     * installed layout.
     */
    fun applyScrollOffsets(
        report: NIOffsetReport,
        follow: (List<NIScrollOffset>) -> List<NIScrollOffset> = { it },
    ): NIScrollOffsetResult {
        val reported = report.offsets
        val documentOffsetY = report.documentOffsetY
        val offsets = offsetsForLayout(reported, report.layoutSeq, installedLayoutSeq) { scrollers.container(it) != null }
            ?: return NIScrollOffsetResult.Future
        if (offsets.isEmpty() && reported.isNotEmpty()) return NIScrollOffsetResult.Stale
        var changedScrollIds: Set<String> = emptySet()
        val view = webView
        val globalChange =
            (documentOffsetY != null && bridgeDocumentOffsetY != documentOffsetY) || (view != null && viewportChanged(view))
        val result = scrollers.apply(report.sequence, offsets) { admitted ->
            follow(admitted).also { followed ->
                changedScrollIds = followed.mapNotNullTo(HashSet()) { offset ->
                    scrollers.container(offset.id)?.takeIf { it.offsetX != offset.x || it.offsetY != offset.y }?.id
                }
            }
        }
        if (result === NIScrollOffsetResult.Applied) {
            if (documentOffsetY != null) bridgeDocumentOffsetY = documentOffsetY
            if (view != null) {
                when {
                    globalChange -> repositionAll(view)
                    changedScrollIds.isNotEmpty() -> repositionScrollAffected(changedScrollIds, view)
                }
            }
        }
        return result
    }

    fun stepScrollOffsets(offsets: List<NIScrollOffset>) {
        val view = webView ?: return
        val changedScrollIds = scrollers.step(offsets)
        if (changedScrollIds.isNotEmpty()) repositionScrollAffected(changedScrollIds, view)
    }

    private fun repositionScrollAffected(changedScrollIds: Set<String>, view: WebView) {
        val affected = islandsAffectedByScrollOffsets(changedScrollIds, components, layout.cutouts, layout.tints) { id ->
            scrollers.container(id)?.scrollPath
        }
        repositionHosts(affected, projection(view))
    }

    /** Clears the WebView's background while it composites islands under it, and restores it after. */
    private fun composite(active: Boolean) {
        val current = attachment ?: return
        if (active) {
            current.webView.setBackgroundColor(Color.TRANSPARENT)
        } else {
            current.webView.background = current.originalBackground?.constantState?.newDrawable(resources)?.mutate()
        }
    }

    private fun restoreContainerBackground() {
        background = attachment?.originalBackground?.constantState?.newDrawable(resources)?.mutate()
    }

    @Suppress("DEPRECATION")
    private fun currentWebScale(view: WebView): Float = view.scale.takeIf { it.isFinite() && it > 0f } ?: 1f

    /** Screen px per CSS px: the density, zoomed as far as the page is from where it started. */
    private fun cssScale(view: WebView): Float = density * currentWebScale(view) / (attachment?.initialWebScale ?: 1f)

    private fun viewportChanged(view: WebView): Boolean {
        val placed = placedFor ?: return true
        return view.scrollX != placed.scrollX ||
            view.scrollY != placed.scrollY ||
            abs(currentWebScale(view) - placed.webScale) > 0.0001f
    }

    /** The page as `view` shows it now, with motions at `frameTimeNanos`. */
    private fun projection(view: WebView, frameTimeNanos: Long = clock.now()) =
        NIScreenProjection(
            scale = cssScale(view),
            rootScrollX = view.scrollX.toFloat(),
            documentY = view.scrollY.toFloat(),
            viewportWidth = width.toFloat(),
            viewportHeight = height.toFloat(),
            scrollers = scrollers,
            motions = layout.motions,
            time = pageTime(frameTimeNanos),
        )

    private fun repositionAll(view: WebView, frameTimeNanos: Long = clock.now()) {
        placedFor = Viewport(view.scrollX, view.scrollY, currentWebScale(view))
        repositionHosts(hosts.keys, projection(view, frameTimeNanos))
    }

    private fun repositionHosts(ids: Iterable<String>, projection: NIScreenProjection) {
        for (id in ids) {
            val host = hosts[id] ?: continue
            if (host.visibility != View.VISIBLE) continue
            val component = components[id] ?: continue
            val rect = component.shownRect ?: continue
            place(id, host, component, rect, projection)
        }
        notifyVisibility(ids, projection)
    }

    /** Moves `host` over where the page draws `component` now, draws the island there as the page does, then clips it. */
    private fun place(
        id: String,
        host: NativeIslandHost,
        component: IslandComponent,
        rect: IslandRect,
        projection: NIScreenProjection,
    ) {
        host.alpha = component.opacity * projection.opacity(component.motionPath).toFloat()
        val drawn = projection.drawn(component, rect)
        val underlay = component.plane == NIHostPlane.UNDERLAY
        val bleed = if (underlay) UNDERLAY_BLEED_PX else 0
        val placed = snapped(drawn.box, underlay)
        val width = ceil(placed.right - placed.left).toInt() + bleed
        val height = ceil(placed.bottom - placed.top).toInt() + bleed
        host.place(placed.left, placed.top, width, height, drawn.matrix * NIAffine.scale(1f / density, 1f / density))
        clip(id, host, component, placed, projection)
    }

    /** Cuts the page's holes and tints into a host placed at `placed`, and clips it to its scrollports and clips. */
    private fun clip(
        id: String,
        host: NativeIslandHost,
        component: IslandComponent,
        placed: NIViewRect,
        projection: NIScreenProjection,
    ) {
        val left = placed.left
        val top = placed.top
        host.clip(
            cutouts = layout.cutouts[id].orEmpty().mapNotNull { region ->
                if (projection.fadedOut(region.motionPath)) null else projection.region(region).asCutout(left, top)
            },
            tints = layout.tints[id].orEmpty().mapNotNull { region ->
                val color = region.color ?: return@mapNotNull null
                val projected = projection.region(region)
                if (!NIContainerGeometry.intersects(placed, projected.rect)) return@mapNotNull null
                NITint(projected.asCutout(left, top), color.argb(projection.opacity(region.motionPath)), region.alphaStops)
            },
            scrollports = NIVisualCutoutGeometry.localize(left, top, projection.scrollports(component.scrollPath)) +
                component.clips.map { projection.region(it).asCutout(left, top) },
            viewport = NIVisualCutoutGeometry.localizeOne(left, top, NIViewRect(0f, 0f, width.toFloat(), height.toFloat())),
        )
    }

    /** `screenRect` moved onto whole pixels: an underlay down and left, under its bleed. */
    private fun snapped(screenRect: NIViewRect, underlay: Boolean): NIViewRect {
        val left = if (underlay) floor(screenRect.left) else Math.round(screenRect.left).toFloat()
        val top = if (underlay) floor(screenRect.top) else Math.round(screenRect.top).toFloat()
        return screenRect.copy(
            left = left,
            top = top,
            right = left + (screenRect.right - screenRect.left),
            bottom = top + (screenRect.bottom - screenRect.top),
        )
    }

    private fun notifyVisibility(ids: Iterable<String>, projection: NIScreenProjection) {
        val onIslandVisibility = attachment?.onIslandVisibility ?: return
        val margin = height * 0.5f
        for (id in ids) {
            val host = hosts[id] ?: continue
            val component = components[id]
            val visible = host.isVisible && component != null && nearScreen(component, projection, margin)
            if (visible != (id in visibleIds)) {
                if (visible) visibleIds.add(id) else visibleIds.remove(id)
                onIslandVisibility(id, visible)
            }
        }
    }

    /** Whether what shows of `component` through its scrollports is within `margin` of the screen. */
    private fun nearScreen(component: IslandComponent, projection: NIScreenProjection, margin: Float): Boolean {
        val rect = component.shownRect ?: return false
        var visible = projection.drawn(component, rect).box
        for (scrollport in projection.scrollports(component.scrollPath)) {
            visible = NIContainerGeometry.intersection(visible, scrollport) ?: return false
        }
        return visible.right > -margin && visible.left < width + margin &&
            visible.bottom > -margin && visible.top < height + margin
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        touches.dispatch(event, webView) { islandAt(event) } || super.dispatchTouchEvent(event)

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept) touches.claim()
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    /** [NIFingerTracker.fingerScrollVelocity] at the page's current zoom, through the scroller's transform. */
    fun fingerScrollVelocity(scrollerId: String): Pair<Float, Float>? {
        val view = webView ?: return null
        val (x, y) = fingers.fingerScrollVelocity(scrollerId, cssScale(view)) ?: return null
        val undrawn = scrollers.container(scrollerId)?.linear?.inverted() ?: return x to y
        return undrawn.mapX(x, y) to undrawn.mapY(x, y)
    }

    private fun scrollerAt(x: Float, y: Float): String? {
        val view = webView ?: return null
        val projection = projection(view)
        return scrollers.scrollableAt { projection.scroller(it).contains(x, y) }?.id
    }

    /** The island a touch going down as `event` lands on, and how the page scrolls under it. */
    private fun islandAt(event: MotionEvent): NIIslandTouch? {
        val view = webView ?: return null
        val id = pickTarget(event.x, event.y, projection(view)) ?: return null
        val component = components.getValue(id)
        val containers = scrollers.scrollports(component.scrollPath)
        val documentScrolls = component.coordinateSpace != NICoordinateSpace.VIEWPORT &&
            (view.canScrollVertically(1) || view.canScrollVertically(-1))
        return NIIslandTouch(
            host = hosts.getValue(id),
            scrollsX = containers.any { it.scrollRangeX > MIN_SCROLL_RANGE },
            scrollsY = documentScrolls || containers.any { it.scrollRangeY > MIN_SCROLL_RANGE },
            edge = localSystemGestureInsets().swipeAxes(event.x, event.y, width.toFloat(), height.toFloat()),
        )
    }

    private fun localSystemGestureInsets(): NISystemGestureInsets {
        val origin = IntArray(2)
        getLocationInWindow(origin)
        val window = rootView
        return systemGestureInsets.within(
            left = origin[0].toFloat(),
            top = origin[1].toFloat(),
            right = (origin[0] + width).toFloat(),
            bottom = (origin[1] + height).toFloat(),
            windowWidth = window.width.toFloat(),
            windowHeight = window.height.toFloat(),
        )
    }

    /** The island a touch at (x, y) goes to: the topmost one under it, when interactive there. */
    private fun pickTarget(x: Float, y: Float, projection: NIScreenProjection): String? {
        for (id in layout.order.asReversed()) {
            val host = hosts[id] ?: continue
            val component = components[id] ?: continue
            val rect = component.shownRect ?: continue
            if (
                host.visibility != View.VISIBLE ||
                host.alpha == 0f ||
                !projection.drawn(component, rect).covers(x, y) ||
                projection.scrollports(component.scrollPath).any { !it.contains(x, y) } ||
                component.clips.any { !projection.region(it).covers(x, y) }
            ) {
                continue
            }
            if (!component.interactive) return null
            val excluded = layout.exclusions[id].orEmpty().any { region ->
                !projection.fadedOut(region.motionPath) && projection.region(region).covers(x, y)
            }
            return id.takeUnless { excluded }
        }
        return null
    }

    companion object {
        /** Puts a new container in `webView`'s place around it; null while the WebView has no parent. */
        fun wrap(
            webView: WebView,
            pageClock: NIPageClock,
            clock: NIFrameClock,
            onIslandVisibility: (id: String, visible: Boolean) -> Unit,
        ): NativeIslandsContainer? {
            val parent = webView.parent as? ViewGroup ?: return null
            val container = NativeIslandsContainer(webView.context, clock)
            val index = parent.indexOfChild(webView)
            val layoutParams = webView.layoutParams
            parent.removeView(webView)
            container.addView(
                webView,
                layoutParams as? FrameLayout.LayoutParams
                    ?: FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            parent.addView(container, index, layoutParams)
            container.attach(webView, pageClock, onIslandVisibility)
            NativeIslandsScenes.register(webView, container)
            return container
        }
    }
}
