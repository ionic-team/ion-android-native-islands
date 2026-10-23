package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs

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
