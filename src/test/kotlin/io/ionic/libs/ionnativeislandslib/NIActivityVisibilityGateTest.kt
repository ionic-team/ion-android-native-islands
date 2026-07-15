package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIActivityVisibilityGateTest {
    @Test fun startsRunnable() {
        assertTrue(NIActivityVisibilityGate().shouldRun)
    }

    @Test fun backgroundAndViewportMustBothRecover() {
        val gate = NIActivityVisibilityGate()
        assertFalse(gate.setViewportVisible(false))
        assertFalse(gate.setAppActive(false))
        assertFalse(gate.setAppActive(true))
        assertTrue(gate.setViewportVisible(true))
    }

    @Test fun foregroundDoesNotRestartAnOffscreenRenderer() {
        val gate = NIActivityVisibilityGate()
        gate.setViewportVisible(false)
        gate.setAppActive(false)

        assertFalse(gate.setAppActive(true))
    }

    @Test fun viewportEntryDoesNotRestartAWhileBackgrounded() {
        val gate = NIActivityVisibilityGate()
        gate.setAppActive(false)
        gate.setViewportVisible(false)

        assertFalse(gate.setViewportVisible(true))
    }

    @Test fun destructionIsTerminal() {
        val gate = NIActivityVisibilityGate()
        assertFalse(gate.destroy())
        assertFalse(gate.setAppActive(true))
        assertFalse(gate.setViewportVisible(true))
    }
}
