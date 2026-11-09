package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `a layout's motions play as the page's do`() {
        fun motion(change: (JSONObject) -> Unit = {}): NIMotion {
            val envelope = JSONObject()
                .put("components", JSONArray())
                .put("order", JSONArray())
                .put("exclusions", JSONObject())
                .put("cutouts", JSONObject())
                .put("scrollContainers", JSONArray())
                .put("sentAt", 1000.0)
                .put("motions", NativeIslandsLayoutValidationTest.motions(change))
            return requireNotNull(NILayoutPayload.read(envelope) { _, _ -> }).motions.getValue("motion-1")
        }
        assertEquals(-128.0 * 0.9430190304233406, motion().offset(1200.5).first, 1e-4)
        assertTrue(motion { it.put("iterations", JSONObject.NULL) }.runsAfter(1.0e8))
        val scaled = motion {
            it.put("channel", "scale")
            it.getJSONArray("keyframes").getJSONObject(0).put("value", JSONArray(listOf(1, 1)))
            it.getJSONArray("keyframes").getJSONObject(1).put("value", JSONArray(listOf(0.97, 0.97)))
        }
        assertEquals(0.97, scaled.scale(5000.0).first, 1e-9)
    }

    @Test
    fun `a scale is relative to the one the layout was drawn at`() {
        val press = NIMotion(
            listOf(
                slide(doubleArrayOf(1.0, 1.0), doubleArrayOf(0.5, 0.25), channel = NIMotionChannel.SCALE, sampledTime = 200.0),
            ),
        )
        assertTrue(press.scales)
        assertEquals(1.0 to 1.0, press.scale(1200.0))
        val (x, y) = press.scale(1400.0)
        assertEquals(0.5 / 0.75, x, 1e-9)
        assertEquals(0.25 / 0.625, y, 1e-9)
        assertEquals(0.0 to 0.0, press.offset(1400.0))
        assertFalse(NIMotion(listOf(slide(doubleArrayOf(0.0, 0.0), doubleArrayOf(1.0, 1.0)))).scales)
    }
}
