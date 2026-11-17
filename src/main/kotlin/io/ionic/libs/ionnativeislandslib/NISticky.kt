package io.ionic.libs.ionnativeislandslib

internal data class NISticky(
    val scroller: String?,
    val natural: IslandRect,
    val bounds: IslandRect,
    val top: Float? = null,
    val right: Float? = null,
    val bottom: Float? = null,
    val left: Float? = null,
    /** The sticky box, in the same scroller, the block this one sticks inside moves with. */
    val within: NISticky? = null,
) {
    /** How far the box has stuck, with what holds it, in `view`, what its scroller shows. */
    fun offset(view: IslandRect): Pair<Float, Float> {
        val (outerX, outerY) = within?.offset(view) ?: (0f to 0f)
        return outerX + axis(natural.x + outerX, natural.width, bounds.x + outerX, bounds.width, view.x, view.width, left, right) to
            outerY + axis(natural.y + outerY, natural.height, bounds.y + outerY, bounds.height, view.y, view.height, top, bottom)
    }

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
