package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIFlingModelTest {
    private val ms = 1_000_000L
    private val frame = 1_000_000_000L / 60

    // A finger moving up at 1000 DIPs per second left a scroller at 100 of `end` CSS px, 1 CSS px per DIP.
    private fun fling(end: Float = 1000f) =
        NIFlingModel("s", vertical = true, lift = 100f, end = end, cssPerDip = 1f, along = -1000f, across = 0f, lastScrollNanos = 0L, liftAtMs = 0.0)

    @Test
    fun theSpeedIsChromiumsLeastSquaresFitAndRestartsAfterAPauseOrALateLift() {
        val velocity = NIFlingVelocity()
        for (i in 0..3) velocity.add(i * 8 * ms, 0f, i * 10f)
        assertEquals(1250f, velocity.velocity().second, 0.01f)
        velocity.lift(60 * ms)
        assertEquals(1250f, velocity.velocity().second, 0.01f)
        velocity.lift(104 * ms)
        assertEquals(0f, velocity.velocity().second, 0f)
        velocity.add(200 * ms, 0f, 0f)
        velocity.add(208 * ms, 0f, 10f)
        velocity.add(250 * ms, 0f, 20f)
        assertEquals(0f, velocity.velocity().second, 0f)
    }

    @Test
    fun itReplaysTheSplineFromTheLastScrollOrFromOneFrameBeforeALateFirstFrame() {
        // Reference values from ui::MobileScroller at 1000 DIPs per second: 16.60 DIPs after one 60 Hz
        // frame, 88.74 after 100 ms, 194.31 in all over 555 ms.
        val onTime = fling()
        assertEquals(116.60f, onTime.advance(frame, null), 0.02f)
        assertEquals(188.74f, onTime.advance(100 * ms, null), 0.02f)
        val late = fling()
        assertEquals(116.60f, late.advance(50 * ms, null), 0.02f)
        val whole = fling()
        var at = frame
        while (whole.running) {
            whole.advance(at, null)
            at += frame
        }
        assertTrue(whole.offset > 293f && whole.offset < 294.31f)
        val short = fling(end = 150f)
        short.advance(frame, null)
        assertTrue(short.running)
        assertEquals(150f, short.advance(4 * frame, null), 0f)
        assertFalse(short.running)
    }
}
