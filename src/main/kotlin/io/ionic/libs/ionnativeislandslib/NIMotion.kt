package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal sealed interface NIEasing {
    fun apply(progress: Double): Double

    data object Linear : NIEasing {
        override fun apply(progress: Double): Double = progress
    }

    data class CubicBezier(val x1: Double, val y1: Double, val x2: Double, val y2: Double) : NIEasing {
        private val cx = 3.0 * x1
        private val bx = 3.0 * (x2 - x1) - cx
        private val ax = 1.0 - cx - bx
        private val cy = 3.0 * y1
        private val by = 3.0 * (y2 - y1) - cy
        private val ay = 1.0 - cy - by

        private fun x(t: Double) = ((ax * t + bx) * t + cx) * t
        private fun y(t: Double) = ((ay * t + by) * t + cy) * t
        private fun slope(t: Double) = (3.0 * ax * t + 2.0 * bx) * t + cx

        override fun apply(progress: Double): Double {
            if (progress <= 0.0) {
                val start = when {
                    x1 > 0.0 -> y1 / x1
                    y1 == 0.0 && x2 > 0.0 -> y2 / x2
                    y1 == 0.0 && y2 == 0.0 -> 1.0
                    else -> 0.0
                }
                return start * progress
            }
            if (progress >= 1.0) {
                val end = when {
                    x2 < 1.0 -> (y2 - 1.0) / (x2 - 1.0)
                    y2 == 1.0 && x1 < 1.0 -> (y1 - 1.0) / (x1 - 1.0)
                    y2 == 1.0 && y1 == 1.0 -> 1.0
                    else -> 0.0
                }
                return 1.0 + end * (progress - 1.0)
            }
            return y(solve(progress))
        }

        private fun solve(target: Double): Double {
            var t = target
            for (step in 0 until 8) {
                val error = x(t) - target
                if (abs(error) < 1e-7) return t
                val derivative = slope(t)
                if (abs(derivative) < 1e-6) break
                t -= error / derivative
            }
            var low = 0.0
            var high = 1.0
            t = target
            while (low < high) {
                val value = x(t)
                if (abs(value - target) < 1e-7) return t
                if (target > value) low = t else high = t
                t = (high - low) / 2.0 + low
                if (high - low < 1e-9) break
            }
            return t
        }
    }

    data class Steps(val steps: Int, val jump: String) : NIEasing {
        override fun apply(progress: Double): Double {
            var step = floor(progress * steps)
            if (jump == "start" || jump == "both") step += 1.0
            if (progress >= 0.0 && step < 0.0) step = 0.0
            val jumps = when (jump) {
                "none" -> steps - 1
                "both" -> steps + 1
                else -> steps
            }.toDouble()
            if (progress <= 1.0 && step > jumps) step = jumps
            return step / jumps
        }
    }

    data class Points(val inputs: DoubleArray, val outputs: DoubleArray) : NIEasing {
        override fun apply(progress: Double): Double {
            val last = inputs.size - 1
            var index = 0
            while (index < last - 1 && progress >= inputs[index + 1]) index++
            if (progress >= inputs[last]) {
                var end = last
                while (end > 0 && inputs[end - 1] == inputs[last]) end--
                if (progress == inputs[last] || end == 0) return outputs[last]
                return lerp(outputs[end - 1], outputs[last], (progress - inputs[end - 1]) / (inputs[last] - inputs[end - 1]))
            }
            val span = inputs[index + 1] - inputs[index]
            if (span <= 0.0) return outputs[index + 1]
            return lerp(outputs[index], outputs[index + 1], (progress - inputs[index]) / span)
        }
    }
}

private fun lerp(from: Double, to: Double, amount: Double): Double = from + (to - from) * amount

internal enum class NIMotionChannel { TRANSLATE, OPACITY, SCALE }

/**
 * A scroll-driven animation's timeline: the offset, in CSS px, of `scroller` (the document's when
 * null) along one axis, mapped onto 0% at `start` and 100% at `end`.
 */
internal class NIMotionTimeline(val scroller: String?, val vertical: Boolean, val start: Double, val end: Double) {
    fun percentAt(offset: Double): Double = (offset - start) / (end - start) * 100.0
}

/** An element a script moves one for one with a touch along one axis; the touch was at (`atX`, `atY`) in the layout. */
internal class NIMotionDrag(val vertical: Boolean, val atX: Double, val atY: Double) {
    /** How far the touch at `touch`, viewport CSS px, has moved the element since the layout. */
    fun offset(touch: Pair<Double, Double>): Pair<Double, Double> =
        if (vertical) 0.0 to touch.second - atY else touch.first - atX to 0.0
}

/**
 * When motions are drawn: the page clock, the scroll offsets that time scroll-driven ones, and
 * where the touch dragging what follows one is, viewport CSS px.
 */
internal class NIMotionTime(
    val page: Double,
    val touch: Pair<Double, Double>? = null,
    private val scrollOffset: (NIMotionTimeline) -> Double? = { null },
) {
    fun percentOf(timeline: NIMotionTimeline): Double? = scrollOffset(timeline)?.let(timeline::percentAt)
}

