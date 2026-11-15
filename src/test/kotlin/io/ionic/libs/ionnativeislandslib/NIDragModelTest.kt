package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NIDragModelTest {
    // A vertical scroller at 100 of 500 CSS px, 2 screen px per CSS px, 16 px slop, finger down at y 800.
    private fun model(base: Float = 100f) =
        NIDragModel("s", vertical = true, downX = 200f, downY = 800f, base = base, end = 500f, scale = 2f, slop = 16f, downAtMs = 0.0)

    @Test
    fun theFingerDrivesOnceThePageScrollsAndUntilASampleDisagrees() {
        val drag = model()
        assertNull(drag.move(200f, 790f, 8.0))
        // Past slop it waits for the page: a sample that has not moved yet keeps it waiting.
        assertNull(drag.move(200f, 764f, 16.0))
        assertTrue(drag.check(100f, 16.0))
        assertNull(drag.move(200f, 724f, 32.0))
        // The page moved where the finger put it (36 px up less 16 px slop is 10 CSS px): drive.
        assertTrue(drag.check(111f, 30.0))
        assertEquals(135f, drag.move(200f, 714f, 40.0)!!, 0.001f)
        // A sample far from every recent finger offset stops the drive for the rest of the touch.
        assertFalse(drag.check(100f, 70.0))
        assertFalse(drag.driving)
        assertNull(drag.move(200f, 700f, 80.0))
    }

    @Test
    fun aDragTheSamplesDoNotConfirmAcrossTheAxisOrPastAnEndNeverDrives() {
        val prevented = model()
        prevented.move(200f, 764f, 16.0)
        assertNull(prevented.move(200f, 700f, 48.0))
        assertFalse(prevented.driving)
        val across = model()
        assertNull(across.move(230f, 790f, 16.0))
        assertFalse(across.started)
        val pastTop = model(base = 0f)
        assertNull(pastTop.move(200f, 840f, 16.0))
        assertFalse(pastTop.started)
    }

    @Test
    fun chromiumTruncatesTheSlopToWholeDips() {
        assertEquals(7f, chromiumDips(20, 2.55f), 0f)
        assertEquals(8f, chromiumDips(22, 2.75f), 0f)
    }
}
