package io.ionic.libs.ionnativeislandslib

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.graphics.withClip
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt
import kotlin.math.ceil
import kotlin.math.floor

internal data class IslandRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val cornerRadius: Float,
)

internal data class IslandComponent(
    val id: String,
    val type: String,
    val rect: IslandRect?,
    val interactive: Boolean,
    val active: Boolean,
    val scrollPath: List<String> = emptyList(),
    val motionDependencies: Set<String> = emptySet(),
    val plane: NIHostPlane = NIHostPlane.UNDERLAY,
    val coordinateSpace: NICoordinateSpace = NICoordinateSpace.DOCUMENT,
)

internal enum class NIHostPlane {
    UNDERLAY,
    OVERLAY,
}

internal enum class NICoordinateSpace {
    DOCUMENT,
    VIEWPORT,
}

internal data class NIRegion(
    val rect: IslandRect,
    val scrollPath: List<String>,
    val coordinateSpace: NICoordinateSpace,
)

internal data class NIPlaneOrder(
    val underlays: List<String>,
    val overlays: List<String>,
)

internal fun partitionPlaneOrder(
    order: List<String>,
    planes: Map<String, NIHostPlane>,
): NIPlaneOrder =
    NIPlaneOrder(
        underlays = order.filter { planes[it] == NIHostPlane.UNDERLAY },
        overlays = order.filter { planes[it] == NIHostPlane.OVERLAY },
    )

internal data class NIVisualCutout(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadius: Float,
    /**
     * Scrollports clipping this region's own paint. Only the surviving part
     * covers anything, so a cutout subtracts its rect intersected with these.
     */
    val clips: List<NIVisualCutout> = emptyList(),
)

/**
 * A region and the scrollports clipping its own paint, both in view pixels.
 * Only the surviving part covers anything, and that is one rule with two
 * consumers, the drawing clip and the hit test, so neither can drift.
 */
internal data class NIProjectedRegion(
    val rect: NIViewRect,
    val clips: List<NIViewRect>,
) {
    fun covers(
        x: Float,
        y: Float,
    ): Boolean = rect.contains(x, y) && clips.all { it.contains(x, y) }

    fun asCutout(
        island: NIViewRect,
        zoom: Float,
    ): NIVisualCutout =
        NIVisualCutoutGeometry.localizeOne(island, rect, zoom).copy(
            clips = NIVisualCutoutGeometry.localize(island, clips, zoom),
        )
}

internal object NIRegionProjection {
    /**
     * A region carries its own scroll path and space, so only it needs the
     * projector. Its clipping scrollports arrive already on screen, each
     * projected from its own origin.
     */
    fun project(
        region: NIRegion,
        scrollports: List<NIViewRect>,
        toScreen: (IslandRect, List<String>, NICoordinateSpace) -> NIViewRect,
    ): NIProjectedRegion =
        NIProjectedRegion(
            rect = toScreen(region.rect, region.scrollPath, region.coordinateSpace),
            clips = scrollports,
        )
}

internal object NIVisualCutoutGeometry {
    fun localize(
        island: IslandRect,
        cutouts: List<IslandRect>,
        density: Float,
    ): List<NIVisualCutout> =
        cutouts.map { cutout ->
            NIVisualCutout(
                left = (cutout.x - island.x) * density,
                top = (cutout.y - island.y) * density,
                right = (cutout.x + cutout.width - island.x) * density,
                bottom = (cutout.y + cutout.height - island.y) * density,
                cornerRadius = NIContainerGeometry.clampedCornerRadius(cutout) * density,
            )
        }

    fun localizeOne(
        island: NIViewRect,
        cutout: NIViewRect,
        zoom: Float,
    ): NIVisualCutout =
        NIVisualCutout(
            left = (cutout.left - island.left) / zoom,
            top = (cutout.top - island.top) / zoom,
            right = (cutout.right - island.left) / zoom,
            bottom = (cutout.bottom - island.top) / zoom,
            cornerRadius = cutout.cornerRadius / zoom,
        )

