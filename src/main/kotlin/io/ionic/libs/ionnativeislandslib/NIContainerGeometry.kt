package io.ionic.libs.ionnativeislandslib

internal data class NIViewRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadii: NICornerRadii = NICornerRadii.SQUARE,
) {
    fun contains(x: Float, y: Float): Boolean {
        if (x < left || x >= right || y < top || y >= bottom) return false
        return cornerRadii.contains(x, y, left, top, right, bottom)
    }
}

/** Pure CSS-document to Android-view geometry shared by positioning and hit testing. */
internal object NIContainerGeometry {
    fun fittedRadii(rect: IslandRect): NICornerRadii = rect.cornerRadii.fitted(rect.width, rect.height)

    fun cssScale(density: Float, initialWebScale: Float, currentWebScale: Float): Float {
        val base = initialWebScale.takeIf { it.isFinite() && it > 0f } ?: 1f
        val current = currentWebScale.takeIf { it.isFinite() && it > 0f } ?: base
        return density * current / base
    }

    fun scrollportRect(
        container: NIScrollContainer,
        cssScale: Float,
        rootScrollX: Float,
        documentY: Float,
    ): NIViewRect {
        val fixedToViewport = container.coordinateSpace == NICoordinateSpace.VIEWPORT
        return screenRect(
            container.rect,
            cssScale,
            if (fixedToViewport) 0f else rootScrollX,
            if (fixedToViewport) 0f else documentY,
        )
    }

    fun screenRect(
        rect: IslandRect,
        cssScale: Float,
        scrollX: Float,
        scrollY: Float,
    ): NIViewRect {
        return NIViewRect(
            rect.x * cssScale - scrollX,
            rect.y * cssScale - scrollY,
            (rect.x + rect.width) * cssScale - scrollX,
            (rect.y + rect.height) * cssScale - scrollY,
            fittedRadii(rect) * cssScale,
        )
    }

    fun intersects(
        left: NIViewRect,
        right: NIViewRect,
    ): Boolean =
        left.left < right.right &&
            right.left < left.right &&
            left.top < right.bottom &&
            right.top < left.bottom

    fun intersection(
        left: NIViewRect,
        right: NIViewRect,
    ): NIViewRect? {
        if (!intersects(left, right)) return null
        return NIViewRect(
            left = maxOf(left.left, right.left),
            top = maxOf(left.top, right.top),
            right = minOf(left.right, right.right),
            bottom = minOf(left.bottom, right.bottom),
        )
    }
}

internal data class NIOutlineShape(
    val radius: Float,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    companion object {
        val SQUARE = NIOutlineShape(0f, 0, 0, 0, 0)

        fun of(radii: NICornerRadii): NIOutlineShape? {
            val radius = radii.sharedRadius() ?: return null
            if (radius == 0f) return SQUARE
            val reach = kotlin.math.ceil(radius).toInt()
            fun push(first: Float, second: Float) = if (first <= 0f && second <= 0f) reach else 0
            val shape = NIOutlineShape(
                radius,
                left = push(radii.topLeft, radii.bottomLeft),
                top = push(radii.topLeft, radii.topRight),
                right = push(radii.topRight, radii.bottomRight),
                bottom = push(radii.bottomLeft, radii.bottomRight),
            )
            val hidden = { corner: Float, horizontal: Int, vertical: Int -> corner > 0f || horizontal > 0 || vertical > 0 }
            val reachable = hidden(radii.topLeft, shape.left, shape.top) &&
                hidden(radii.topRight, shape.right, shape.top) &&
                hidden(radii.bottomRight, shape.right, shape.bottom) &&
                hidden(radii.bottomLeft, shape.left, shape.bottom)
            return shape.takeIf { reachable }
        }
    }
}
