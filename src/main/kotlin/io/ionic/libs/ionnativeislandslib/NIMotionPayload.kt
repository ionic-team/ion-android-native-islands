package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

/** Checks and reads the `motions` of an `applyLayout` and the motion fields of what it places. */
internal object NIMotionPayload {
    private val directions = setOf("normal", "reverse", "alternate", "alternate-reverse")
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
            if (motion.has("drag")) dragError(motion.opt("drag"))?.let { return ids to "motion '$id' $it" }
            if (animations.length() == 0 && !motion.has("drag")) {
                return ids to "motion '$id' has an invalid number of animations"
            }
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
        if (channel != "translate" && channel != "opacity" && channel != "scale") return "has an invalid channel"
        if (!channels.add(channel)) return "repeats a channel"
        val keyframes = animation.opt("keyframes") as? JSONArray ?: return "keyframes must be an array"
        if (keyframes.length() < 2) return "has an invalid number of keyframes"
        var previous = 0.0
        for (index in 0 until keyframes.length()) {
            val keyframe = keyframes.optJSONObject(index) ?: return "keyframe $index must be an object"
            val offset = finiteNumber(keyframe.opt("offset")) ?: return "keyframe $index has an invalid offset"
            if (offset < previous || offset > 1.0) return "keyframe offsets must ascend within 0 to 1"
            if ((index == 0 && offset != 0.0) || (index == keyframes.length() - 1 && offset != 1.0)) {
                return "keyframes must span 0 to 1"
            }
            previous = offset
            val value = keyframe.opt("value") as? JSONArray ?: return "keyframe $index value must be an array"
            val size = if (channel == "opacity") 1 else 2
            if (value.length() != size) return "keyframe $index has an invalid value"
            for (component in 0 until size) {
                val number = finiteNumber(value.opt(component)) ?: return "keyframe $index has an invalid value"
                val valid = when (channel) {
                    "translate" -> true
                    "scale" -> number >= 0.0
                    else -> number in 0.0..1.0
                }
                if (!valid) return "keyframe $index has an invalid value"
            }
            if (keyframe.has("easing")) easingError(keyframe.opt("easing"))?.let { return "keyframe $index $it" }
        }
        if (animation.has("easing")) easingError(animation.opt("easing"))?.let { return it }
        for (name in listOf("startTime", "sampledTime", "delay")) {
            finiteNumber(animation.opt(name)) ?: return "has an invalid $name"
        }
        val duration = finiteNumber(animation.opt("duration"))
        if (duration == null || duration <= 0.0) return "has an invalid duration"
        val iterations = animation.opt("iterations")
        if (iterations != JSONObject.NULL) {
            val count = finiteNumber(iterations)
            if (count == null || count < 0.0) return "has an invalid iterations"
        }
        val iterationStart = finiteNumber(animation.opt("iterationStart"))
        if (iterationStart == null || iterationStart < 0.0) {
            return "has an invalid iterationStart"
        }
        val rate = finiteNumber(animation.opt("playbackRate"))
        if (rate == null || rate == 0.0) return "has an invalid playbackRate"
        if (animation.opt("direction") !in directions) return "has an invalid direction"
        if (animation.has("timeline")) timelineError(animation.opt("timeline"))?.let { return it }
        return null
    }

    private fun dragError(value: Any?): String? {
        val drag = value as? JSONObject ?: return "drag must be an object"
        if (drag.opt("axis") != "x" && drag.opt("axis") != "y") return "has an invalid drag axis"
        val at = drag.opt("at") as? JSONArray
        if (at == null || at.length() != 2 || (0 until 2).any { finiteNumber(at.opt(it)) == null }) {
            return "has an invalid drag point"
        }
        return null
    }

    private fun timelineError(value: Any?): String? {
        val timeline = value as? JSONObject ?: return "timeline must be an object"
        if (timeline.has("scroller")) {
            val scroller = timeline.opt("scroller") as? String
            if (scroller == null || !validIdentifier(scroller)) return "has an invalid timeline scroller"
        }
        if (timeline.opt("axis") != "x" && timeline.opt("axis") != "y") return "has an invalid timeline axis"
        val start = finiteNumber(timeline.opt("start"))
        val end = finiteNumber(timeline.opt("end"))
        if (start == null || end == null || end <= start) return "has an invalid timeline range"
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
            val values = List(4) { finiteNumber(bezier.opt(it)) ?: return "has an invalid cubic Bézier" }
            if (values[0] !in 0.0..1.0 || values[2] !in 0.0..1.0) {
                return "has an invalid cubic Bézier"
            }
        }
        if (steps != null) {
            val count = finiteNumber(steps)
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
                val number = finiteNumber(points.opt(index)) ?: return "has invalid linear stops"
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

    /** Where each motion in a path scales about: one [x, y] per entry, from the region's corner. */
    fun originsError(value: Any?, pathLength: Int, label: String): String? {
        if (value == null) return null
        val origins = value as? JSONArray ?: return "$label motionOrigins must be an array"
        if (origins.length() != pathLength) return "$label motionOrigins must match its motionPath"
        for (index in 0 until origins.length()) {
            val origin = origins.opt(index) as? JSONArray
            if (origin == null || origin.length() != 2 ||
                (0 until 2).any { finiteNumber(origin.opt(it)) == null }
            ) {
                return "$label motionOrigins entry $index is invalid"
            }
        }
        return null
    }

    fun origins(value: Any?): List<Pair<Float, Float>> {
        val origins = value as? JSONArray ?: return emptyList()
        return List(origins.length()) {
            val origin = origins.getJSONArray(it)
            origin.getDouble(0).toFloat() to origin.getDouble(1).toFloat()
        }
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
                motion.optJSONObject("drag")?.let { drag ->
                    val at = drag.getJSONArray("at")
                    NIMotionDrag(drag.getString("axis") == "y", at.getDouble(0), at.getDouble(1))
                },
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
            channel = when (value.getString("channel")) {
                "opacity" -> NIMotionChannel.OPACITY
                "scale" -> NIMotionChannel.SCALE
                else -> NIMotionChannel.TRANSLATE
            },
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
            timeline = value.optJSONObject("timeline")?.let { timeline ->
                NIMotionTimeline(
                    scroller = timeline.optString("scroller").takeIf { timeline.has("scroller") },
                    vertical = timeline.getString("axis") == "y",
                    start = timeline.getDouble("start"),
                    end = timeline.getDouble("end"),
                )
            },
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
}
