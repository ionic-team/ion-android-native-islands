package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NITouchHandoffTest {
    @Test fun aDragPastSlopGoesToTheAxisThatScrolls() {
        assertTrue(NITouchHandoff.shouldHandOff(5f, -40f, 24f, scrollsX = false, scrollsY = true))
        assertTrue(NITouchHandoff.shouldHandOff(-40f, 5f, 24f, scrollsX = true, scrollsY = false))
    }

    @Test fun anIslandKeepsMovementWithinSlopOrAlongAnAxisThatCannotScroll() {
        assertFalse(NITouchHandoff.shouldHandOff(10f, 20f, 24f, scrollsX = true, scrollsY = true))
        assertFalse(NITouchHandoff.shouldHandOff(5f, -40f, 24f, scrollsX = true, scrollsY = false))
    }

    @Test
    fun aTouchFromASideBandIsTheIslandsUntilItSwipesAcross() {
        val slop = 8f
        // A tap, and a drag along the band (a list scrolled from its edge), stay with the island.
        assertFalse(NITouchHandoff.leavesEdge(3f, 2f, slop, acrossX = true, acrossY = false))
        assertFalse(NITouchHandoff.leavesEdge(4f, 40f, slop, acrossX = true, acrossY = false))
        // Across it, past the slop: the back swipe.
        assertTrue(NITouchHandoff.leavesEdge(-20f, 6f, slop, acrossX = true, acrossY = false))
        // A bottom band's swipe runs up.
        assertTrue(NITouchHandoff.leavesEdge(2f, -30f, slop, acrossX = false, acrossY = true))
        assertFalse(NITouchHandoff.leavesEdge(30f, -2f, slop, acrossX = false, acrossY = true))
    }
}
