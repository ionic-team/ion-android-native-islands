package io.ionic.libs.ionnativeislandslib

internal data class NIViewRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadius: Float = 0f,
) {
    fun contains(x: Float, y: Float): Boolean {
        if (x < left || x >= right || y < top || y >= bottom) return false
        val radius = cornerRadius.coerceIn(0f, minOf((right - left) / 2f, (bottom - top) / 2f))
        if (radius == 0f) return true
        val nearestX = x.coerceIn(left + radius, right - radius)
        val nearestY = y.coerceIn(top + radius, bottom - radius)
        val deltaX = x - nearestX
        val deltaY = y - nearestY
        return deltaX * deltaX + deltaY * deltaY <= radius * radius
    }
}

/** Pure CSS-document to Android-view geometry shared by positioning and hit testing. */
internal object NIContainerGeometry {
    fun clampedCornerRadius(rect: IslandRect): Float =
        rect.cornerRadius.coerceIn(0f, minOf(rect.width / 2f, rect.height / 2f))

    fun cssScale(density: Float, initialWebScale: Float, currentWebScale: Float): Float {
        val base = initialWebScale.takeIf { it.isFinite() && it > 0f } ?: 1f
        val current = currentWebScale.takeIf { it.isFinite() && it > 0f } ?: base
        return density * current / base
    }

    /**
     * One scrollport's aperture on screen. A pane pinned to the viewport does
     * not move with the document, so the document displacement is taken off
     * only when the aperture is described in document coordinates.
     */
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
            clampedCornerRadius(rect) * cssScale,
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
