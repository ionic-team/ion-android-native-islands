package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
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

internal enum class NIMotionChannel { TRANSLATE, OPACITY }

internal class NIMotionKeyframe(
    val offset: Double,
    val value: DoubleArray,
    val easing: NIEasing,
)

internal class NIMotionAnimation(
    val channel: NIMotionChannel,
    val keyframes: List<NIMotionKeyframe>,
    val easing: NIEasing,
    val delay: Double,
    val duration: Double,
    val iterations: Double,
    val iterationStart: Double,
    val direction: String,
    val startTime: Double,
    val playbackRate: Double,
    val sampledTime: Double,
) {
    private val activeDuration = if (iterations.isInfinite()) Double.POSITIVE_INFINITY else duration * iterations

    fun localTime(pageTime: Double): Double = (pageTime - startTime) * playbackRate

    fun runsAfter(pageTime: Double): Boolean {
        val local = localTime(pageTime)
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

internal class NIMotion(val animations: List<NIMotionAnimation>) {
    private val translation = animations.firstOrNull { it.channel == NIMotionChannel.TRANSLATE }
    private val fade = animations.firstOrNull { it.channel == NIMotionChannel.OPACITY }
    private val sampled = translation?.valueAt(translation.sampledTime)

    private var evaluatedAt = Double.NaN
    private var offset = 0.0 to 0.0
    private var opacity: Double? = null

    private fun evaluate(pageTime: Double) {
        if (pageTime == evaluatedAt) return
        evaluatedAt = pageTime
        offset = if (translation != null && sampled != null) {
            val now = translation.valueAt(translation.localTime(pageTime))
            (now[0] - sampled[0]) to (now[1] - sampled[1])
        } else {
            0.0 to 0.0
        }
        opacity = fade?.let { min(1.0, max(0.0, it.valueAt(it.localTime(pageTime))[0])) }
    }

    fun offset(pageTime: Double): Pair<Double, Double> {
        evaluate(pageTime)
        return offset
    }

    fun opacity(pageTime: Double): Double? {
        evaluate(pageTime)
        return opacity
    }

    fun runsAfter(pageTime: Double): Boolean = animations.any { it.runsAfter(pageTime) }
}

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

internal object NIMotionPayload {
    const val MAX_ANIMATIONS = 2
    private val directions = setOf("normal", "reverse", "alternate", "alternate-reverse")
    private val fills = setOf("none", "forwards", "backwards", "both")
    private val jumps = setOf("start", "end", "none", "both")

    fun validate(value: Any?): Pair<Set<String>, String?> {
        if (value == null) return emptySet<String>() to null
        val motions = value as? JSONArray ?: return emptySet<String>() to "motions must be an array"
        val ids = HashSet<String>()
        for (index in 0 until motions.length()) {
            val motion = motions.optJSONObject(index) ?: return ids to "motion $index must be an object"
            val id = motion.opt("id") as? String
            if (id == null || !validIdentifier(id)) return ids to "motion $index has an invalid id"
            if (!ids.add(id)) return ids to "duplicate motion id '$id'"
            val animations = motion.opt("animations") as? JSONArray
                ?: return ids to "motion '$id' animations must be an array"
            if (animations.length() !in 1..MAX_ANIMATIONS) return ids to "motion '$id' has an invalid number of animations"
            val channels = HashSet<String>()
            for (entry in 0 until animations.length()) {
                val animation = animations.optJSONObject(entry)
                    ?: return ids to "motion '$id' animation $entry must be an object"
                animationError(animation, channels)?.let { return ids to "motion '$id' animation $entry $it" }
            }
        }
        return ids to null
    }

    private fun animationError(animation: JSONObject, channels: MutableSet<String>): String? {
        val channel = animation.opt("channel") as? String
        if (channel != "translate" && channel != "opacity") return "has an invalid channel"
        if (!channels.add(channel)) return "repeats a channel"
        val keyframes = animation.opt("keyframes") as? JSONArray ?: return "keyframes must be an array"
        if (keyframes.length() < 2) return "has an invalid number of keyframes"
        var previous = 0.0
        for (index in 0 until keyframes.length()) {
            val keyframe = keyframes.optJSONObject(index) ?: return "keyframe $index must be an object"
            val offset = number(keyframe.opt("offset")) ?: return "keyframe $index has an invalid offset"
            if (offset < previous || offset > 1.0) return "keyframe offsets must ascend within 0 to 1"
            if ((index == 0 && offset != 0.0) || (index == keyframes.length() - 1 && offset != 1.0)) {
                return "keyframes must span 0 to 1"
            }
            previous = offset
            val value = keyframe.opt("value") as? JSONArray ?: return "keyframe $index value must be an array"
            val size = if (channel == "translate") 2 else 1
            if (value.length() != size) return "keyframe $index has an invalid value"
            for (component in 0 until size) {
                val number = number(value.opt(component)) ?: return "keyframe $index has an invalid value"
                val valid = if (channel == "translate") {
                    NIGeometryValidation.validCoordinate(number)
                } else {
                    number in 0.0..1.0
                }
                if (!valid) return "keyframe $index has an invalid value"
            }
            if (keyframe.has("easing")) easingError(keyframe.opt("easing"))?.let { return "keyframe $index $it" }
        }
        if (animation.has("easing")) easingError(animation.opt("easing"))?.let { return it }
        for (name in listOf("startTime", "sampledTime", "delay", "endDelay")) {
            number(animation.opt(name)) ?: return "has an invalid $name"
        }
        val duration = number(animation.opt("duration"))
        if (duration == null || duration <= 0.0) return "has an invalid duration"
        val iterations = animation.opt("iterations")
        if (iterations != JSONObject.NULL) {
            val count = number(iterations)
            if (count == null || count < 0.0) return "has an invalid iterations"
        }
        val iterationStart = number(animation.opt("iterationStart"))
        if (iterationStart == null || iterationStart < 0.0) {
            return "has an invalid iterationStart"
        }
        val rate = number(animation.opt("playbackRate"))
        if (rate == null || rate == 0.0) return "has an invalid playbackRate"
        if (animation.opt("direction") !in directions) return "has an invalid direction"
        if (animation.opt("fill") !in fills) return "has an invalid fill"
        return null
    }

    private fun easingError(value: Any?): String? {
        val easing = value as? JSONObject ?: return "easing must be an object"
        val bezier = easing.opt("bezier") as? JSONArray
        val steps = easing.opt("steps")
        val points = easing.opt("points") as? JSONArray
        val kinds = listOfNotNull(bezier, steps, points).size
        if (kinds != 1) return "easing must name exactly one function"
        if (bezier != null) {
            if (bezier.length() != 4) return "has an invalid cubic Bézier"
            val values = List(4) { number(bezier.opt(it)) ?: return "has an invalid cubic Bézier" }
            if (values[0] !in 0.0..1.0 || values[2] !in 0.0..1.0) {
                return "has an invalid cubic Bézier"
            }
        }
        if (steps != null) {
            val count = number(steps)
            val jump = easing.opt("jump") as? String
            if (count == null || count % 1.0 != 0.0 || count < 1.0 || jump !in jumps) {
                return "has invalid steps"
            }
            if (jump == "none" && count < 2.0) return "has invalid steps"
        }
        if (points != null) {
            if (points.length() % 2 != 0 || points.length() < 4) {
                return "has invalid linear stops"
            }
            var input = Double.NEGATIVE_INFINITY
            for (index in 0 until points.length()) {
                val number = number(points.opt(index)) ?: return "has invalid linear stops"
                if (index % 2 == 0) {
                    if (number < input) return "has invalid linear stops"
                    input = number
                }
            }
        }
        return null
    }

    fun pathError(value: Any?, ids: Set<String>, label: String): String? {
        if (value == null) return null
        val path = value as? JSONArray ?: return "$label motionPath must be an array"
        val seen = HashSet<String>()
        for (index in 0 until path.length()) {
            val id = path.opt(index) as? String ?: return "$label motionPath entry $index has an invalid id"
            if (id !in ids) return "$label motionPath references unknown motion '$id'"
            if (!seen.add(id)) return "$label motionPath repeats motion '$id'"
        }
        return null
    }

    fun parse(value: JSONArray?): Map<String, NIMotion> {
        if (value == null) return emptyMap()
        val motions = LinkedHashMap<String, NIMotion>()
        for (index in 0 until value.length()) {
            val motion = value.getJSONObject(index)
            val animations = motion.getJSONArray("animations")
            val id = motion.getString("id")
            motions[id] = NIMotion(
                List(animations.length()) { entry -> animation(animations.getJSONObject(entry)) },
            )
        }
        return motions
    }

    fun path(value: Any?): List<String> {
        val path = value as? JSONArray ?: return emptyList()
        return List(path.length()) { path.getString(it) }
    }

    private fun animation(value: JSONObject): NIMotionAnimation {
        val keyframes = value.getJSONArray("keyframes")
        return NIMotionAnimation(
            channel = if (value.getString("channel") == "opacity") NIMotionChannel.OPACITY else NIMotionChannel.TRANSLATE,
            keyframes = List(keyframes.length()) { index ->
                val keyframe = keyframes.getJSONObject(index)
                val numbers = keyframe.getJSONArray("value")
                NIMotionKeyframe(
                    offset = keyframe.getDouble("offset"),
                    value = DoubleArray(numbers.length()) { numbers.getDouble(it) },
                    easing = easing(keyframe.optJSONObject("easing")),
                )
            },
            easing = easing(value.optJSONObject("easing")),
            delay = value.getDouble("delay"),
            duration = value.getDouble("duration"),
            iterations = if (value.isNull("iterations")) Double.POSITIVE_INFINITY else value.getDouble("iterations"),
            iterationStart = value.getDouble("iterationStart"),
            direction = value.getString("direction"),
            startTime = value.getDouble("startTime"),
            playbackRate = value.getDouble("playbackRate"),
            sampledTime = value.getDouble("sampledTime"),
        )
    }

    private fun easing(value: JSONObject?): NIEasing {
        if (value == null) return NIEasing.Linear
        value.optJSONArray("bezier")?.let { bezier ->
            return NIEasing.CubicBezier(bezier.getDouble(0), bezier.getDouble(1), bezier.getDouble(2), bezier.getDouble(3))
        }
        value.optJSONArray("points")?.let { points ->
            val count = points.length() / 2
            return NIEasing.Points(
                DoubleArray(count) { points.getDouble(it * 2) },
                DoubleArray(count) { points.getDouble(it * 2 + 1) },
            )
        }
        if (value.has("steps")) return NIEasing.Steps(value.getInt("steps"), value.getString("jump"))
        return NIEasing.Linear
    }

    private fun number(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf(Double::isFinite)

    private fun validIdentifier(value: String): Boolean =
        NIBridgeSecurity.isValidIdentifier(value)
}