internal class NIMotionKeyframe(
    val offset: Double,
    val value: DoubleArray,
    val easing: NIEasing,
)

internal class NIMotionAnimation(
    val channel: NIMotionChannel,
    private val keyframes: List<NIMotionKeyframe>,
    private val easing: NIEasing,
    private val delay: Double,
    private val duration: Double,
    private val iterations: Double,
    private val iterationStart: Double,
    private val direction: String,
    private val startTime: Double,
    private val playbackRate: Double,
    /** The local time the layout measured the animation at. */
    val sampledTime: Double,
    /** Times the animation by scrolling; its times are then percentages of the timeline. */
    val timeline: NIMotionTimeline? = null,
) {
    private val activeDuration = if (iterations.isInfinite()) Double.POSITIVE_INFINITY else duration * iterations

    fun localTime(time: NIMotionTime): Double {
        val now = if (timeline == null) time.page else time.percentOf(timeline) ?: return sampledTime
        return (now - startTime) * playbackRate
    }

    /** Whether the clock still moves it after `time`; scrolling moves a scroll-driven one. */
    fun runsAfter(time: NIMotionTime): Boolean {
        if (timeline != null) return false
        val local = localTime(time)
        return if (playbackRate > 0) local < delay + activeDuration else local > 0.0
    }

    fun valueAt(localTime: Double): DoubleArray {
        val activeTime = min(max(localTime - delay, 0.0), activeDuration)
        val overall = (if (duration > 0.0) activeTime / duration else 0.0) + iterationStart
        var simple = if (overall.isInfinite()) iterationStart % 1.0 else overall % 1.0
        if (simple == 0.0 && activeTime > 0.0 && activeTime == activeDuration && iterations != 0.0) simple = 1.0
        val iteration = if (simple == 1.0) floor(overall) - 1.0 else floor(overall)
        val forwards = when (direction) {
            "reverse" -> false
            "alternate" -> iteration % 2.0 == 0.0
            "alternate-reverse" -> iteration % 2.0 != 0.0
            else -> true
        }
        val directed = if (forwards) simple else 1.0 - simple
        return interpolate(easing.apply(directed))
    }

    private fun interpolate(progress: Double): DoubleArray {
        val last = keyframes.size - 1
        var index = 0
        if (progress >= 1.0) {
            index = last - 1
            while (index > 0 && keyframes[index].offset == keyframes[last].offset) index--
        } else if (progress > 0.0) {
            while (index < last - 1 && progress >= keyframes[index + 1].offset) index++
        }
        val from = keyframes[index]
        val to = keyframes[index + 1]
        val span = to.offset - from.offset
        val local = if (span > 0.0) (progress - from.offset) / span else 1.0
        val eased = from.easing.apply(local)
        return DoubleArray(from.value.size) { lerp(from.value[it], to.value[it], eased) }
    }
}

/**
 * The page's animations of one element, and the touch dragging it, as native follows them from the
 * layout they were measured in.
 */
internal class NIMotion(private val animations: List<NIMotionAnimation>, private val drag: NIMotionDrag? = null) {
    /** An animation, and the value it had in the layout native draws from. */
    private class Measured(val animation: NIMotionAnimation) {
        val inLayout: DoubleArray = animation.valueAt(animation.sampledTime)

        fun at(time: NIMotionTime): DoubleArray = animation.valueAt(animation.localTime(time))
    }

    private val translation = channel(NIMotionChannel.TRANSLATE)
    private val fade = channel(NIMotionChannel.OPACITY)
    private val scaling = channel(NIMotionChannel.SCALE)

    private fun channel(channel: NIMotionChannel) = animations.firstOrNull { it.channel == channel }?.let(::Measured)

    val scales: Boolean get() = scaling != null

    /** Whether scrolling `scroller` (the document when null) moves it. */
    fun followsScroll(scroller: String?): Boolean =
        animations.any { it.timeline != null && it.timeline.scroller == scroller }

    /** Whether a touch drags it. */
    val dragged: Boolean get() = drag != null

    /** How far the translation, and the touch dragging it, have moved it since the layout. */
    fun offset(time: NIMotionTime): Pair<Double, Double> {
        val (dragX, dragY) = time.touch?.let { drag?.offset(it) } ?: (0.0 to 0.0)
        val translation = translation ?: return dragX to dragY
        val now = translation.at(time)
        return (now[0] - translation.inLayout[0] + dragX) to (now[1] - translation.inLayout[1] + dragY)
    }

    /** The scale about this motion's origin, relative to the one the layout drew at. */
    fun scale(time: NIMotionTime): Pair<Double, Double> {
        val scaling = scaling ?: return 1.0 to 1.0
        val (fromX, fromY) = scaling.inLayout
        if (fromX <= 0.0 || fromY <= 0.0) return 1.0 to 1.0
        val now = scaling.at(time)
        return (now[0] / fromX) to (now[1] / fromY)
    }

    fun opacity(time: NIMotionTime): Double? = fade?.at(time)?.get(0)?.coerceIn(0.0, 1.0)

    fun runsAfter(time: NIMotionTime): Boolean = animations.any { it.runsAfter(time) }
}
