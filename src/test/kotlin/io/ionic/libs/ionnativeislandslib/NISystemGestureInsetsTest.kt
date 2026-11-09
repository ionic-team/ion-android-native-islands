package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NISystemGestureInsetsTest {
    private val insets = NISystemGestureInsets(left = 20f, top = 4f, right = 12f, bottom = 24f)

    @Test fun eachBandEndsAtItsInnerBoundary() {
        assertTrue(insets.contains(0f, 100f, 400f, 800f))
        assertTrue(insets.contains(200f, 0f, 400f, 800f))
        assertTrue(insets.contains(399f, 100f, 400f, 800f))
        assertTrue(insets.contains(200f, 799f, 400f, 800f))
        assertFalse(insets.contains(20f, 100f, 400f, 800f))
        assertFalse(insets.contains(200f, 4f, 400f, 800f))
        assertFalse(insets.contains(387f, 100f, 400f, 800f))
        assertFalse(insets.contains(200f, 775f, 400f, 800f))
        assertFalse(insets.contains(-1f, 20f, 400f, 800f))
    }

    @Test fun aViewBelowTheStatusBarKeepsOnlyWhatReachesIntoIt() {
        // A 1080 x 2400 window whose top band is the 128 px status bar; the view starts under it
        // and ends 63 px above the window's foot, inside a 147 px bottom band.
        val window = NISystemGestureInsets(left = 30f, top = 128f, right = 30f, bottom = 147f)
        val local = window.within(0f, 128f, 1080f, 2337f, 1080f, 2400f)
        assertEquals(NISystemGestureInsets(left = 30f, top = 0f, right = 30f, bottom = 84f), local)
        assertFalse(local.contains(540f, 10f, 1080f, 2209f))
    }

    @Test fun aBandSaysWhichWayItsSwipeRuns() {
        // The right band runs across x (back); the bottom one up and down (home); a corner both.
        assertEquals(true to false, insets.swipeAxes(395f, 300f, 400f, 800f))
        assertEquals(false to true, insets.swipeAxes(200f, 790f, 400f, 800f))
        assertEquals(true to true, insets.swipeAxes(395f, 790f, 400f, 800f))
        assertEquals(null, insets.swipeAxes(200f, 300f, 400f, 800f))
    }
}
