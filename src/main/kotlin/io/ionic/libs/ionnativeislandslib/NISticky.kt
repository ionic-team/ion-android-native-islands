package io.ionic.libs.ionnativeislandslib

internal data class NISticky(
    val scroller: String?,
    val natural: IslandRect,
    val bounds: IslandRect,
    val top: Float? = null,
    val right: Float? = null,
    val bottom: Float? = null,
    val left: Float? = null,
) {
    fun offset(view: IslandRect): Pair<Float, Float> =
        axis(natural.x, natural.width, bounds.x, bounds.width, view.x, view.width, left, right) to
            axis(natural.y, natural.height, bounds.y, bounds.height, view.y, view.height, top, bottom)

    private fun axis(
        start: Float,
        size: Float,
        boundsStart: Float,
        boundsSize: Float,
        viewStart: Float,
        viewSize: Float,
        leading: Float?,
        trailing: Float?,
    ): Float {
        if (leading != null) {
            val push = viewStart + leading - start
            if (push > 0f) return minOf(push, maxOf(0f, boundsStart + boundsSize - start - size))
        }
        if (trailing != null) {
            val pull = viewStart + viewSize - trailing - (start + size)
            if (pull < 0f) return maxOf(pull, minOf(0f, boundsStart - start))
        }
        return 0f
    }
}
