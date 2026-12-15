package io.ionic.libs.ionnativeislandslib

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Keeps each island's native view under or over the WebView where the page lays the island out,
 * through the page's scroll, zoom and motions, and routes touches between them. This view is the
 * plane just above the WebView in its parent and [underlay] the one just below, both laid over it.
 */
// Made only by [install], never inflated.
@SuppressLint("ViewConstructor")
internal class NativeIslandsContainer(
    context: Context,
    /** The time every placement in a frame is made for. */
    private val clock: NIFrameClock,
    /** Where the page's samples put each inner scroller. */
    private val scrollFollow: NIScrollFollow,
) : FrameLayout(context), NIIslandStage {
    /** The WebView the planes sit beside, and what goes back to it when they leave. */
    private class Attachment(
        val webView: WebView,
        val pageClock: NIPageClock,
        val onIslandVisibility: (id: String, visible: Boolean) -> Unit,
        val originalBackground: Drawable?,
        val initialWebScale: Float,
        val preDraw: ViewTreeObserver.OnPreDrawListener,
    )

    /** The plane under the WebView. An island a gesture starts on keeps it, as it does on this plane. */
    private inner class Underlay : FrameLayout(context) {
        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            if (disallowIntercept) touches.claim()
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }
    }

    private val underlay = Underlay()

    /** The page scroll and zoom the islands were last placed for. */
    private class Viewport(
        val width: Int,
        val height: Int,
        val scrollX: Float,
        val scrollY: Float,
        val webScale: Float,
        val shift: Pair<Float, Float>,
    )

    private var attachment: Attachment? = null

    /** Called as a finger first lands over the WebView. */
    var onPageTouch: (() -> Unit)? = null
    private val webView: WebView? get() = attachment?.webView
    private var placedFor: Viewport? = null
    private val documentScroll = NIDocumentScroll()
    /** Whether the WebView's background is cleared for islands under it. */
    private var compositing = false
    /** The page's canvas colour the underlay is filled with, or null for the WebView's own background. */
    private var underlayArgb: Int? = null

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
    private val fingerScroll = NIFingerScroll(
        context,
        clock,
        scrollFollow,
        pageTime = ::pageTime,
        cssScale = { webView?.let(::cssScale) },
        scroller = { id -> scrollers.container(id) },
        place = { offset -> stepScrollOffsets(listOf(offset)) },
    )
    private val touches = NITouchRouter(ViewConfiguration.get(context).scaledTouchSlop.toFloat()) { event ->
        fingers.trackFinger(event, ::scrollerAt)
        fingerScroll.touch(event, ::scrollerAt)
        followTouch(event)
    }
    /** Where the page's last touch went, viewport CSS px: what a script drags with it follows it. */
    private var touch: Pair<Float, Float>? = null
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

    /** Whether the planes are on screen beside `webView`. */
    fun isBeside(webView: WebView?): Boolean = webView != null && parent != null && parent === webView.parent

    private fun attach(webView: WebView, pageClock: NIPageClock, onIslandVisibility: (String, Boolean) -> Unit) {
        val preDraw = ViewTreeObserver.OnPreDrawListener {
            keepBeside(webView)
            alignWith(webView)
            if (viewportChanged(webView)) repositionAll(webView)
            true
        }
        attachment = Attachment(webView, pageClock, onIslandVisibility, webView.background, currentWebScale(webView), preDraw)
        keepBeside(webView)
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

    /** Puts the planes just under and just over the WebView in its parent, again if something moved them. */
    private fun keepBeside(webView: WebView) {
        val parent = webView.parent as? ViewGroup ?: return
        val index = parent.indexOfChild(webView)
        if (underlay.parent === parent && this.parent === parent &&
            parent.indexOfChild(underlay) == index - 1 && parent.indexOfChild(this) == index + 1
        ) {
            return
        }
        (underlay.parent as? ViewGroup)?.removeView(underlay)
        (this.parent as? ViewGroup)?.removeView(this)
        val fill = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        parent.addView(underlay, parent.indexOfChild(webView), fill)
        parent.addView(this, parent.indexOfChild(webView) + 1, ViewGroup.LayoutParams(fill))
    }

    /** Moves both planes onto the WebView and clips them to it. */
    private fun alignWith(webView: WebView) {
        for (plane in arrayOf(this, underlay)) {
            plane.translationX = webView.left + webView.translationX - plane.left
            plane.translationY = webView.top + webView.translationY - plane.top
            val clip = plane.clipBounds
            if (clip == null || clip.right != webView.width || clip.bottom != webView.height) {
                plane.clipBounds = Rect(0, 0, webView.width, webView.height)
            }
        }
    }

    /** Takes the planes and every island off the WebView's parent and lets go of the WebView. */
    fun uninstall() {
        fingers.release()
        fingerScroll.stop()
        attachment?.let { current ->
            val observer = current.webView.viewTreeObserver
            if (observer.isAlive) observer.removeOnPreDrawListener(current.preDraw)
            current.webView.background = current.originalBackground
        }
        attachment = null
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        removeAllIslands()
        touches.clear()
        underlay.background = null
        (underlay.parent as? ViewGroup)?.removeView(underlay)
        (parent as? ViewGroup)?.removeView(this)
    }

    override val viewContext: Context get() = context

    override fun setIslandView(
        id: String,
        view: View,
        accessibility: NativeIslandAccessibility,
        protectedSurface: Boolean,
    ) {
        val host = hosts[id]
        if (host != null) {
            touches.detach(host)
            host.replace(view, protectedSurface)
            return
        }
        val added = NativeIslandHost(context, view, accessibility, protectedSurface)
        hosts[id] = added
        addView(added, 0, topLeft(1, 1))
    }

    override fun removeIsland(id: String) {
        hosts.remove(id)?.let { host ->
            touches.detach(host)
            (host.parent as? ViewGroup)?.removeView(host)
        }
        forget(id)
    }

    override fun transferIsland(oldId: String, newId: String) {
        if (oldId == newId) return
        hosts.remove(oldId)?.let { hosts[newId] = it }
        forget(oldId)
    }

    override fun removeAllIslands() {
        for (host in hosts.values.toList()) {
            touches.detach(host)
            (host.parent as? ViewGroup)?.removeView(host)
        }
        hosts.clear()
        visibleIds.clear()
        install(NILayout.EMPTY)
        motionFrames.cancel()
        fingerScroll.stop()
        scrollers.clear()
        bridgeDocumentOffsetY = null
        documentScroll.update(null)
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
        documentScroll.update(next.documentScrollRange)
        scrollers.replaceTopology(next.scrollContainers, next.offsetSeq)
        if (next.scrollContainers.isEmpty()) bridgeDocumentOffsetY = null
        fingerScroll.laidOut()?.let { scrollers.step(listOf(it)) }
        for ((id, host) in hosts) {
            val component = components[id]
            val rect = component?.shownRect
            if (component == null || rect == null) {
                // A gesture on an island leaving the screen ends there, rather than acting on what is hidden.
                touches.detach(host)
                host.stow()
            } else {
                layOut(component, rect, host)
            }
        }
        applyOrder()
        webView?.let(::repositionAll)
        followMotions()
        // From the first island on, so a hole the page opens a frame early or closes a frame late never
        // shows the WebView's own background, which Chromium drops a frame or two after it is cleared.
        composite(compositing || next.components.any { it.active })
    }

    /** Lays `component`'s island out at its own size and shape for `rect`; [place] puts it on screen. */
    private fun layOut(component: IslandComponent, rect: IslandRect, host: NativeIslandHost) {
        NIHostPlacement.layOut(host, component, rect, density)
    }

    /** Puts each island on its plane, in the page's paint order. */
    private fun applyOrder() {
        for ((plane, view) in listOf(NIHostPlane.UNDERLAY to underlay, NIHostPlane.OVERLAY to this)) {
            val front = layout.order.filter { components[it]?.plane == plane }.mapNotNull(hosts::get)
            for (host in front) {
                if (host.parent === view) continue
                (host.parent as? ViewGroup)?.removeView(host)
                view.addView(host, topLeft(host.layoutParams.width, host.layoutParams.height))
            }
            val start = view.childCount - front.size
            if (start >= 0 && front.indices.all { view.getChildAt(start + it) === front[it] }) continue
            for (host in front) view.bringChildToFront(host)
        }
    }

    /** The motions that still run after `frameTimeNanos`. */
    private fun motionsRunningAfter(frameTimeNanos: Long): Set<String> {
        val now = NIMotionTime(pageTime(frameTimeNanos) ?: return emptySet())
        return layout.motions.filterValues { it.runsAfter(now) }.keys
    }

    /** Follows the page's running motions on every frame while the host app is in the foreground. */
    private fun followMotions() {
        runningMotions = motionsRunningAfter(clock.now())
        if (resumed && runningMotions.isNotEmpty()) motionFrames.post() else motionFrames.cancel()
    }

    /** Stops following the page's motions while the host app is in the background, and catches up after. */
    fun setResumed(resumed: Boolean) {
        val wasResumed = this.resumed
        this.resumed = resumed
        if (resumed) webView?.let(::repositionAll)
        if (resumed && !wasResumed) webView?.let(::redrawWhenShown)
        followMotions()
    }

    /**
     * Has the WebView draw the whole page again once its renderer is back on screen. Chromium can drop
     * the redraw a renderer asks for as it is shown when the page was mid-frame as it was hidden, and
     * with its tiles freed in the background the WebView then stays blank until input.
     */
    private fun redrawWhenShown(view: WebView) {
        // The callback runs after the renderer's first frame on screen, past the dropped redraw.
        view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (!resumed || webView !== view) return
                // A draw at another size makes the next draw on screen a full one.
                view.draw(Canvas(createBitmap(1, 1)))
                view.invalidate()
            }
        })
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
            layout.tints[id].orEmpty().any(::regionMoves) ||
            layout.blurs[id].orEmpty().any(::regionMoves)
    }

    private fun pageTime(frameTimeNanos: Long): Double? = attachment?.pageClock?.pageTime(frameTimeNanos)

    /** Moves what a script drags with the touch to where the finger is, ahead of the page's next layout. */
    private fun followTouch(event: MotionEvent) {
        val view = webView ?: return
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_MOVE) return
        val scale = cssScale(view)
        touch = event.getX(0) / scale to event.getY(0) / scale
        val dragged = layout.motions.filterValues(NIMotion::dragged).keys
        if (dragged.isNotEmpty()) repositionHosts(hosts.keys.filter { movesWith(it, dragged) }, projection(view))
    }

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
        val result = scrollers.apply(report.sequence, offsets) { admitted ->
            follow(admitted).also { fingerScroll.check(report) }.map(fingerScroll::shown).also { followed ->
                changedScrollIds = followed.mapNotNullTo(HashSet()) { offset ->
                    scrollers.container(offset.id)?.takeIf { it.offsetX != offset.x || it.offsetY != offset.y }?.id
                }
            }
        }
        if (result === NIScrollOffsetResult.Applied) {
            val documentMoved = documentOffsetY != null && bridgeDocumentOffsetY != documentOffsetY
            if (documentOffsetY != null) bridgeDocumentOffsetY = documentOffsetY
            report.documentScrollRange?.let(documentScroll::update)
            if (view != null) {
                when {
                    documentMoved || viewportChanged(view) -> repositionAll(view)
                    changedScrollIds.isNotEmpty() -> repositionScrollAffected(changedScrollIds, view)
                }
            }
        }
        return result
    }

    fun stepScrollOffsets(offsets: List<NIScrollOffset>) {
        val view = webView ?: return
        val changedScrollIds = scrollers.step(offsets.map(fingerScroll::shown))
        if (changedScrollIds.isNotEmpty()) repositionScrollAffected(changedScrollIds, view)
    }

    private fun repositionScrollAffected(changedScrollIds: Set<String>, view: WebView) {
        val painted = (layout.tints.keys + layout.blurs.keys).associateWith { id ->
            layout.tints[id].orEmpty() + layout.blurs[id].orEmpty()
        }
        val scrolled = islandsAffectedByScrollOffsets(changedScrollIds, components, layout.cutouts, painted) { id ->
            scrollers.container(id)?.scrollPath
        }
        // A motion timed by a scroller that moved has moved too.
        val timed = layout.motions.filterValues { motion -> changedScrollIds.any(motion::followsScroll) }.keys
        val animated = if (timed.isEmpty()) emptyList() else hosts.keys.filter { movesWith(it, timed) }
        repositionHosts(scrolled + animated, projection(view))
    }

    /**
     * Clears the WebView's background while islands under it show through, and fills the underlay
     * with what the WebView drew under the page. Otherwise the opaque WebView hides the underlay.
     */
    private fun composite(active: Boolean) {
        val current = attachment ?: return
        val original = { current.originalBackground?.constantState?.newDrawable(resources)?.mutate() }
        if (active != compositing) {
            compositing = active
            if (active) current.webView.setBackgroundColor(Color.TRANSPARENT) else current.webView.background = original()
        }
        // A new background lays the underlay out and redraws it, so it is set only when the fill changes.
        val canvas = if (active) layout.canvasArgb else null
        if (active == (underlay.background != null) && canvas == underlayArgb) return
        underlayArgb = canvas
        underlay.background = when {
            !active -> null
            canvas != null -> ColorDrawable(canvas)
            else -> original()
        }
    }

    @Suppress("DEPRECATION")
    private fun currentWebScale(view: WebView): Float = view.scale.takeIf { it.isFinite() && it > 0f } ?: 1f

    private fun documentScrollOf(view: WebView): Pair<Float, Float> =
        documentScroll.shown(
            view.scrollX,
            view.scrollY,
            zoomed = abs(currentWebScale(view) / (attachment?.initialWebScale ?: 1f) - 1f) > 0.0001f,
        )

    /** Screen px per CSS px: the density, zoomed as far as the page is from where it started. */
    private fun cssScale(view: WebView): Float = density * currentWebScale(view) / (attachment?.initialWebScale ?: 1f)

    private fun viewportChanged(view: WebView): Boolean {
        val placed = placedFor ?: return true
        return view.width != placed.width ||
            view.height != placed.height ||
            documentScrollOf(view) != Pair(placed.scrollX, placed.scrollY) ||
            abs(currentWebScale(view) - placed.webScale) > 0.0001f ||
            snapshotShift(view) != placed.shift
    }

    /** The page as `view` shows it now, with motions at `frameTimeNanos`. */
    private fun projection(view: WebView, frameTimeNanos: Long = clock.now()): NIScreenProjection {
        val (documentX, documentY) = documentScrollOf(view)
        return NIScreenProjection(
            scale = cssScale(view),
            rootScrollX = documentX,
            documentY = documentY,
            viewportWidth = view.width.toFloat(),
            viewportHeight = view.height.toFloat(),
            scrollers = scrollers,
            motions = layout.motions,
            pageTime = pageTime(frameTimeNanos),
            touch = touch,
            shift = snapshotShift(view),
        )
    }

    /** How far a launch snapshot's islands move to stay where they were in the window; none for a page's layout. */
    private fun snapshotShift(view: WebView): Pair<Float, Float> {
        val (savedX, savedY) = layout.webViewOrigin ?: return 0f to 0f
        val origin = IntArray(2)
        view.getLocationInWindow(origin)
        return origin[0] - savedX * density to origin[1] - savedY * density
    }

    private fun repositionAll(view: WebView, frameTimeNanos: Long = clock.now()) {
        val (scrollX, scrollY) = documentScrollOf(view)
        placedFor = Viewport(view.width, view.height, scrollX, scrollY, currentWebScale(view), snapshotShift(view))
        repositionHosts(hosts.keys, projection(view, frameTimeNanos))
    }

    private fun repositionHosts(ids: Iterable<String>, projection: NIScreenProjection) {
        NIHostPlacement.repositionHosts(
            ids = ids,
            hosts = hosts,
            components = components,
            layout = layout,
            projection = projection,
            density = density,
            visibleIds = visibleIds,
            onIslandVisibility = attachment?.onIslandVisibility,
        )
        // A culled host is far off screen: a gesture it holds would follow the finger there.
        for (id in ids) hosts[id]?.takeIf { it.isCulled }?.let(touches::detach)
    }

    // A gesture over the WebView goes to the island it lands on or to the page; with no island, past this plane.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val view = webView ?: return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) onPageTouch?.invoke()
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            (hosts.isEmpty() || event.x < 0f || event.y < 0f || event.x >= view.width || event.y >= view.height)
        ) {
            return false
        }
        return touches.dispatch(event, view) { islandsAt(event) }
    }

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

    /** The islands a touch going down as `event` can land on, topmost first, and how the page scrolls under each. */
    private fun islandsAt(event: MotionEvent): Sequence<NIIslandTouch> {
        val view = webView ?: return emptySequence()
        return targetsAt(event.x, event.y, projection(view)).map { id ->
            val component = components.getValue(id)
            val containers = scrollers.scrollports(component.scrollPath)
            val documentScrolls = component.coordinateSpace != NICoordinateSpace.VIEWPORT &&
                (view.canScrollVertically(1) || view.canScrollVertically(-1))
            NIIslandTouch(
                host = hosts.getValue(id),
                scrollsX = containers.any { it.scrollRangeX > MIN_SCROLL_RANGE },
                scrollsY = documentScrolls || containers.any { it.scrollRangeY > MIN_SCROLL_RANGE },
                edge = localSystemGestureInsets(view).swipeAxes(event.x, event.y, view.width.toFloat(), view.height.toFloat()),
            )
        }
    }

    private fun localSystemGestureInsets(view: WebView): NISystemGestureInsets {
        val origin = IntArray(2)
        view.getLocationInWindow(origin)
        val window = rootView
        return systemGestureInsets.within(
            left = origin[0].toFloat(),
            top = origin[1].toFloat(),
            right = (origin[0] + view.width).toFloat(),
            bottom = (origin[1] + view.height).toFloat(),
            windowWidth = window.width.toFloat(),
            windowHeight = window.height.toFloat(),
        )
    }

    /**
     * The islands under (x, y), topmost first, down to the first that is not interactive there: a
     * touch one of them declines goes to the next.
     */
    private fun targetsAt(x: Float, y: Float, projection: NIScreenProjection): Sequence<String> = sequence {
        for (id in layout.order.asReversed()) {
            val host = hosts[id] ?: continue
            val component = components[id] ?: continue
            val rect = component.shownRect ?: continue
            if (
                host.visibility != View.VISIBLE ||
                host.isCulled ||
                host.alpha == 0f ||
                host.islandAlpha == 0f ||
                !projection.drawn(component, rect).covers(x, y) ||
                projection.scrollports(component.scrollPath).any { !it.contains(x, y) } ||
                component.clips.any { !projection.region(it).covers(x, y) }
            ) {
                continue
            }
            val excluded = layout.exclusions[id].orEmpty().any { region ->
                !projection.fadedOut(region.motionPath) && projection.region(region).covers(x, y)
            }
            if (!component.interactive || excluded) return@sequence
            yield(id)
        }
    }

    companion object {
        /** Puts the island planes beside `webView`; null while the WebView has no parent. */
        fun install(
            webView: WebView,
            pageClock: NIPageClock,
            clock: NIFrameClock,
            scrollFollow: NIScrollFollow,
            onIslandVisibility: (id: String, visible: Boolean) -> Unit,
        ): NativeIslandsContainer? {
            if (webView.parent !is ViewGroup) return null
            val container = NativeIslandsContainer(webView.context, clock, scrollFollow)
            container.attach(webView, pageClock, onIslandVisibility)
            return container
        }
    }
}

