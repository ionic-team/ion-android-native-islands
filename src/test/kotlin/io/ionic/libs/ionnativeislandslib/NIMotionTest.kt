package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NIMotionTest {
    private val pagePush = NIEasing.CubicBezier(0.0, 0.8, 0.3, 1.0)

    private fun slide(
        from: DoubleArray,
        to: DoubleArray,
        easing: NIEasing = NIEasing.Linear,
        startTime: Double = 1000.0,
        sampledTime: Double = 0.0,
        iterations: Double = 1.0,
        direction: String = "normal",
        delay: Double = 0.0,
        channel: NIMotionChannel = NIMotionChannel.TRANSLATE,
    ) = NIMotionAnimation(
        channel = channel,
        keyframes = listOf(NIMotionKeyframe(0.0, from, easing), NIMotionKeyframe(1.0, to, NIEasing.Linear)),
        easing = NIEasing.Linear,
        delay = delay,
        duration = 400.0,
        iterations = iterations,
        iterationStart = 0.0,
        direction = direction,
        startTime = startTime,
        playbackRate = 1.0,
        sampledTime = sampledTime,
    )

    @Test
    fun `cubic Béziers match the curve CSS draws`() {
        assertEquals(0.6068953650974688, pagePush.apply(0.1), 1e-6)
        assertEquals(0.9430190304233406, pagePush.apply(0.5), 1e-6)
        val ease = NIEasing.CubicBezier(0.25, 0.1, 0.25, 1.0)
        assertEquals(0.8024033875848569, ease.apply(0.5), 1e-6)
        assertEquals(0.40851059135539586, ease.apply(0.25), 1e-6)
        assertEquals(0.0, ease.apply(0.0), 0.0)
        assertEquals(1.0, ease.apply(1.0), 0.0)
    }

    @Test
    fun `steps and linear stops follow CSS Easing`() {
        assertEquals(0.25, NIEasing.Steps(4, "end").apply(0.3), 0.0)
        assertEquals(0.5, NIEasing.Steps(4, "start").apply(0.3), 0.0)
        assertEquals(0.5, NIEasing.Steps(5, "none").apply(0.5), 0.0)
        assertEquals(0.25, NIEasing.Steps(3, "both").apply(0.1), 0.0)
        assertEquals(1.0, NIEasing.Steps(4, "end").apply(1.0), 0.0)
        val stops = NIEasing.Points(doubleArrayOf(0.0, 0.5, 1.0), doubleArrayOf(0.0, 0.25, 1.0))
        assertEquals(0.625, stops.apply(0.75), 1e-9)
        assertEquals(0.125, stops.apply(0.25), 1e-9)
    }

    @Test
    fun `a page push moves by how far its translation changed since the layout`() {
        val motion = NIMotion(listOf(slide(doubleArrayOf(128.0, 0.0), doubleArrayOf(0.0, 0.0), pagePush)))
        assertEquals(0.0 to 0.0, motion.offset(1000.0))
        val (x, y) = motion.offset(1200.0)
        assertEquals(-128.0 * 0.9430190304233406, x, 1e-4)
        assertEquals(0.0, y, 0.0)
        assertEquals(-128.0, motion.offset(1400.0).first, 1e-9)
        assertEquals(-128.0, motion.offset(5000.0).first, 1e-9)
        assertEquals(0.0, motion.offset(900.0).first, 1e-9)
        assertTrue(motion.runsAfter(1399.0))
        assertFalse(motion.runsAfter(1400.0))
    }

    @Test
    fun `a layout measured mid-motion is moved from where it was measured`() {
        val motion = NIMotion(listOf(slide(doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, -400.0), sampledTime = 100.0)))
        assertEquals(0.0, motion.offset(1100.0).second, 1e-9)
        assertEquals(-100.0, motion.offset(1200.0).second, 1e-9)
    }

    @Test
    fun `iterations and directions repeat the keyframes`() {
        val alternate = slide(doubleArrayOf(0.0, 0.0), doubleArrayOf(100.0, 0.0), iterations = 2.0, direction = "alternate")
        assertEquals(25.0, alternate.valueAt(100.0)[0], 1e-9)
        assertEquals(75.0, alternate.valueAt(500.0)[0], 1e-9)
        assertEquals(0.0, alternate.valueAt(800.0)[0], 1e-9)
        val reverse = slide(doubleArrayOf(0.0, 0.0), doubleArrayOf(100.0, 0.0), direction = "reverse")
        assertEquals(75.0, reverse.valueAt(100.0)[0], 1e-9)
        val forever = slide(doubleArrayOf(0.0, 0.0), doubleArrayOf(100.0, 0.0), iterations = Double.POSITIVE_INFINITY)
        assertEquals(50.0, forever.valueAt(4200.0)[0], 1e-9)
        val delayed = slide(doubleArrayOf(0.0, 0.0), doubleArrayOf(100.0, 0.0), delay = 100.0)
        assertEquals(0.0, delayed.valueAt(50.0)[0], 1e-9)
        assertEquals(50.0, delayed.valueAt(300.0)[0], 1e-9)
    }

    @Test
    fun `a fade gives the element's opacity, clamped`() {
        val fade = slide(doubleArrayOf(1.0), doubleArrayOf(0.0), channel = NIMotionChannel.OPACITY)
        val motion = NIMotion(listOf(fade))
        assertEquals(0.5, motion.opacity(1200.0)!!, 1e-9)
        assertEquals(0.0, motion.opacity(9000.0)!!, 1e-9)
    }

    @Test
    fun `the page clock is the smallest delay seen`() {
        val clock = NIPageClock()
        assertNull(clock.pageTime(0L))
        clock.sample(1000.0, 5_003_000_000L)
        clock.sample(1010.0, 5_011_000_000L)
        clock.sample(1020.0, 5_030_000_000L)
        assertEquals(1016.0, clock.pageTime(5_017_000_000L)!!, 1e-9)
        clock.clear()
        assertNull(clock.pageTime(5_017_000_000L))
    }

    private fun payload(easing: JSONObject? = JSONObject().put("bezier", JSONArray(listOf(0, 0.8, 0.3, 1)))) =
        JSONArray().put(
            JSONObject()
                .put("id", "motion-1")
                .put(
                    "animations",
                    JSONArray().put(
                        JSONObject()
                            .put("channel", "translate")
                            .put(
                                "keyframes",
                                JSONArray()
                                    .put(
                                        JSONObject().put("offset", 0).put("value", JSONArray(listOf(128, 0))).apply {
                                            if (easing != null) put("easing", easing)
                                        },
                                    )
                                    .put(JSONObject().put("offset", 1).put("value", JSONArray(listOf(0, 0)))),
                            )
                            .put("delay", 0)
                            .put("endDelay", 0)
                            .put("duration", 400)
                            .put("iterations", 1)
                            .put("iterationStart", 0)
                            .put("direction", "normal")
                            .put("fill", "forwards")
                            .put("startTime", 1000.5)
                            .put("playbackRate", 1)
                            .put("sampledTime", 0),
                    ),
                ),
        )

    @Test
    fun `a motion payload is checked and read`() {
        val (ids, error) = NIMotionPayload.validate(payload())
        assertNull(error)
        assertEquals(setOf("motion-1"), ids)
        val motion = NIMotionPayload.parse(payload())["motion-1"]
        assertNotNull(motion)
        assertEquals(-128.0 * 0.9430190304233406, motion!!.offset(1200.5).first, 1e-4)
        assertNull(NIMotionPayload.pathError(JSONArray(listOf("motion-1")), ids, "component 'a'"))
        assertEquals(
            "component 'a' motionPath references unknown motion 'motion-2'",
            NIMotionPayload.pathError(JSONArray(listOf("motion-2")), ids, "component 'a'"),
        )
        assertNotNull(NIMotionPayload.validate(payload(JSONObject().put("bezier", JSONArray(listOf(2, 0, 0, 1))))).second)
        assertNotNull(NIMotionPayload.validate(payload(JSONObject().put("steps", 0).put("jump", "end"))).second)
        val badChannel = payload().also {
            it.getJSONObject(0).getJSONArray("animations").getJSONObject(0).put("channel", "scale")
        }
        assertNotNull(NIMotionPayload.validate(badChannel).second)
        val infinite = payload().also {
            it.getJSONObject(0).getJSONArray("animations").getJSONObject(0).put("iterations", JSONObject.NULL)
        }
        assertNull(NIMotionPayload.validate(infinite).second)
        assertTrue(NIMotionPayload.parse(infinite)["motion-1"]!!.runsAfter(1.0e8))
    }
}
