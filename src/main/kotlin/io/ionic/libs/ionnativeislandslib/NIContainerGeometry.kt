package io.ionic.libs.ionnativeislandslib

internal data class NIViewRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}

internal data class NIViewPoint(val x: Float, val y: Float)

/** Pure CSS-document to Android-view geometry shared by positioning and hit testing. */
internal object NIContainerGeometry {
    fun localPoint(
        screenX: Float,
        screenY: Float,
        hostX: Float,
        hostY: Float,
        scaleX: Float,
        scaleY: Float,
    ): NIViewPoint {
        val sx = scaleX.takeIf { it.isFinite() && it > 0f } ?: 1f
        val sy = scaleY.takeIf { it.isFinite() && it > 0f } ?: 1f
        return NIViewPoint((screenX - hostX) / sx, (screenY - hostY) / sy)
    }

    fun cssScale(density: Float, initialWebScale: Float, currentWebScale: Float): Float {
        val base = initialWebScale.takeIf { it.isFinite() && it > 0f } ?: 1f
        val current = currentWebScale.takeIf { it.isFinite() && it > 0f } ?: base
        return density * current / base
    }

    fun screenRect(
        rect: IslandRectK,
        cssScale: Float,
        scrollX: Float,
        scrollY: Float,
        fixed: Boolean = false,
    ): NIViewRect {
        val offsetX = if (fixed) 0f else scrollX
        val offsetY = if (fixed) 0f else scrollY
        return NIViewRect(
            rect.x * cssScale - offsetX,
            rect.y * cssScale - offsetY,
            (rect.x + rect.w) * cssScale - offsetX,
            (rect.y + rect.h) * cssScale - offsetY,
        )
    }
}