/** Placement and offscreen visibility culling for [NativeIslandsContainer]'s hosts. */
internal object NIHostPlacement {
    fun layOut(host: NIPlacementHost, component: IslandComponent, rect: IslandRect, density: Float) {
        host.hostTransitionName = component.transitionTag
        val transform = component.transform
        val width = transform?.width ?: rect.width
        val height = transform?.height ?: rect.height
        host.layOutBody(
            (width * density).roundToInt(),
            (height * density).roundToInt(),
            rect.cornerRadii.fitted(width, height) * density,
        )
    }

    fun repositionHosts(
        ids: Iterable<String>,
        hosts: Map<String, NIPlacementHost>,
        components: Map<String, IslandComponent>,
        layout: NILayout,
        projection: NIScreenProjection,
        density: Float,
        visibleIds: MutableSet<String>,
        onIslandVisibility: ((String, Boolean) -> Unit)?,
    ) {
        for (id in ids) {
            val host = hosts[id] ?: continue
            if (host.isStowed) continue
            val component = components[id] ?: continue
            val rect = component.shownRect ?: continue
            place(id, host, component, rect, projection, layout, density)
        }
        notifyVisibility(ids, hosts, components, projection, visibleIds, onIslandVisibility)
    }

    /** Moves `host` over where the page draws `component` now, or culls it when it is well off screen. */
    private fun place(
        id: String,
        host: NIPlacementHost,
        component: IslandComponent,
        rect: IslandRect,
        projection: NIScreenProjection,
        layout: NILayout,
        density: Float,
    ) {
        val drawn = projection.drawn(component, rect)
        val scrollports = projection.scrollports(component.scrollPath)
        val margin = NIContainerGeometry.prewarmMargin(projection.viewport.bottom, density)
        if (!NIContainerGeometry.intersectsViewport(drawn.box, scrollports, projection.viewport, margin)) {
            host.cull()
            return
        }
        host.islandAlpha = component.opacity * projection.opacity(component.motionPath).toFloat()
        val placed = snapped(drawn.box)
        val width = ceil(placed.right - placed.left).toInt()
        val height = ceil(placed.bottom - placed.top).toInt()
        host.place(placed.left, placed.top, width, height, drawn.matrix * NIPlaneMap.scale(1f / density, 1f / density))
        clip(id, host, component, placed, projection, scrollports, layout)
    }

