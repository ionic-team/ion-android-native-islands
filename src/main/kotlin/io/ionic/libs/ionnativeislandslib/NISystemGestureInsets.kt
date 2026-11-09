package io.ionic.libs.ionnativeislandslib

/** The system's gesture bands, measured from the edges of the view that routes touches. */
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

    /**
     * Which way the system's gesture from the band under `(x, y)` runs, as (across x, across y):
     * across a side band (back), up or down a top or bottom band; null outside every band.
     */
    fun swipeAxes(x: Float, y: Float, width: Float, height: Float): Pair<Boolean, Boolean>? {
        if (!contains(x, y, width, height)) return null
        val side = (left > 0f && x < left) || (right > 0f && x >= width - right)
        val end = (top > 0f && y < top) || (bottom > 0f && y >= height - bottom)
        return side to end
    }

    /** The bands of a window's insets that reach into a view at these window coordinates. */
    fun within(left: Float, top: Float, right: Float, bottom: Float, windowWidth: Float, windowHeight: Float) =
        NISystemGestureInsets(
            left = (this.left - left).coerceAtLeast(0f),
            top = (this.top - top).coerceAtLeast(0f),
            right = (this.right - (windowWidth - right)).coerceAtLeast(0f),
            bottom = (this.bottom - (windowHeight - bottom)).coerceAtLeast(0f),
        )
}
