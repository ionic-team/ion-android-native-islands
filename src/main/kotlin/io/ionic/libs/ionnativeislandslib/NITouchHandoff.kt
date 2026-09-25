package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs

/**
 * A ScrollView's interception rule: a drag past touch slop along an axis that
 * can scroll belongs to the scroller, unless the island claimed it first with
 * `requestDisallowInterceptTouchEvent`.
 */
internal object NITouchHandoff {
    fun shouldHandOff(
        dx: Float,
        dy: Float,
        slop: Float,
        scrollsX: Boolean,
        scrollsY: Boolean,
    ): Boolean {
        val x = abs(dx)
        val y = abs(dy)
        if (y > slop && y >= x) return scrollsY
        if (x > slop && x > y) return scrollsX
        return false
    }
}