    fun localize(
        island: NIViewRect,
        cutouts: List<NIViewRect>,
        zoom: Float,
    ): List<NIVisualCutout> =
        cutouts.map { cutout -> localizeOne(island, cutout, zoom) }
}

internal object NIProtectedClipGeometry {
    private fun intersect(a: NIViewRect, b: NIVisualCutout): NIViewRect? {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        return if (left < right && top < bottom) NIViewRect(left, top, right, bottom) else null
    }

    fun visibleRect(
        width: Int,
        height: Int,
        viewport: NIVisualCutout,
        scrollports: List<NIVisualCutout>,
        cutouts: List<NIVisualCutout>,
    ): NIViewRect? {
        if (viewport.cornerRadius != 0f) return null
        var visible = intersect(NIViewRect(0f, 0f, width.toFloat(), height.toFloat()), viewport)
            ?: return NIViewRect(0f, 0f, 0f, 0f)
        for (clip in scrollports) {
            if (clip.cornerRadius != 0f) return null
            visible = intersect(visible, clip) ?: return NIViewRect(0f, 0f, 0f, 0f)
        }
        for (cutout in cutouts) {
            if (cutout.cornerRadius != 0f || cutout.clips.any { it.cornerRadius != 0f }) return null
            var covered: NIViewRect? = NIViewRect(cutout.left, cutout.top, cutout.right, cutout.bottom)
            for (clip in cutout.clips) covered = covered?.let { intersect(it, clip) }
            val region = covered ?: continue
            val overlap = intersect(visible, NIVisualCutout(region.left, region.top, region.right, region.bottom, 0f)) ?: continue
            visible = when {
                overlap.left <= visible.left && overlap.right >= visible.right && overlap.top <= visible.top ->
                    visible.copy(top = overlap.bottom)
                overlap.left <= visible.left && overlap.right >= visible.right && overlap.bottom >= visible.bottom ->
                    visible.copy(bottom = overlap.top)
                overlap.top <= visible.top && overlap.bottom >= visible.bottom && overlap.left <= visible.left ->
                    visible.copy(left = overlap.right)
                overlap.top <= visible.top && overlap.bottom >= visible.bottom && overlap.right >= visible.right ->
                    visible.copy(right = overlap.left)
                else -> return null
            }
        }
        return visible
    }
}

private class NativeIslandHost(context: Context, private val protectedSurface: NativeIslandSurfaceClip?) : FrameLayout(context) {
    private var cutouts: List<NIVisualCutout> = emptyList()
    private var scrollports: List<NIVisualCutout> = emptyList()
    private var viewport: NIVisualCutout? = null
    private var clipDirty = true
    private val visiblePath = Path()
    private val cutoutPath = Path()
    private val clipPath = Path()

    init {
        protectedSurface?.setVisibleRect(Rect())
    }

    fun setProtectedClip(viewport: NIVisualCutout) {
        this.viewport = viewport
        protectedSurface?.setVisibleRect(NIProtectedClipGeometry.visibleRect(width, height, viewport, scrollports, cutouts)?.let {
            Rect(ceil(it.left).toInt(), ceil(it.top).toInt(), floor(it.right).toInt(), floor(it.bottom).toInt())
        } ?: Rect())
    }

    fun setCutouts(value: List<NIVisualCutout>) {
        if (cutouts == value) return
        cutouts = value
        clipDirty = true
        invalidate()
    }

    fun setScrollports(value: List<NIVisualCutout>) {
        if (scrollports == value) return
        scrollports = value
        clipDirty = true
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        clipDirty = true
        viewport?.let(::setProtectedClip)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (cutouts.isEmpty() && scrollports.isEmpty()) {
            super.dispatchDraw(canvas)
            return
        }
        rebuildClip()
        canvas.withClip(visiblePath) {
            super.dispatchDraw(this)
        }
    }

