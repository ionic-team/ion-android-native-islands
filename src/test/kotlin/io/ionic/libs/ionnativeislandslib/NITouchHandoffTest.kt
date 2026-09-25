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
}
