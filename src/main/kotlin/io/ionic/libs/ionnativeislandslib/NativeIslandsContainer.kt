package io.ionic.libs.ionnativeislandslib

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.graphics.withClip
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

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
)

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

    fun localize(
        island: NIViewRect,
        cutouts: List<NIViewRect>,
        zoom: Float,
    ): List<NIVisualCutout> =
        cutouts.map { cutout ->
            NIVisualCutout(
                left = (cutout.left - island.left) / zoom,
                top = (cutout.top - island.top) / zoom,
                right = (cutout.right - island.left) / zoom,
                bottom = (cutout.bottom - island.top) / zoom,
                cornerRadius = cutout.cornerRadius / zoom,
            )
        }
}

private class NativeIslandHost(context: Context) : FrameLayout(context) {
    private var cutouts: List<NIVisualCutout> = emptyList()
    private var scrollports: List<NIVisualCutout> = emptyList()
    private var clipDirty = true
    private val visiblePath = Path()
    private val cutoutPath = Path()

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

    fun setMotionVisible(visible: Boolean) {
        visibility = View.VISIBLE
        alpha = if (visible) 1f else 0f
        if (visible) {
            requestLayout()
            invalidate()
        }
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        clipDirty = true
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
            visiblePath.op(cutoutPath, Path.Op.DIFFERENCE)
        }
        clipDirty = false
    }
}