    private fun rebuildClip() {
        if (!clipDirty) return
        visiblePath.reset()
        visiblePath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        for (clip in scrollports) {
            cutoutPath.reset()
            cutoutPath.addRoundRect(
                RectF(clip.left, clip.top, clip.right, clip.bottom),
                clip.cornerRadius,
                clip.cornerRadius,
                Path.Direction.CW,
            )
            visiblePath.op(cutoutPath, Path.Op.INTERSECT)
        }
        for (cutout in cutouts) {
            cutoutPath.reset()
            cutoutPath.addRoundRect(
                RectF(cutout.left, cutout.top, cutout.right, cutout.bottom),
                cutout.cornerRadius,
                cutout.cornerRadius,
                Path.Direction.CW,
            )
            // Only the part of the region its own scroller still shows covers
            // anything. Subtracting the whole projected rect would punch holes
            // in native pixels where the web content is scrolled out of view.
            for (clip in cutout.clips) {
                clipPath.reset()
                clipPath.addRoundRect(
                    RectF(clip.left, clip.top, clip.right, clip.bottom),
                    clip.cornerRadius,
                    clip.cornerRadius,
                    Path.Direction.CW,
                )
                cutoutPath.op(clipPath, Path.Op.INTERSECT)
            }
            visiblePath.op(cutoutPath, Path.Op.DIFFERENCE)
        }
        clipDirty = false
    }
}

internal class NativeIslandsContainer(context: Context) : FrameLayout(context) {
    private var webView: WebView? = null
    private var originalWebViewBackground: Drawable? = null
    private var originalContainerBackground: Drawable? = null
    private val hosts = LinkedHashMap<String, NativeIslandHost>()
    private val documentRects = HashMap<String, IslandRect>()
    private var order: List<String> = emptyList()
    private var interactiveIds: Set<String> = emptySet()
    private var exclusions: Map<String, List<NIRegion>> = emptyMap()
    private var cutouts: Map<String, List<NIRegion>> = emptyMap()
    private var componentScrollPaths: Map<String, List<String>> = emptyMap()
    private var componentPlanes: Map<String, NIHostPlane> = emptyMap()
    private var componentCoordinateSpaces: Map<String, NICoordinateSpace> = emptyMap()
    private val innerScrollState = NIInnerScrollState()
    private val rootScrollRouter = NIRootScrollRouter()
    private var bridgeDocumentOffsetY: Float? = null
    private val gestureRoute = NIGestureRouteState<View>()
    private val visibleIds = HashSet<String>()
    private val density = resources.displayMetrics.density
    private var initialWebScale = 1f
    private var lastWebScale = 1f
    private var lastScrollX = Int.MIN_VALUE
    private var lastScrollY = Int.MIN_VALUE
    private var scaleObserver: ViewTreeObserver.OnPreDrawListener? = null
    private var systemGestureInsets = NISystemGestureInsets()
    /** Generation of the installed layout capture. */
    private var acceptedLayoutSeq = -1L

    /**
     * Whether this session sends generations, fixed by its first capture. A
     * producer that mixes the two formats has no coherent ordering, and an
     * unversioned capture would otherwise slip past every generation check.
     */
    private var generationAware: Boolean? = null

    private var lastRoutedEvent: MotionEvent? = null
    private class IslandGesture(val down: MotionEvent, val scrollsX: Boolean, val scrollsY: Boolean) {
        var claimed = false
    }

    private var islandGesture: IslandGesture? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    var onIslandVisibility: ((String, Boolean) -> Unit)? = null

