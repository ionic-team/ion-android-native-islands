package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIHitRoutingTest {
    @Test
    fun `interactive component owns the gesture`() {
        val decision = NIHitRouting.decide(
            listOf(NIHitCandidate("map", interactive = true, excluded = false)),
        )
        assertEquals("island", decision.owner)
        assertEquals("map", decision.island)
    }

    @Test
    fun `web exclusion keeps web ownership`() {
        val decision = NIHitRouting.decide(
            listOf(NIHitCandidate("map", interactive = true, excluded = true)),
        )
        assertEquals("web", decision.owner)
    }

    @Test
    fun `non interactive component keeps web ownership`() {
        val decision = NIHitRouting.decide(
            listOf(NIHitCandidate("camera", interactive = false, excluded = false)),
        )
        assertEquals("web", decision.owner)
    }
}