    /** Cuts the page's holes and tints into a host placed at `placed`, and clips it to its scrollports and clips. */
    private fun clip(
        id: String,
        host: NIPlacementHost,
        component: IslandComponent,
        placed: NIViewRect,
        projection: NIScreenProjection,
        scrollports: List<NIViewRect>,
        layout: NILayout,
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
            blurs = layout.blurs[id].orEmpty().mapNotNull { region ->
                val radius = region.blurRadius ?: return@mapNotNull null
                val projected = projection.region(region)
                if (projection.fadedOut(region.motionPath) || !NIContainerGeometry.intersects(placed, projected.rect)) {
                    return@mapNotNull null
                }
                NIBlur(projected.asCutout(left, top), radius * projection.scale)
            },
            scrollports = NIVisualCutoutGeometry.localize(left, top, scrollports) +
                component.clips.map { projection.region(it).asCutout(left, top) },
            viewport = NIVisualCutoutGeometry.localizeOne(left, top, projection.viewport),
        )
    }

    /** `screenRect` moved onto the nearest whole pixels. */
    private fun snapped(screenRect: NIViewRect): NIViewRect {
        val left = Math.round(screenRect.left).toFloat()
        val top = Math.round(screenRect.top).toFloat()
        return screenRect.copy(
            left = left,
            top = top,
            right = left + (screenRect.right - screenRect.left),
            bottom = top + (screenRect.bottom - screenRect.top),
        )
    }

    private fun notifyVisibility(
        ids: Iterable<String>,
        hosts: Map<String, NIPlacementHost>,
        components: Map<String, IslandComponent>,
        projection: NIScreenProjection,
        visibleIds: MutableSet<String>,
        onIslandVisibility: ((String, Boolean) -> Unit)?,
    ) {
        val listener = onIslandVisibility ?: return
        val margin = projection.viewport.bottom * 0.5f
        for (id in ids) {
            val host = hosts[id] ?: continue
            val component = components[id]
            val visible = !host.isStowed && component != null && nearScreen(component, projection, margin)
            if (visible != (id in visibleIds)) {
                if (visible) visibleIds.add(id) else visibleIds.remove(id)
                listener(id, visible)
            }
        }
    }

    /** Whether what shows of `component` through its scrollports is within `margin` of the screen. */
    private fun nearScreen(component: IslandComponent, projection: NIScreenProjection, margin: Float): Boolean {
        val rect = component.shownRect ?: return false
        return NIContainerGeometry.intersectsViewport(
            projection.drawn(component, rect).box,
            projection.scrollports(component.scrollPath),
            projection.viewport,
            margin,
        )
    }
}
