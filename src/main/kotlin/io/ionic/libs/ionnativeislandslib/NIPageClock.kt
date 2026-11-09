package io.ionic.libs.ionnativeislandslib

import kotlin.math.min

/**
 * Maps native time onto the page's timeline, from the smallest delay seen between a page timestamp
 * and its arrival.
 */
internal class NIPageClock {
    private var offsetMs = Double.POSITIVE_INFINITY

    @Synchronized
    fun sample(pageMs: Double, nativeNanos: Long) {
        if (!pageMs.isFinite()) return
        offsetMs = min(offsetMs, nativeNanos / 1_000_000.0 - pageMs)
    }

    @Synchronized
    fun pageTime(nativeNanos: Long): Double? = offsetMs.takeIf(Double::isFinite)?.let { nativeNanos / 1_000_000.0 - it }

    @Synchronized
    fun clear() {
        offsetMs = Double.POSITIVE_INFINITY
    }
}