    fun attach(webView: WebView) {
        this.webView = webView
        originalWebViewBackground = webView.background
        originalContainerBackground = originalWebViewBackground?.constantState?.newDrawable(resources)?.mutate()
        restoreContainerBackground()
        initialWebScale = currentWebScale(webView)
        lastWebScale = initialWebScale
        scaleObserver = ViewTreeObserver.OnPreDrawListener {
            val scale = currentWebScale(webView)
            val scaleChanged = kotlin.math.abs(scale - lastWebScale) > 0.0001f
            if (
                scaleChanged ||
                webView.scrollX != lastScrollX ||
                webView.scrollY != lastScrollY
            ) {
                lastWebScale = scale
                if (scaleChanged) rootScrollRouter.rebase(webView.scrollY / cssScale())
                repositionAll(webView.scrollX, webView.scrollY)
            }
            true
        }.also { webView.viewTreeObserver.addOnPreDrawListener(it) }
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

    fun dispose() {
        val view = webView
        val observer = scaleObserver
        if (view != null && observer != null && view.viewTreeObserver.isAlive) {
            view.viewTreeObserver.removeOnPreDrawListener(observer)
        }
        view?.background = originalWebViewBackground
        originalWebViewBackground = null
        originalContainerBackground = null
        scaleObserver = null
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        onIslandVisibility = null
        removeAllIslands()
        gestureRoute.clear()
        lastRoutedEvent?.recycle()
        lastRoutedEvent = null
        islandGesture?.down?.recycle()
        islandGesture = null
        webView = null
        background = null
    }

    fun registerIsland(
        id: String,
        view: View,
        accessibility: NativeIslandAccessibility,
        protectedSurface: NativeIslandSurfaceClip? = null,
    ) {
        hosts.remove(id)?.let(::removeView)
        val host = NativeIslandHost(context, protectedSurface).apply {
            visibility = View.GONE
            pivotX = 0f
            pivotY = 0f
            clipToOutline = true
            importantForAccessibility =
                if (accessibility == NativeIslandAccessibility.NATIVE) {
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
            addView(
                view,
                LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT,
                ),
            )
        }
        hosts[id] = host
        addView(host, 0, LayoutParams(1, 1))
    }

    fun removeIsland(id: String) {
        hosts.remove(id)?.let { host ->
            cancelDetachedGesture(host)
            removeView(host)
        }
        documentRects.remove(id)
        visibleIds.remove(id)
        interactiveIds = interactiveIds - id
        exclusions = exclusions - id
        cutouts = cutouts - id
        componentScrollPaths = componentScrollPaths - id
        componentPlanes = componentPlanes - id
        componentCoordinateSpaces = componentCoordinateSpaces - id
        order = order.filterNot { it == id }
    }

    fun removeAllIslands() {
        restoreContainerBackground()
        hosts.values.toList().forEach { host ->
            cancelDetachedGesture(host)
            removeView(host)
        }
        hosts.clear()
        documentRects.clear()
        visibleIds.clear()
        interactiveIds = emptySet()
        exclusions = emptyMap()
        cutouts = emptyMap()
        componentScrollPaths = emptyMap()
        componentPlanes = emptyMap()
        componentCoordinateSpaces = emptyMap()
        innerScrollState.clear()
        rootScrollRouter.clear()
        bridgeDocumentOffsetY = null
        order = emptyList()
        // A new producer restarts its counters and may use a different format,
        // so a retained watermark would refuse every capture of the next session.
        acceptedLayoutSeq = -1L
        generationAware = null
        // A reset can remove every host mid-stream. cancelDetachedGesture() turns
        // the native owner into an orphaned route that must keep consuming until
        // UP/CANCEL; dispose() clears the latch explicitly when no next page exists.
    }

    /** The installed layout generation, or -1 when the producer sends none. */
    val installedLayoutSeq: Long
        get() = acceptedLayoutSeq

    /**
     * Whether this capture is newer than the installed scene. The controller
     * asks before it mutates any lifecycle state, because a stale capture must
     * not destroy islands the installed scene still shows.
     */
    fun acceptsLayout(layoutSeq: Long): Boolean =
        matchesSessionFormat(layoutSeq >= 0L) && (layoutSeq < 0L || layoutSeq > acceptedLayoutSeq)

    private fun matchesSessionFormat(versioned: Boolean): Boolean {
        if (generationAware == null) generationAware = versioned
        return generationAware == versioned
    }

    /**
     * Applies a layout capture. `layoutSeq < 0` means the producer does not send
     * generations, in which case every capture is accepted as before.
     */
    fun applyLedger(
        components: List<IslandComponent>,
        order: List<String>,
        exclusions: Map<String, List<NIRegion>>,
        cutouts: Map<String, List<NIRegion>>,
        scrollContainers: List<NIScrollContainer>,
        documentRange: Float = 0f,
        layoutSeq: Long = -1L,
        offsetSeq: Long = -1L,
        canvasColor: Int? = null,
    ) {
        if (!acceptsLayout(layoutSeq)) return
        if (canvasColor == null) restoreContainerBackground() else setBackgroundColor(canvasColor)
        if (layoutSeq >= 0L) acceptedLayoutSeq = layoutSeq
        this.order = order
        this.exclusions = exclusions
        this.cutouts = cutouts
        componentScrollPaths =
            components.associate { component ->
                component.id to component.scrollPath
            }
        componentPlanes = components.associate { component -> component.id to component.plane }
        componentCoordinateSpaces =
            components.associate { component -> component.id to component.coordinateSpace }
        innerScrollState.replaceTopology(scrollContainers, offsetSeq)
        if (scrollContainers.isEmpty()) bridgeDocumentOffsetY = null
        rootScrollRouter.replaceTopology(
            scrollContainers,
            (webView?.scrollY ?: 0) / cssScale(),
            documentRange,
        )
        interactiveIds = components
            .filter { it.active && it.interactive && it.rect != null }
            .mapTo(HashSet()) { it.id }

        val liveIds = components.mapTo(HashSet()) { it.id }
        for ((id, host) in hosts) {
            if (id !in liveIds) {
                host.visibility = View.GONE
                host.alpha = 1f
                host.setCutouts(emptyList())
                host.setScrollports(emptyList())
                documentRects.remove(id)
            }
        }

        for (component in components) {
            val host = hosts[component.id] ?: continue
            val rect = component.rect
            if (!component.active || rect == null || rect.width < 1f || rect.height < 1f) {
                host.visibility = View.GONE
                host.alpha = 1f
                host.setCutouts(emptyList())
                host.setScrollports(emptyList())
                documentRects.remove(component.id)
                continue
            }
            documentRects[component.id] = rect
            host.visibility = View.VISIBLE
            host.alpha = 1f
            val layoutParams = host.layoutParams as LayoutParams
            val width = (rect.width * density).roundToInt()
            val height = (rect.height * density).roundToInt()
            if (layoutParams.width != width || layoutParams.height != height) {
                layoutParams.width = width
                layoutParams.height = height
                host.layoutParams = layoutParams
            }
            val radius = NIContainerGeometry.clampedCornerRadius(rect) * density
            host.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            host.invalidateOutline()
        }
        applyOrder()
        webView?.let { repositionAll(it.scrollX, it.scrollY) }
    }

    /**
     * Applies a browser offset capture. A sample captured against a generation
     * other than the installed one is not applied: a surviving container id can
     * mean a different ancestor path or coordinate mapping in the installed
     * scene. Which direction it misses by matters, so the two are reported
     * apart. A capture from a later generation is held by the caller, because
     * scrolling may have already stopped and no replacement will arrive.
     */
    fun applyScrollOffsets(
        sequence: Long,
        offsets: List<NIScrollOffset>,
        settled: Boolean,
        layoutSeq: Long = -1L,
        documentOffsetY: Float? = null,
    ): NIScrollOffsetResult {
        if (!matchesSessionFormat(layoutSeq >= 0L)) {
            return NIScrollOffsetResult.Invalid(
                "scroll offsets must use the same generation format as the installed layout",
            )
        }
        // A versioned sample before any versioned layout is also a future
        // sample: the container exists from startup and after reset, so the
        // topology it would apply against has not arrived yet.
        if (layoutSeq >= 0L && layoutSeq != acceptedLayoutSeq) {
            return if (layoutSeq > acceptedLayoutSeq) {
                NIScrollOffsetResult.Future
            } else {
                NIScrollOffsetResult.Stale
            }
        }
        val result = innerScrollState.apply(sequence, offsets, settled)
        if (result === NIScrollOffsetResult.Applied) {
            if (documentOffsetY != null) bridgeDocumentOffsetY = documentOffsetY
            webView?.let { repositionAll(it.scrollX, it.scrollY) }
        }
        return result
    }

    fun setCompositingActive(active: Boolean) {
        val view = webView ?: return
        if (active) {
            view.setBackgroundColor(Color.TRANSPARENT)
        } else {
            view.background =
                originalWebViewBackground
                    ?.constantState
                    ?.newDrawable(resources)
                    ?.mutate()
        }
    }

    private fun restoreContainerBackground() {
        background = originalContainerBackground?.constantState?.newDrawable(resources)?.mutate()
    }

    private fun applyOrder() {
        val planes = partitionPlaneOrder(order, componentPlanes)
        for (id in planes.underlays) {
            val host = hosts[id] ?: continue
            bringChildToFront(host)
        }
        webView?.let(::bringChildToFront)
        for (id in planes.overlays) {
            val host = hosts[id] ?: continue
            bringChildToFront(host)
        }
    }

    private fun repositionAll(scrollX: Int, scrollY: Int) {
        lastScrollX = scrollX
        lastScrollY = scrollY
        val scale = cssScale()
        rootScrollRouter.advance(scrollY / scale)
        val zoom = scale / density
        for ((id, host) in hosts) {
            if (host.visibility != View.VISIBLE) continue
            val rect = documentRects[id] ?: continue
            val scrollPath = componentScrollPaths[id].orEmpty()
            val coordinateSpace =
                componentCoordinateSpaces[id] ?: NICoordinateSpace.DOCUMENT
            host.scaleX = zoom
            host.scaleY = zoom
            val screenRect =
                screenRect(
                    rect,
                    scrollPath,
                    coordinateSpace,
                    scale,
                    scrollX,
                )
            host.translationX = Math.round(screenRect.left).toFloat()
            host.translationY = Math.round(screenRect.top).toFloat()
            host.setCutouts(
                cutouts[id].orEmpty().map { region ->
                    projectRegion(region, scale, scrollX).asCutout(screenRect, zoom)
                },
            )
            host.setScrollports(
                NIVisualCutoutGeometry.localize(
                    screenRect,
                    scrollportRects(scrollPath, scale, scrollX),
                    zoom,
                ),
            )
            host.setProtectedClip(
                NIVisualCutoutGeometry.localizeOne(
                    screenRect,
                    NIViewRect(0f, 0f, width.toFloat(), height.toFloat()),
                    zoom,
                ),
            )
        }
        notifyVisibility()
    }

    @Suppress("DEPRECATION")
    private fun currentWebScale(view: WebView): Float =
        view.scale.takeIf { it.isFinite() && it > 0f } ?: 1f

    private fun cssScale(): Float =
        NIContainerGeometry.cssScale(
            density,
            initialWebScale,
            webView?.let(::currentWebScale) ?: lastWebScale,
        )

    private fun projectRegion(
        region: NIRegion,
        scale: Float = cssScale(),
        rootScrollX: Int = webView?.scrollX ?: 0,
    ): NIProjectedRegion =
        NIRegionProjection.project(
            region,
            innerScrollState.scrollports(region.scrollPath).map { scrollportRect(it, scale, rootScrollX) },
        ) { rect, path, space -> screenRect(rect, path, space, scale, rootScrollX) }

    private fun scrollportRect(
        container: NIScrollContainer,
        scale: Float = cssScale(),
        scrollX: Int = webView?.scrollX ?: 0,
    ): NIViewRect = NIContainerGeometry.scrollportRect(container, scale, scrollX.toFloat(), documentY(scale))

    /** An island's own clip chain, projected outermost first. */
    private fun scrollportRects(
        scrollPath: List<String>,
        scale: Float,
        scrollX: Int,
    ): List<NIViewRect> = innerScrollState.scrollports(scrollPath).map { scrollportRect(it, scale, scrollX) }

    /** Bridge offsets are CSS pixels; WebView scroll offsets are device pixels. */
    private fun documentY(scale: Float): Float =
        if (bridgeDocumentOffsetY != null) {
            bridgeDocumentOffsetY!! * scale
        } else if (rootScrollRouter.hasRoutedOwners()) {
            rootScrollRouter.pageOffset() * scale
        } else {
            (webView?.scrollY ?: 0).toFloat()
        }

    private fun screenRect(
        rect: IslandRect,
        scrollPath: List<String>,
        coordinateSpace: NICoordinateSpace,
        scale: Float = cssScale(),
        rootScrollX: Int = webView?.scrollX ?: 0,
    ): NIViewRect {
        val routed = rootScrollRouter.contains(scrollPath)
        val effectiveRect = innerScrollState.translate(
            rect,
            scrollPath.filterNot(rootScrollRouter::isOwner),
        ).let { translated ->
            if (routed) {
                rootScrollRouter.translate(translated, scrollPath)
            } else {
                translated
            }
        }
        return NIContainerGeometry.screenRect(
            effectiveRect,
            scale,
            if (coordinateSpace == NICoordinateSpace.DOCUMENT) rootScrollX.toFloat() else 0f,
            if (coordinateSpace == NICoordinateSpace.DOCUMENT) documentY(scale) else 0f,
        )
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> NIGestureRouteState.Action.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> NIGestureRouteState.Action.POINTER_DOWN
            MotionEvent.ACTION_POINTER_UP -> NIGestureRouteState.Action.POINTER_UP
            MotionEvent.ACTION_UP -> NIGestureRouteState.Action.UP
            MotionEvent.ACTION_CANCEL -> NIGestureRouteState.Action.CANCEL
            else -> NIGestureRouteState.Action.MOVE
        }
        var downTarget: View? = null
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val island = pickTarget(event.x, event.y).island?.takeIf(hosts::containsKey)
            downTarget = island?.let(hosts::get) ?: webView
            islandGesture?.down?.recycle()
            islandGesture = island?.let {
                val (scrollsX, scrollsY) = scrollAxes(it)
                IslandGesture(MotionEvent.obtain(event), scrollsX, scrollsY)
            }
        }
        val route = gestureRoute.route(action, downTarget)
        val target = route.target
        if (target == null) return if (route.consume) true else super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && handOffToWeb(target, event)) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN && target === webView) selectRootOwner(event, target as WebView)
        forward(target, event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            lastRoutedEvent?.recycle()
            lastRoutedEvent = null
            islandGesture?.down?.recycle()
            islandGesture = null
        }
        return true
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept) islandGesture?.claimed = true
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    /**
     * Moves a drag that began on an island to the WebView, as a ScrollView takes
     * a drag from its child. The WebView receives the original DOWN, then this move.
     */
    private fun handOffToWeb(target: View, event: MotionEvent): Boolean {
        val gesture = islandGesture ?: return false
        val web = webView ?: return false
        if (gesture.claimed || event.pointerCount != 1) return false
        val dx = event.x - gesture.down.x
        val dy = event.y - gesture.down.y
        if (!NITouchHandoff.shouldHandOff(dx, dy, touchSlop, gesture.scrollsX, gesture.scrollsY)) return false
        gestureRoute.handOff(web)
        sendCancel(target)
        islandGesture = null
        selectRootOwner(gesture.down, web)
        forward(web, gesture.down)
        gesture.down.recycle()
        forward(web, event)
        return true
    }

    private fun scrollAxes(island: String): Pair<Boolean, Boolean> {
        val containers = innerScrollState.scrollports(componentScrollPaths[island].orEmpty())
        val inDocument = componentCoordinateSpaces[island] != NICoordinateSpace.VIEWPORT
        val documentScrolls =
            inDocument && webView?.let { it.canScrollVertically(1) || it.canScrollVertically(-1) } == true
        return containers.any { it.contentWidth - it.rect.width > 0.5f } to
            (documentScrolls || containers.any { it.contentHeight - it.rect.height > 0.5f })
    }

    private fun selectRootOwner(event: MotionEvent, web: WebView) {
        val scale = cssScale()
        rootScrollRouter.select(
            rootScrollRouter.ownerAt(event.x / scale, event.y / scale),
            web.scrollY / scale,
        )
    }

    private fun forward(target: View, event: MotionEvent) {
        val copy = MotionEvent.obtain(event)
        copy.offsetLocation(-target.x, -target.y)
        val scaleX = target.scaleX.takeIf { it.isFinite() && it > 0f } ?: 1f
        val scaleY = target.scaleY.takeIf { it.isFinite() && it > 0f } ?: 1f
        if (scaleX != 1f || scaleY != 1f) {
            copy.transform(Matrix().apply { setScale(1f / scaleX, 1f / scaleY) })
        }
        lastRoutedEvent?.recycle()
        lastRoutedEvent = MotionEvent.obtain(copy)
        target.dispatchTouchEvent(copy)
        copy.recycle()
    }

    private fun sendCancel(target: View) {
        val previous = lastRoutedEvent ?: return
        val cancel = MotionEvent.obtain(previous)
        cancel.action = MotionEvent.ACTION_CANCEL
        target.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun cancelDetachedGesture(target: View) {
        if (!gestureRoute.detach(target)) return
        sendCancel(target)
        lastRoutedEvent?.recycle()
        lastRoutedEvent = null
    }

    private fun pickTarget(x: Float, y: Float): NIHitDecision {
        if (systemGestureInsets.contains(x, y, width.toFloat(), height.toFloat())) {
            return NIHitDecision("web", reason = "system_gesture_edge")
        }
        val candidates = ArrayList<NIHitCandidate>()
        for (id in order.asReversed()) {
            val host = hosts[id] ?: continue
            val rect = documentRects[id] ?: continue
            val scrollPath = componentScrollPaths[id].orEmpty()
            val coordinateSpace =
                componentCoordinateSpaces[id] ?: NICoordinateSpace.DOCUMENT
            val scrollports = innerScrollState.scrollports(scrollPath)
            if (
                host.visibility != View.VISIBLE ||
                host.alpha == 0f ||
                !screenRect(rect, scrollPath, coordinateSpace).contains(x, y) ||
                scrollports.any { !scrollportRect(it).contains(x, y) }
            ) {
                continue
            }
            // A region scrolled out of its own scroller covers nothing, so it
            // must not steal the tap. The island's own scrollports are already
            // applied above; this is the same rule for the region.
            val excluded =
                exclusions[id]?.any { region -> projectRegion(region).covers(x, y) } ?: false
            candidates.add(
                NIHitCandidate(
                    id = id,
                    interactive = id in interactiveIds,
                    excluded = excluded,
                ),
            )
            break
        }
        return NIHitRouting.decide(candidates)
    }

    private fun notifyVisibility() {
        val margin = height * 0.5f
        for ((id, host) in hosts) {
            val rect = documentRects[id]
            val scrollPath = componentScrollPaths[id].orEmpty()
            val coordinateSpace =
                componentCoordinateSpaces[id] ?: NICoordinateSpace.DOCUMENT
            val islandScreenRect =
                rect?.let { screenRect(it, scrollPath, coordinateSpace) }
            var visibleScreenRect = islandScreenRect
            for (scrollport in innerScrollState.scrollports(scrollPath)) {
                visibleScreenRect =
                    visibleScreenRect?.let { NIContainerGeometry.intersection(it, scrollportRect(scrollport)) }
            }
            val visible =
                host.visibility == View.VISIBLE &&
                    visibleScreenRect != null &&
                    visibleScreenRect.right > -margin &&
                    visibleScreenRect.left < width + margin &&
                    visibleScreenRect.bottom > -margin &&
                    visibleScreenRect.top < height + margin
            if (visible != (id in visibleIds)) {
                if (visible) visibleIds.add(id) else visibleIds.remove(id)
                onIslandVisibility?.invoke(id, visible)
            }
        }
    }

}
