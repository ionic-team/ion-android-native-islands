package io.ionic.libs.ionnativeislandslib

/** Platform-reported edge bands that must stay owned by system/web gesture handling. */
internal data class NISystemGestureInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    fun contains(x: Float, y: Float, width: Float, height: Float): Boolean {
        if (width <= 0f || height <= 0f || x < 0f || y < 0f || x >= width || y >= height) return false
        return (left > 0f && x < left) ||
            (top > 0f && y < top) ||
            (right > 0f && x >= width - right) ||
            (bottom > 0f && y >= height - bottom)
    }
}
