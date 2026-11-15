package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs
import kotlin.math.hypot

/**
 * One finger dragging a scroller that scrolls along one axis, as Chromium scrolls it: 1:1 with the
 * finger's travel, less the touch slop Chromium takes off the first scroll along the finger's
 * direction. Before slop, across the axis, or toward an end the scroller is already at, it never
 * drives. Past slop it drives only once a page sample shows the scroller moving where the finger
 * put it: a page that prevents the scroll, or starts it late, sends none. A sample that disagrees
 * turns it off for the rest of the touch.
 */
internal class NIDragModel(
    val scrollerId: String,
    val vertical: Boolean,
    private val downX: Float,
    private val downY: Float,
    /** The scroller's offset as the finger came down, CSS px. */
    private val base: Float,
    /** How far it scrolls, CSS px. */
    private val end: Float,
    /** Screen px per CSS px. */
    private val scale: Float,
    /** Touch slop, screen px. */
    private val slop: Float,
    downAtMs: Double,
) {
    private enum class State { PENDING, STARTING, DRIVING, OFF }

    private var state = State.PENDING
    private var slopTaken = 0f

    /** Offsets driven, by page time; starts at rest at the touch. */
    private val driven = NIDrivenOffsets(downAtMs, base)

    val driving: Boolean get() = state == State.DRIVING

    /** Past slop, waiting for a page sample or driving. */
    val started: Boolean get() = state == State.STARTING || state == State.DRIVING

    /** The offset the finger has driven the scroller to; meaningful while [driving]. */
    val offset: Float get() = driven.last

    /** The scroller's offset along its axis with the finger at (x, y) at page time `atMs`; null when it does not drive. */
    fun move(x: Float, y: Float, atMs: Double): Float? {
        if (state == State.OFF) return null
        val dx = x - downX
        val dy = y - downY
        val along = if (vertical) dy else dx
        if (state == State.PENDING) {
            val distance = hypot(dx, dy)
            if (distance <= slop) return null
            val across = if (vertical) dx else dy
            // A finger moving up or left scrolls forward.
            val atEnd = if (along < 0f) base >= end - END_EPSILON else base <= END_EPSILON
            if (abs(across) > abs(along) || atEnd) {
                state = State.OFF
                return null
            }
            slopTaken = slop * along / distance
            state = State.STARTING
        }
        val offset = (base - (along - slopTaken) / scale).coerceIn(0f, end)
        driven.add(atMs, offset)
        return offset.takeIf { driving }
    }

    /**
     * Whether the page seeing the scroller at `seen` in its frame at `atMs` fits the finger (see
     * [NIDrivenOffsets]). When not, the model stops driving for the rest of the touch. The first that
     * fits and shows the scroller moved starts the drive.
     */
    fun check(seen: Float, atMs: Double): Boolean {
        if (!started) return true
        if (state == State.STARTING && abs(seen - base) <= END_EPSILON) return true
        val agrees = driven.fits(seen, atMs)
        state = if (agrees) State.DRIVING else State.OFF
        return agrees
    }

    /** Stops driving: the finger lifted, or another came down. */
    fun stop() {
        state = State.OFF
    }

    private companion object {
        const val END_EPSILON = 0.5f
    }
}
