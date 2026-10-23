package io.ionic.libs.ionnativeislandslib

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.MotionEvent
import android.os.Build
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
    val cornerRadii: NICornerRadii,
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
    val opacity: Float = 1f,
    val motionPath: List<String> = emptyList(),
)

private const val UNDERLAY_BLEED_PX = 2
private const val MAX_TOUCH_PRE_SCROLL_MS = 35L
private const val TOUCH_PRE_SCROLL_LEAD = 1.15f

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
    val sticky: NISticky? = null,
    val motionPath: List<String> = emptyList(),
    val color: NIColor? = null,
    val alphaStops: List<Pair<Float, Double>>? = null,
)

internal data class NITint(
    val region: NIVisualCutout,
    val color: Int,
    val alphaStops: List<Pair<Float, Double>>? = null,
)

internal data class NIColor(val red: Int, val green: Int, val blue: Int, val alpha: Double) {
    fun argb(opacity: Double): Int =
        Color.argb((alpha * opacity * 255).roundToInt().coerceIn(0, 255), red, green, blue)
}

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
    val cornerRadii: NICornerRadii,
    val clips: List<NIVisualCutout> = emptyList(),
) {
    fun containsBox(width: Float, height: Float): Boolean {
        if (left > 0f || top > 0f || right < width || bottom < height) return false
        val r = cornerRadii
        return (r.topLeft <= 0f || left + r.topLeft <= 0f || top + r.topLeft <= 0f) &&
            (r.topRight <= 0f || right - r.topRight >= width || top + r.topRight <= 0f) &&
            (r.bottomRight <= 0f || right - r.bottomRight >= width || bottom - r.bottomRight >= height) &&
            (r.bottomLeft <= 0f || left + r.bottomLeft <= 0f || bottom - r.bottomLeft >= height)
    }
}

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
                cornerRadii = NIContainerGeometry.fittedRadii(cutout) * density,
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
            cornerRadii = cutout.cornerRadii * (1f / zoom),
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
        if (!viewport.cornerRadii.isSquare) return null
        var visible = intersect(NIViewRect(0f, 0f, width.toFloat(), height.toFloat()), viewport)
            ?: return NIViewRect(0f, 0f, 0f, 0f)
        for (clip in scrollports) {
            if (!clip.cornerRadii.isSquare) return null
            visible = intersect(visible, clip) ?: return NIViewRect(0f, 0f, 0f, 0f)
        }
        for (cutout in cutouts) {
            var covered: NIViewRect? = NIViewRect(cutout.left, cutout.top, cutout.right, cutout.bottom)
            for (clip in cutout.clips) covered = covered?.let { intersect(it, clip) }
            val region = covered ?: continue
            val overlap = intersect(visible, NIVisualCutout(region.left, region.top, region.right, region.bottom, NICornerRadii.SQUARE)) ?: continue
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

private class NativeIslandHost(context: Context, protectedSurface: NativeIslandSurfaceClip?) : FrameLayout(context) {
    var protectedSurface = protectedSurface
        set(value) {
            field = value
            value?.setVisibleRect(Rect())
            viewport?.let(::setProtectedClip)
        }
    private var cutouts: List<NIVisualCutout> = emptyList()
    private var tints: List<NITint> = emptyList()
    private var tintShaders: List<Shader?> = emptyList()
    private val tintPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
    private val tintPath = Path()
    private var scrollports: List<NIVisualCutout> = emptyList()
    private var givenScrollports: List<NIVisualCutout> = emptyList()
    private var viewport: NIVisualCutout? = null
    private var shape: NICornerRadii? = null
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

    fun setTints(value: List<NITint>) {
        if (tints == value) return
        tints = value
        tintShaders = value.map { tint ->
            tint.alphaStops?.let { stops ->
                LinearGradient(
                    0f, tint.region.top, 0f, tint.region.bottom,
                    stops.map { (_, alpha) ->
                        (tint.color and 0x00ffffff) or ((Color.alpha(tint.color) * alpha).roundToInt() shl 24)
                    }.toIntArray(),
                    stops.map { it.first }.toFloatArray(),
                    Shader.TileMode.CLAMP,
                )
            }
        }
        invalidate()
    }

    fun setShape(value: NICornerRadii?) {
        if (shape == value) return
        shape = value
        clipDirty = true
        invalidate()
    }

    fun setScrollports(value: List<NIVisualCutout>) {
        givenScrollports = value
        val clipping = value.filterNot { it.containsBox(width.toFloat(), height.toFloat()) }
        if (scrollports == clipping) return
        scrollports = clipping
        clipDirty = true
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        setScrollports(givenScrollports)
        clipDirty = true
        viewport?.let(::setProtectedClip)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (cutouts.isEmpty() && scrollports.isEmpty() && shape == null) {
            drawTinted(canvas)
            return
        }
        rebuildClip()
        canvas.withClip(visiblePath) {
            drawTinted(this)
        }
    }

    private fun drawTinted(canvas: Canvas) {
        if (tints.isEmpty()) {
            super.dispatchDraw(canvas)
            return
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.dispatchDraw(canvas)
        for ((index, tint) in tints.withIndex()) {
            regionPath(tint.region, tintPath)
            tintPaint.shader = tintShaders[index]
            tintPaint.color = if (tintShaders[index] == null) tint.color else Color.WHITE
            canvas.drawPath(tintPath, tintPaint)
        }
        canvas.restoreToCount(layer)
    }

    private fun regionPath(region: NIVisualCutout, path: Path) {
        path.reset()
        path.addRoundRect(
            RectF(region.left, region.top, region.right, region.bottom),
            region.cornerRadii.pathRadii(),
            Path.Direction.CW,
        )
        for (clip in region.clips) {
            clipPath.reset()
            clipPath.addRoundRect(
                RectF(clip.left, clip.top, clip.right, clip.bottom),
                clip.cornerRadii.pathRadii(),
                Path.Direction.CW,
            )
            path.op(clipPath, Path.Op.INTERSECT)
        }
    }

    private fun rebuildClip() {
        if (!clipDirty) return
        visiblePath.reset()
        val bounds = RectF(0f, 0f, width.toFloat(), height.toFloat())
        shape?.let { visiblePath.addRoundRect(bounds, it.fitted(bounds.width(), bounds.height()).pathRadii(), Path.Direction.CW) }
            ?: visiblePath.addRect(bounds, Path.Direction.CW)
        for (clip in scrollports) {
            cutoutPath.reset()
            cutoutPath.addRoundRect(
                RectF(clip.left, clip.top, clip.right, clip.bottom),
                clip.cornerRadii.pathRadii(),
                Path.Direction.CW,
            )
            visiblePath.op(cutoutPath, Path.Op.INTERSECT)
        }
        for (cutout in cutouts) {
            regionPath(cutout, cutoutPath)
            visiblePath.op(cutoutPath, Path.Op.DIFFERENCE)
        }
        clipDirty = false
    }
}

internal fun islandsAffectedByScrollOffsets(
    changedScrollIds: Set<String>,
    componentScrollPaths: Map<String, List<String>>,
    cutouts: Map<String, List<NIRegion>>,
    tints: Map<String, List<NIRegion>>,
    parentScrollPath: (String) -> List<String>?,
): Set<String> {
    if (changedScrollIds.isEmpty()) return emptySet()
    val pathDependencies = HashMap<List<String>, Boolean>()
    fun pathDependsOnChangedScroll(path: List<String>): Boolean =
        pathDependencies.getOrPut(path) {
            path.any { id ->
                id in changedScrollIds || parentScrollPath(id).orEmpty().any(changedScrollIds::contains)
            }
        }
    fun regionDependsOnChangedScroll(region: NIRegion): Boolean =
        pathDependsOnChangedScroll(region.scrollPath) ||
            region.sticky?.scroller?.let { id ->
                id in changedScrollIds || pathDependsOnChangedScroll(parentScrollPath(id).orEmpty())
            } == true

    return (componentScrollPaths.keys + cutouts.keys + tints.keys).filterTo(HashSet()) { id ->
        pathDependsOnChangedScroll(componentScrollPaths[id].orEmpty()) ||
            cutouts[id].orEmpty().any(::regionDependsOnChangedScroll) ||
            tints[id].orEmpty().any(::regionDependsOnChangedScroll)
    }
}

internal class NativeIslandsContainer(context: Context) : FrameLayout(context) {
    private var webView: WebView? = null
    private var originalWebViewBackground: Drawable? = null
    private var originalContainerBackground: Drawable? = null
    private val hosts = LinkedHashMap<String, NativeIslandHost>()
    private val outlineShapes = HashMap<String, NIOutlineShape?>()
    private val documentRects = HashMap<String, IslandRect>()
    private var order: List<String> = emptyList()
    private var interactiveIds: Set<String> = emptySet()
    private var exclusions: Map<String, List<NIRegion>> = emptyMap()
    private var cutouts: Map<String, List<NIRegion>> = emptyMap()
    private var tints: Map<String, List<NIRegion>> = emptyMap()
    private var componentScrollPaths: Map<String, List<String>> = emptyMap()
    private var componentPlanes: Map<String, NIHostPlane> = emptyMap()
    private var componentCoordinateSpaces: Map<String, NICoordinateSpace> = emptyMap()
    private var componentMotionPaths: Map<String, List<String>> = emptyMap()
    private var componentOpacities: Map<String, Float> = emptyMap()
    private var motions: Map<String, NIMotion> = emptyMap()

    var pageClock: NIPageClock? = null

    private var motionFrameNanos: Long? = null
    private var motionFramePosted = false
    private val motionFrame = Choreographer.FrameCallback { frameTimeNanos ->
        motionFramePosted = false
        val view = webView ?: return@FrameCallback
        motionFrameNanos = frameTimeNanos
        try {
            repositionAll(view.scrollX, view.scrollY)
        } finally {
            motionFrameNanos = null
        }
        scheduleMotionFrame(frameTimeNanos)
    }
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
    private var acceptedLayoutSeq = -1L

    private var generationAware: Boolean? = null

    private var lastRoutedEvent: MotionEvent? = null
    private class IslandGesture(val down: MotionEvent, val scrollsX: Boolean, val scrollsY: Boolean) {
        var claimed = false
    }

    private data class WebScrollTouch(
        val scrollerId: String,
        val downX: Float,
        val downY: Float,
        val startOffsetX: Float,
        val startOffsetY: Float,
        val scrollsX: Boolean,
        val scrollsY: Boolean,
        val startSequence: Long,
        var slopTimeMs: Long = 0L,
    )

    private var islandGesture: IslandGesture? = null
    private var webScrollTouch: WebScrollTouch? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    var onIslandVisibility: ((String, Boolean) -> Unit)? = null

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
        pageClock = null
        gestureRoute.clear()
        lastRoutedEvent?.recycle()
        lastRoutedEvent = null
        islandGesture?.down?.recycle()
        islandGesture = null
        webScrollTouch = null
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
        outlineShapes.remove(id)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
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

    fun replaceIslandView(
        id: String,
        view: View,
        protectedSurface: NativeIslandSurfaceClip?,
    ) {
        val host = hosts[id] ?: return
        cancelDetachedGesture(host)
        host.removeAllViews()
        host.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        host.protectedSurface = protectedSurface
    }

    fun removeIsland(id: String) {
        outlineShapes.remove(id)
        hosts.remove(id)?.let { host ->
            cancelDetachedGesture(host)
            removeView(host)
        }
        documentRects.remove(id)
        visibleIds.remove(id)
        interactiveIds = interactiveIds - id
        exclusions = exclusions - id
        cutouts = cutouts - id
        tints = tints - id
        componentScrollPaths = componentScrollPaths - id
        componentPlanes = componentPlanes - id
        componentCoordinateSpaces = componentCoordinateSpaces - id
        componentMotionPaths = componentMotionPaths - id
        componentOpacities = componentOpacities - id
        order = order.filterNot { it == id }
    }

    fun removeAllIslands() {
        restoreContainerBackground()
        hosts.values.toList().forEach { host ->
            cancelDetachedGesture(host)
            removeView(host)
        }
        hosts.clear()
        outlineShapes.clear()
        documentRects.clear()
        visibleIds.clear()
        interactiveIds = emptySet()
        exclusions = emptyMap()
        cutouts = emptyMap()
        tints = emptyMap()
        componentScrollPaths = emptyMap()
        componentPlanes = emptyMap()
        componentCoordinateSpaces = emptyMap()
        componentMotionPaths = emptyMap()
        componentOpacities = emptyMap()
        motions = emptyMap()
        if (motionFramePosted) Choreographer.getInstance().removeFrameCallback(motionFrame)
        motionFramePosted = false
        innerScrollState.clear()
        rootScrollRouter.clear()
        webScrollTouch = null
        bridgeDocumentOffsetY = null
        order = emptyList()
        acceptedLayoutSeq = -1L
        generationAware = null
        // A reset can remove every host mid-stream. cancelDetachedGesture() turns
        // the native owner into an orphaned route that must keep consuming until
        // UP/CANCEL; dispose() clears the latch explicitly when no next page exists.
    }

    val installedLayoutSeq: Long
        get() = acceptedLayoutSeq

    fun acceptsLayout(layoutSeq: Long): Boolean =
        matchesSessionFormat(layoutSeq >= 0L) && (layoutSeq < 0L || layoutSeq > acceptedLayoutSeq)

    private fun matchesSessionFormat(versioned: Boolean): Boolean {
        if (generationAware == null) generationAware = versioned
        return generationAware == versioned
    }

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
        motions: Map<String, NIMotion> = emptyMap(),
        tints: Map<String, List<NIRegion>> = emptyMap(),
    ) {
        if (!acceptsLayout(layoutSeq)) return
        this.tints = tints
        this.motions = motions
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
        componentMotionPaths = components.associate { component -> component.id to component.motionPath }
        componentOpacities = components.associate { component -> component.id to component.opacity }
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
            val layoutParams = host.layoutParams as LayoutParams
            val bleed = if (component.plane == NIHostPlane.UNDERLAY) UNDERLAY_BLEED_PX else 0
            val width = (rect.width * density).roundToInt() + bleed
            val height = (rect.height * density).roundToInt() + bleed
            if (layoutParams.width != width || layoutParams.height != height) {
                layoutParams.width = width
                layoutParams.height = height
                host.layoutParams = layoutParams
            }
            val radii = NIContainerGeometry.fittedRadii(rect) * density
            val outline = NIOutlineShape.of(radii)
            host.setShape(if (outline == null) radii else null)
            if (outlineShapes[component.id] == outline && component.id in outlineShapes) continue
            outlineShapes[component.id] = outline
            host.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, target: Outline) {
                    val shape = outline ?: NIOutlineShape.SQUARE
                    target.setRoundRect(
                        -shape.left,
                        -shape.top,
                        view.width + shape.right,
                        view.height + shape.bottom,
                        shape.radius,
                    )
                }
            }
            host.invalidateOutline()
        }
        applyOrder()
        webView?.let { repositionAll(it.scrollX, it.scrollY) }
        scheduleMotionFrame()
    }

    private fun scheduleMotionFrame(frameTimeNanos: Long = System.nanoTime()) {
        if (motionFramePosted || motions.isEmpty()) return
        val now = pageClock?.pageTime(frameTimeNanos) ?: return
        if (motions.values.none { it.runsAfter(now) }) return
        motionFramePosted = true
        Choreographer.getInstance().postFrameCallback(motionFrame)
    }

    private fun motionTime(): Double? = pageClock?.pageTime(motionFrameNanos ?: System.nanoTime())

    private fun moved(rect: IslandRect, path: List<String>, time: Double? = motionTime()): IslandRect {
        if (path.isEmpty() || time == null) return rect
        var dx = 0.0
        var dy = 0.0
        for (id in path) {
            val (x, y) = motions[id]?.offset(time) ?: continue
            dx += x
            dy += y
        }
        return if (dx == 0.0 && dy == 0.0) rect else rect.copy(x = rect.x + dx.toFloat(), y = rect.y + dy.toFloat())
    }

    private fun fadedOut(path: List<String>, time: Double? = motionTime()): Boolean = motionOpacity(path, time) < 0.5

    private fun motionOpacity(path: List<String>, time: Double?): Double {
        if (time == null) return 1.0
        var opacity = 1.0
        for (id in path) motions[id]?.opacity(time)?.let { opacity *= it }
        return opacity
    }

    private fun alpha(id: String, time: Double?): Float =
        (componentOpacities[id] ?: 1f) * motionOpacity(componentMotionPaths[id].orEmpty(), time).toFloat()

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
        if (layoutSeq >= 0L && layoutSeq != acceptedLayoutSeq) {
            return if (layoutSeq > acceptedLayoutSeq) {
                NIScrollOffsetResult.Future
            } else {
                NIScrollOffsetResult.Stale
            }
        }
        val changedScrollIds = offsets.mapNotNullTo(HashSet()) { offset ->
            innerScrollState.container(offset.id)
                ?.takeIf { it.offsetX != offset.x || it.offsetY != offset.y }
                ?.id
        }
        val view = webView
        val globalChange =
            (documentOffsetY != null && bridgeDocumentOffsetY != documentOffsetY) ||
                view?.let {
                    it.scrollX != lastScrollX ||
                        it.scrollY != lastScrollY ||
                        kotlin.math.abs(currentWebScale(it) - lastWebScale) > 0.0001f
                } == true
        val result = innerScrollState.apply(sequence, offsets, settled)
        if (result === NIScrollOffsetResult.Applied) {
            if (documentOffsetY != null) bridgeDocumentOffsetY = documentOffsetY
            view?.let {
                when {
                    globalChange -> repositionAll(it.scrollX, it.scrollY)
                    changedScrollIds.isNotEmpty() -> repositionScrollAffected(changedScrollIds, it.scrollX)
                }
            }
        }
        return result
    }

    internal fun stepScrollOffsets(offsets: List<NIScrollOffset>) {
        val view = webView ?: return
        val changedScrollIds = innerScrollState.step(offsets)
        if (changedScrollIds.isEmpty()) return
        repositionScrollAffected(changedScrollIds, view.scrollX)
    }

    private fun repositionScrollAffected(changedScrollIds: Set<String>, scrollX: Int) {
        repositionHosts(
            islandsAffectedByScrollOffsets(
                changedScrollIds,
                componentScrollPaths,
                cutouts,
                tints,
            ) { id -> innerScrollState.container(id)?.scrollPath },
            scrollX,
        )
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
        val front = planes.underlays.mapNotNull(hosts::get) + listOfNotNull(webView) + planes.overlays.mapNotNull(hosts::get)
        val start = childCount - front.size
        if (start >= 0 && front.indices.all { getChildAt(start + it) === front[it] }) return
        for (child in front) bringChildToFront(child)
    }

    private fun repositionAll(scrollX: Int, scrollY: Int) {
        lastScrollX = scrollX
        lastScrollY = scrollY
        rootScrollRouter.advance(scrollY / cssScale())
        repositionHosts(hosts.keys, scrollX)
    }

    private fun repositionHosts(
        ids: Iterable<String>,
        scrollX: Int,
    ) {
        val scale = cssScale()
        val zoom = scale / density
        val time = motionTime()
        for (id in ids) {
            val host = hosts[id] ?: continue
            if (host.visibility != View.VISIBLE) continue
            val rect = documentRects[id] ?: continue
            val scrollPath = componentScrollPaths[id].orEmpty()
            val coordinateSpace =
                componentCoordinateSpaces[id] ?: NICoordinateSpace.DOCUMENT
            host.scaleX = zoom
            host.scaleY = zoom
            host.alpha = alpha(id, time)
            val screenRect =
                screenRect(
                    rect,
                    scrollPath,
                    coordinateSpace,
                    scale,
                    scrollX,
                    componentMotionPaths[id].orEmpty(),
                )
            val placed = placedRect(screenRect, componentPlanes[id] == NIHostPlane.UNDERLAY)
            host.translationX = placed.left
            host.translationY = placed.top
            host.setCutouts(
                cutouts[id].orEmpty().mapNotNull { region ->
                    if (fadedOut(region.motionPath, time)) null else projectRegion(region, scale, scrollX).asCutout(placed, zoom)
                },
            )
            host.setTints(
                tints[id].orEmpty().mapNotNull { region ->
                    val color = region.color ?: return@mapNotNull null
                    val projected = projectRegion(region, scale, scrollX)
                    if (!NIContainerGeometry.intersects(placed, projected.rect)) return@mapNotNull null
                    NITint(
                        projected.asCutout(placed, zoom),
                        color.argb(motionOpacity(region.motionPath, time)),
                        region.alphaStops,
                    )
                },
            )
            host.setScrollports(
                NIVisualCutoutGeometry.localize(
                    placed,
                    scrollportRects(scrollPath, scale, scrollX),
                    zoom,
                ),
            )
            host.setProtectedClip(
                NIVisualCutoutGeometry.localizeOne(
                    placed,
                    NIViewRect(0f, 0f, width.toFloat(), height.toFloat()),
                    zoom,
                ),
            )
        }
        notifyVisibility(ids)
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
            region.copy(rect = stuckRect(region, scale, rootScrollX)),
            innerScrollState.scrollports(region.scrollPath).map { scrollportRect(it, scale, rootScrollX) },
        ) { rect, path, space -> screenRect(rect, path, space, scale, rootScrollX, region.motionPath) }

    private fun stuckRect(
        region: NIRegion,
        scale: Float,
        rootScrollX: Int,
    ): IslandRect {
        val sticky = region.sticky ?: return region.rect
        val view = innerScrollState.container(sticky.scroller)?.let {
            it.rect.copy(x = it.rect.x + it.offsetX, y = it.rect.y + it.offsetY)
        } ?: IslandRect(
            rootScrollX / scale,
            documentY(scale) / scale,
            width / scale,
            height / scale,
            NICornerRadii.SQUARE,
        )
        val (dx, dy) = sticky.offset(view)
        return region.rect.copy(x = region.rect.x + dx, y = region.rect.y + dy)
    }

    private fun scrollportRect(
        container: NIScrollContainer,
        scale: Float = cssScale(),
        scrollX: Int = webView?.scrollX ?: 0,
    ): NIViewRect =
        NIContainerGeometry.scrollportRect(
            container.copy(rect = moved(container.rect, container.motionPath)),
            scale,
            scrollX.toFloat(),
            documentY(scale),
        )

    private fun scrollportRects(
        scrollPath: List<String>,
        scale: Float,
        scrollX: Int,
    ): List<NIViewRect> = innerScrollState.scrollports(scrollPath).map { scrollportRect(it, scale, scrollX) }

    private fun documentY(scale: Float): Float =
        if (bridgeDocumentOffsetY != null) {
            bridgeDocumentOffsetY!! * scale
        } else if (rootScrollRouter.hasRoutedOwners()) {
            rootScrollRouter.pageOffset() * scale
        } else {
            (webView?.scrollY ?: 0).toFloat()
        }

    private fun placedRect(screenRect: NIViewRect, underlay: Boolean): NIViewRect {
        val left = if (underlay) floor(screenRect.left) else Math.round(screenRect.left).toFloat()
        val top = if (underlay) floor(screenRect.top) else Math.round(screenRect.top).toFloat()
        return screenRect.copy(
            left = left,
            top = top,
            right = left + (screenRect.right - screenRect.left),
            bottom = top + (screenRect.bottom - screenRect.top),
        )
    }

    private fun screenRect(
        rect: IslandRect,
        scrollPath: List<String>,
        coordinateSpace: NICoordinateSpace,
        scale: Float = cssScale(),
        rootScrollX: Int = webView?.scrollX ?: 0,
        motionPath: List<String> = emptyList(),
    ): NIViewRect {
        val routed = rootScrollRouter.contains(scrollPath)
        val effectiveRect = innerScrollState.translate(
            moved(rect, motionPath),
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
            webScrollTouch = null
        } else if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            webScrollTouch = null
        }
        val route = gestureRoute.route(action, downTarget)
        val target = route.target
        if (target == null) return if (route.consume) true else super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && handOffToWeb(target, event)) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN && target === webView) {
            selectRootOwner(event, target)
            startWebScrollTouch(event, target)
        }
        forward(target, event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && target === webView) {
            stepWebScrollTouch(event)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            lastRoutedEvent?.recycle()
            lastRoutedEvent = null
            islandGesture?.down?.recycle()
            islandGesture = null
            webScrollTouch = null
        }
        return true
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept) islandGesture?.claimed = true
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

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
        startWebScrollTouch(gesture.down, web)
        forward(web, gesture.down)
        gesture.down.recycle()
        forward(web, event)
        stepWebScrollTouch(event)
        return true
    }

    private fun startWebScrollTouch(down: MotionEvent, web: WebView) {
        if (down.pointerCount != 1) {
            webScrollTouch = null
            return
        }
        val scale = cssScale()
        val scroller = innerScrollState.scrollableAt { container ->
            screenRect(
                container.rect, container.scrollPath, container.coordinateSpace,
                scale, web.scrollX, container.motionPath,
            ).contains(down.x, down.y)
        }
        webScrollTouch = scroller?.let {
            WebScrollTouch(
                scrollerId = it.id,
                downX = down.x,
                downY = down.y,
                startOffsetX = it.offsetX,
                startOffsetY = it.offsetY,
                scrollsX = it.contentWidth - it.rect.width > 0.5f,
                scrollsY = it.contentHeight - it.rect.height > 0.5f,
                startSequence = innerScrollState.sequence,
            )
        }
    }

    private fun stepWebScrollTouch(event: MotionEvent) {
        val touch = webScrollTouch ?: return
        if (event.pointerCount != 1 || innerScrollState.sequence != touch.startSequence) {
            webScrollTouch = null
            return
        }
        val dx = event.x - touch.downX
        val dy = event.y - touch.downY
        val absDx = kotlin.math.abs(dx)
        val absDy = kotlin.math.abs(dy)
        val slop = touchSlop * 2.0f
        val moveX = touch.scrollsX && absDx > slop && absDx >= absDy
        val moveY = touch.scrollsY && absDy > slop && absDy >= absDx
        if (!moveX && !moveY) return
        if (touch.slopTimeMs == 0L) {
            touch.slopTimeMs = event.eventTime
        } else if (event.eventTime - touch.slopTimeMs > MAX_TOUCH_PRE_SCROLL_MS) {
            webScrollTouch = null
            return
        }
        val scale = cssScale()
        val deltaX = if (moveX) {
            -((dx - kotlin.math.sign(dx) * slop) * TOUCH_PRE_SCROLL_LEAD) / scale
        } else {
            0f
        }
        val deltaY = if (moveY) {
            -((dy - kotlin.math.sign(dy) * slop) * TOUCH_PRE_SCROLL_LEAD) / scale
        } else {
            0f
        }
        stepScrollOffsets(
            listOf(
                NIScrollOffset(
                    id = touch.scrollerId,
                    x = touch.startOffsetX + deltaX,
                    y = touch.startOffsetY + deltaY,
                ),
            ),
        )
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
            rootScrollRouter.ownerAt { container ->
                screenRect(
                    container.rect, container.scrollPath, container.coordinateSpace,
                    scale, web.scrollX, container.motionPath,
                ).contains(event.x, event.y)
            },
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
                !screenRect(rect, scrollPath, coordinateSpace, motionPath = componentMotionPaths[id].orEmpty()).contains(x, y) ||
                scrollports.any { !scrollportRect(it).contains(x, y) }
            ) {
                continue
            }
            val excluded =
                exclusions[id]?.any { region -> !fadedOut(region.motionPath) && projectRegion(region).covers(x, y) } ?: false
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

    private fun notifyVisibility(ids: Iterable<String> = hosts.keys) {
        val margin = height * 0.5f
        for (id in ids) {
            val host = hosts[id] ?: continue
            val rect = documentRects[id]
            val scrollPath = componentScrollPaths[id].orEmpty()
            val coordinateSpace =
                componentCoordinateSpaces[id] ?: NICoordinateSpace.DOCUMENT
            val islandScreenRect =
                rect?.let { screenRect(it, scrollPath, coordinateSpace, motionPath = componentMotionPaths[id].orEmpty()) }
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