internal class NativeIslandsContainer(context: Context) : FrameLayout(context) {
    companion object {
        private const val PREFLIGHT_UI_TIMEOUT_MS = 32L
        private val SCROLL_KEY_CODES =
            setOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_PAGE_UP,
                KeyEvent.KEYCODE_PAGE_DOWN,
                KeyEvent.KEYCODE_MOVE_HOME,
                KeyEvent.KEYCODE_MOVE_END,
                KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_TAB,
            )
    }

    private var webView: WebView? = null
    private var originalWebViewBackground: Drawable? = null
    private val hosts = LinkedHashMap<String, NativeIslandHost>()
    private val documentRects = HashMap<String, IslandRect>()
    private var order: List<String> = emptyList()
    private var interactiveIds: Set<String> = emptySet()
    private var exclusions: Map<String, List<NIRegion>> = emptyMap()
    private var cutouts: Map<String, List<NIRegion>> = emptyMap()
    private var componentScrollPaths: Map<String, List<String>> = emptyMap()
    private var componentMotionDependencies: Map<String, Set<String>> = emptyMap()
    private var componentPlanes: Map<String, NIHostPlane> = emptyMap()
    private var componentCoordinateSpaces: Map<String, NICoordinateSpace> = emptyMap()
    private var motionPresentationEnabled = false
    private val innerScrollState = NIInnerScrollState()
    private val motionPresentation = NIMotionPresentationState()
    private val gestureRoute = NIGestureRouteState<View>()
    private val visibleIds = HashSet<String>()
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val mainHandler = Handler(Looper.getMainLooper())
    private val motionPreflightToken =
        ByteArray(16)
            .also { SecureRandom().nextBytes(it) }
            .let { Base64.encodeToString(it, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE) }
    private val motionPreflightBridge = MotionPreflightBridge()
    private var initialWebScale = 1f
    private var lastWebScale = 1f
    private var lastScrollX = Int.MIN_VALUE
    private var lastScrollY = Int.MIN_VALUE
    private var scaleObserver: ViewTreeObserver.OnPreDrawListener? = null
    private var systemGestureInsets = NISystemGestureInsets()
    private var lastRoutedEvent: MotionEvent? = null
    private var webGestureDownX = 0f
    private var webGestureDownY = 0f
    private var webGestureScrollContainers: Set<String> = emptySet()
    var onIslandVisibility: ((String, Boolean) -> Unit)? = null

    fun attach(webView: WebView) {
        this.webView = webView
        webView.addJavascriptInterface(
            motionPreflightBridge,
            NIMotionPreflightScript.INTERFACE_NAME,
        )
        originalWebViewBackground = webView.background
        background = originalWebViewBackground?.constantState?.newDrawable(resources)?.mutate()
        initialWebScale = currentWebScale(webView)
        lastWebScale = initialWebScale
        scaleObserver = ViewTreeObserver.OnPreDrawListener {
            val scale = currentWebScale(webView)
            if (
                kotlin.math.abs(scale - lastWebScale) > 0.0001f ||
                webView.scrollX != lastScrollX ||
                webView.scrollY != lastScrollY
            ) {
                lastWebScale = scale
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
        view?.evaluateJavascript(
            "delete window[\"${NIMotionPreflightScript.HELPER_NAME}\"];",
            null,
        )
        view?.removeJavascriptInterface(NIMotionPreflightScript.INTERFACE_NAME)
        view?.background = originalWebViewBackground
        originalWebViewBackground = null
        scaleObserver = null
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        onIslandVisibility = null
        clearMotionPresentation()
        removeAllIslands()
        gestureRoute.clear()
        lastRoutedEvent?.recycle()
        lastRoutedEvent = null
        webView = null
        background = null
    }

    fun registerIsland(
        id: String,
        view: View,
        accessibility: NativeIslandAccessibility,
    ) {
        hosts.remove(id)?.let(::removeView)
        val host = NativeIslandHost(context).apply {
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
        componentMotionDependencies = componentMotionDependencies - id
        componentPlanes = componentPlanes - id
        componentCoordinateSpaces = componentCoordinateSpaces - id
        order = order.filterNot { it == id }
    }

    fun removeAllIslands() {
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
        componentMotionDependencies = emptyMap()
        componentPlanes = emptyMap()
        componentCoordinateSpaces = emptyMap()
        innerScrollState.clear()
        clearMotionPresentation()
        order = emptyList()
        // A reset can remove every host mid-stream. cancelDetachedGesture() turns
        // the native owner into an orphaned route that must keep consuming until
        // UP/CANCEL; dispose() clears the latch explicitly when no next page exists.
    }

    fun applyLedger(
        components: List<IslandComponent>,
        order: List<String>,
        exclusions: Map<String, List<NIRegion>>,
        cutouts: Map<String, List<NIRegion>>,
        scrollContainers: List<NIScrollContainer>,
        motionPresentationEnabled: Boolean,
    ) {
        this.order = order
        this.exclusions = exclusions
        this.cutouts = cutouts
        componentScrollPaths =
            components.associate { component ->
                component.id to component.scrollPath
            }
        componentMotionDependencies =
            components.associate { component ->
                component.id to (component.motionDependencies + component.scrollPath)
            }
        componentPlanes = components.associate { component -> component.id to component.plane }
        componentCoordinateSpaces =
            components.associate { component -> component.id to component.coordinateSpace }
        this.motionPresentationEnabled = motionPresentationEnabled
        innerScrollState.replaceTopology(scrollContainers)
        if (
            !motionPresentationEnabled ||
            componentMotionDependencies.values.all(Set<String>::isEmpty)
        ) {
            clearMotionPresentation()
        } else {
            installMotionPreflight()
        }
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
            host.setMotionVisible(
                !motionPresentation.isHiddenAny(
                    componentMotionDependencies[component.id].orEmpty(),
                ),
            )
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

    fun applyScrollOffsets(
        sequence: Long,
        offsets: List<NIScrollOffset>,
        settled: Boolean,
    ): NIScrollOffsetResult {
        val result = innerScrollState.apply(sequence, offsets, settled)
        if (result === NIScrollOffsetResult.Applied) {
            if (!settled) {
                val movingContainers =
                    offsets.mapTo(LinkedHashSet(), NIScrollOffset::id)
                        .ifEmpty { allMotionContainerIds() }
                hideForMotion(movingContainers)
            }
            webView?.let { repositionAll(it.scrollX, it.scrollY) }
            if (settled) clearMotionPresentation()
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
                    scrollY,
                )
            host.translationX = Math.round(screenRect.left).toFloat()
            host.translationY = Math.round(screenRect.top).toFloat()
            host.setCutouts(
                NIVisualCutoutGeometry.localize(
                    screenRect,
                    cutouts[id].orEmpty().map { region ->
                        screenRect(
                            region.rect,
                            region.scrollPath,
                            region.coordinateSpace,
                            scale,
                            scrollX,
                            scrollY,
                        )
                    },
                    zoom,
                ),
            )
            host.setScrollports(
                innerScrollState.scrollports(scrollPath).map { container ->
                    NIContainerGeometry.screenRect(
                        container.rect,
                        scale,
                        scrollX.toFloat(),
                        scrollY.toFloat(),
                    )
                }.let { scrollports ->
                    NIVisualCutoutGeometry.localize(screenRect, scrollports, zoom)
                },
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

    private fun screenRect(
        rect: IslandRect,
        scrollPath: List<String>,
        coordinateSpace: NICoordinateSpace,
        scale: Float = cssScale(),
        rootScrollX: Int = webView?.scrollX ?: 0,
        rootScrollY: Int = webView?.scrollY ?: 0,
    ): NIViewRect {
        val effectiveRect = innerScrollState.translate(rect, scrollPath)
        return NIContainerGeometry.screenRect(
            effectiveRect,
            scale,
            if (coordinateSpace == NICoordinateSpace.DOCUMENT) rootScrollX.toFloat() else 0f,
            if (coordinateSpace == NICoordinateSpace.DOCUMENT) rootScrollY.toFloat() else 0f,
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
        val downTarget =
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                pickTarget(event.x, event.y).island?.let(hosts::get) ?: webView
            } else {
                null
            }
        val route = gestureRoute.route(action, downTarget)
        val target = route.target
        if (target == null) return if (route.consume) true else super.dispatchTouchEvent(event)
        trackWebMotionGesture(event, target)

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
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            lastRoutedEvent?.recycle()
            lastRoutedEvent = null
        }
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val containers = scrollContainersAt(event.x, event.y)
            if (containers.isNotEmpty()) {
                hideForMotion(containers)
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (
            event.action == KeyEvent.ACTION_DOWN &&
            webView?.hasFocus() == true &&
            event.keyCode in SCROLL_KEY_CODES
        ) {
            hideForMotion(allMotionContainerIds())
        }
        return super.dispatchKeyEvent(event)
    }

    private fun cancelDetachedGesture(target: View) {
        if (!gestureRoute.detach(target)) return
        lastRoutedEvent?.let { previous ->
            val cancel = MotionEvent.obtain(previous)
            cancel.action = MotionEvent.ACTION_CANCEL
            target.dispatchTouchEvent(cancel)
            cancel.recycle()
            previous.recycle()
        }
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
                scrollports.any {
                    !screenRect(
                        it.rect,
                        emptyList(),
                        NICoordinateSpace.DOCUMENT,
                    ).contains(x, y)
                }
            ) {
                continue
            }
            val excluded =
                exclusions[id]?.any { region ->
                    screenRect(
                        region.rect,
                        region.scrollPath,
                        region.coordinateSpace,
                    ).contains(x, y)
                } ?: false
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
                    visibleScreenRect?.let {
                        NIContainerGeometry.intersection(
                            it,
                            screenRect(
                                scrollport.rect,
                                emptyList(),
                                NICoordinateSpace.DOCUMENT,
                            ),
                        )
                    }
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

    private fun trackWebMotionGesture(
        event: MotionEvent,
        target: View,
    ) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                webGestureDownX = event.x
                webGestureDownY = event.y
                webGestureScrollContainers =
                    if (target === webView) {
                        scrollContainersAt(event.x, event.y)
                    } else {
                        emptySet()
                    }
            }

            MotionEvent.ACTION_MOVE -> {
                if (target !== webView || webGestureScrollContainers.isEmpty()) return
                val dx = abs(event.x - webGestureDownX)
                val dy = abs(event.y - webGestureDownY)
                if (dx > touchSlop || dy > touchSlop) {
                    hideForMotion(webGestureScrollContainers)
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                webGestureScrollContainers = emptySet()
            }
        }
    }

    private fun scrollContainersAt(
        x: Float,
        y: Float,
    ): Set<String> {
        val activeContainers = allMotionContainerIds()
        if (activeContainers.isEmpty()) return emptySet()
        return activeContainers.filterTo(LinkedHashSet()) { id ->
            innerScrollState.scrollport(id)?.rect?.let {
                screenRect(
                    it,
                    emptyList(),
                    NICoordinateSpace.DOCUMENT,
                )
            }?.contains(x, y) == true
        }
    }

    private fun allMotionContainerIds(): Set<String> =
        if (motionPresentationEnabled) {
            componentMotionDependencies.values.flatten().toSet()
        } else {
            emptySet()
        }

    private fun hideForMotion(containerIds: Collection<String>) {
        if (!motionPresentationEnabled || containerIds.isEmpty()) return
        val activeIds = containerIds.filterTo(LinkedHashSet()) {
            componentMotionDependencies.values.any { dependencies -> it in dependencies }
        }
        if (activeIds.isEmpty()) return
        motionPresentation.hide(activeIds)
        for ((id, host) in hosts) {
            if (componentMotionDependencies[id].orEmpty().any(activeIds::contains)) {
                host.setMotionVisible(false)
            }
        }
    }

    internal fun prepareScrollPresentation(containerIds: Collection<String>): Boolean {
        if (containerIds.isEmpty()) return false
        var prepared = false
        val completed = runOnUiThreadBounded {
            if (allMotionContainerIds().containsAll(containerIds)) {
                hideForMotion(containerIds)
                prepared = true
            }
        }
        return completed && prepared
    }

    private fun clearMotionPresentation() {
        motionPresentation.clear()
        for ((id, host) in hosts) {
            if (id in documentRects) host.setMotionVisible(true)
        }
    }

    private fun installMotionPreflight() {
        val view = webView ?: return
        val install = {
            if (webView === view) {
                view.evaluateJavascript(
                    NIMotionPreflightScript.source(motionPreflightToken),
                    null,
                )
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) install() else mainHandler.post(install)
    }

    private inner class MotionPreflightBridge {
        @JavascriptInterface
        fun preflight(
            token: String?,
            requestValue: String?,
        ): Boolean {
            if (!validPreflightToken(token)) return false
            val request = NIMotionPreflightRequest.parse(requestValue) ?: return false
            return prepareScrollPresentation(request.containerIds)
        }
    }

    private fun validPreflightToken(value: String?): Boolean {
        if (value == null || value.length != motionPreflightToken.length) return false
        return MessageDigest.isEqual(
            motionPreflightToken.toByteArray(StandardCharsets.UTF_8),
            value.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun runOnUiThreadBounded(action: () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
            return true
        }
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                action()
            } finally {
                latch.countDown()
            }
        }
        return try {
            latch.await(PREFLIGHT_UI_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }
}
