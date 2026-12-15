package io.ionic.libs.ionnativeislandslib

/** How the page draws an island now: the screen box it covers, and its own box drawn into that. */
internal class NIDrawnIsland(
    val box: NIViewRect,
    /** Where a point of the island's own box, in CSS px, lands on screen, from `box`'s top-left. */
    val matrix: NIPlaneMap,
    /** The island's own box, in CSS px, and its corners there. */
    val width: Float,
    val height: Float,
    val radii: NICornerRadii,
) {
    fun covers(x: Float, y: Float): Boolean {
        val inverse = matrix.inverted() ?: return false
        val localX = x - box.left
        val localY = y - box.top
        return NIViewRect(0f, 0f, width, height, radii).contains(inverse.mapX(localX, localY), inverse.mapY(localX, localY))
    }
}

/**
 * Where the page's boxes are on screen in one pass: the page's scale and scroll, the inner
 * scrollers' offsets, and every motion at one page time.
 */
internal class NIScreenProjection(
    /** Screen px per CSS px. */
    val scale: Float,
    private val rootScrollX: Float,
    private val documentY: Float,
    /** The WebView's size in screen px: the scrollport of what sticks to the document. */
    private val viewportWidth: Float,
    private val viewportHeight: Float,
    private val scrollers: NIInnerScrollState,
    private val motions: Map<String, NIMotion>,
    /** The page time motions are drawn at; null before the page clock is known. */
    pageTime: Double?,
    /** Where the touch dragging what follows one is, viewport CSS px. */
    touch: Pair<Float, Float>? = null,
    /** How far up and left of where the page puts them everything is drawn, screen px. */
    private val shift: Pair<Float, Float> = 0f to 0f,
) {
    private val time = pageTime?.let {
        NIMotionTime(it, touch?.let { (x, y) -> x.toDouble() to y.toDouble() }, ::scrollOffset)
    }

    /** The WebView's own box on screen. */
    val viewport get() = NIViewRect(0f, 0f, viewportWidth, viewportHeight)

    /** Where a scroll-driven motion's scroller is scrolled to, in CSS px. */
    private fun scrollOffset(timeline: NIMotionTimeline): Double? {
        val scroller = timeline.scroller
        if (scroller == null) return ((if (timeline.vertical) documentY else rootScrollX) / scale).toDouble()
        val container = scrollers.container(scroller) ?: return null
        return (if (timeline.vertical) container.offsetY else container.offsetX).toDouble()
    }

    /** `moved`, a rect as its motions draw it now, scrolled onto the screen. */
    private fun screenRect(
        moved: IslandRect,
        scrollPath: List<String>,
        coordinateSpace: NICoordinateSpace,
    ): NIViewRect {
        val inDocument = coordinateSpace == NICoordinateSpace.DOCUMENT
        return NIContainerGeometry.screenRect(
            scrollers.translate(moved, scrollPath, ::stuck),
            scale,
            (if (inDocument) rootScrollX else 0f) + shift.first,
            (if (inDocument) documentY else 0f) + shift.second,
        )
    }

    private fun screenRect(
        rect: IslandRect,
        scrollPath: List<String>,
        coordinateSpace: NICoordinateSpace,
        motionPath: List<String>,
        motionOrigins: List<Pair<Float, Float>>,
    ): NIViewRect = screenRect(moved(rect, motionPath, motionOrigins), scrollPath, coordinateSpace)

    /**
     * `component` laid out at `rect` as the page draws it now: stuck, moved and scaled by its
     * motions (a motion's scale multiplies its transform), and scrolled.
     */
    fun drawn(component: IslandComponent, rect: IslandRect): NIDrawnIsland {
        val stuck = stuck(rect, component.sticky)
        val moved = moved(stuck, component.motionPath, component.motionOrigins)
        val transform = component.transform
        val motionScale = NIPlaneMap.scale(scale * moved.width / stuck.width, scale * moved.height / stuck.height)
        return NIDrawnIsland(
            box = screenRect(moved, component.scrollPath, component.coordinateSpace),
            matrix = motionScale * (transform?.matrix ?: NIPlaneMap.IDENTITY),
            width = transform?.width ?: rect.width,
            height = transform?.height ?: rect.height,
            radii = rect.cornerRadii,
        )
    }

    /** The box of an inner scroller itself, as its content scrolls inside it. */
    fun scroller(container: NIScrollContainer): NIViewRect {
        val (dx, dy) = stuck(container)
        val rect = container.rect.copy(x = container.rect.x + dx, y = container.rect.y + dy)
        return screenRect(rect, container.scrollPath, container.coordinateSpace, container.motionPath, container.motionOrigins)
    }

    /** What clips the content of each scroller on `scrollPath`. */
    fun scrollports(scrollPath: List<String>): List<NIViewRect> =
        scrollers.scrollports(scrollPath, ::stuck).map { container ->
            NIContainerGeometry.scrollportRect(
                container.copy(rect = moved(container.rect, container.motionPath, container.motionOrigins)),
                scale,
                rootScrollX,
                documentY,
            )
        }

    fun region(region: NIRegion): NIProjectedRegion =
        NIProjectedRegion(
            rect = screenRect(stuck(region.rect, region.sticky), region.scrollPath, region.coordinateSpace, region.motionPath, region.motionOrigins),
            clips = scrollports(region.scrollPath),
        )

    fun opacity(path: List<String>): Double {
        if (time == null) return 1.0
        var opacity = 1.0
        for (id in path) motions[id]?.opacity(time)?.let { opacity *= it }
        return opacity
    }

    fun fadedOut(path: List<String>): Boolean = opacity(path) < 0.5

    /** `rect` moved to where its `sticky` box sits in its scroller's current view. */
    private fun stuck(rect: IslandRect, sticky: NISticky?): IslandRect {
        if (sticky == null) return rect
        val (dx, dy) = sticky.offset(stickyView(sticky))
        return rect.copy(x = rect.x + dx, y = rect.y + dy)
    }

    /** How the sticky box `container` sits in moves it, and what it holds. */
    private fun stuck(container: NIScrollContainer): Pair<Float, Float> =
        container.sticky?.let { it.offset(stickyView(it)) } ?: (0f to 0f)

    /** What `sticky`'s scroller shows of its content now, or the document's viewport. */
    private fun stickyView(sticky: NISticky): IslandRect =
        scrollers.container(sticky.scroller)?.let {
            it.rect.copy(x = it.rect.x + it.drawnOffsetX, y = it.rect.y + it.drawnOffsetY)
        } ?: IslandRect(
            rootScrollX / scale,
            documentY / scale,
            viewportWidth / scale,
            viewportHeight / scale,
            NICornerRadii.SQUARE,
        )

    /**
     * `rect` as the motions in `path` (outermost first) draw it now: inner motions apply first,
     * each scaling about its origin from `rect`'s corner, then moving.
     */
    private fun moved(rect: IslandRect, path: List<String>, origins: List<Pair<Float, Float>>): IslandRect {
        if (path.isEmpty() || time == null) return rect
        var x = rect.x.toDouble()
        var y = rect.y.toDouble()
        var width = rect.width.toDouble()
        var height = rect.height.toDouble()
        var radius = 1.0
        for (index in path.indices.reversed()) {
            val motion = motions[path[index]] ?: continue
            val origin = origins.getOrNull(index)
            if (origin != null && motion.scales) {
                val (kx, ky) = motion.scale(time)
                val ox = rect.x + origin.first.toDouble()
                val oy = rect.y + origin.second.toDouble()
                x = ox + kx * (x - ox)
                y = oy + ky * (y - oy)
                width *= kx
                height *= ky
                radius *= minOf(kx, ky)
            }
            val (dx, dy) = motion.offset(time)
            x += dx
            y += dy
        }
        val unmoved = x == rect.x.toDouble() && y == rect.y.toDouble() &&
            width == rect.width.toDouble() && height == rect.height.toDouble()
        if (unmoved) return rect
        return IslandRect(x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat(), rect.cornerRadii * radius.toFloat())
    }
}
