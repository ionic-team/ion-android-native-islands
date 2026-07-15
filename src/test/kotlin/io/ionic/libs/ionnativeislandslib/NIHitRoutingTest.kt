package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIHitRoutingTest {
    @Test
    fun `topmost non-interactive island blocks a lower interactive island`() {
        val decision = NIHitRouting.decide(listOf(
            NIHitCandidate("camera", overlay = false, interactive = false, excluded = false),
            NIHitCandidate("map", overlay = false, interactive = true, excluded = false),
        ))
        assertEquals(NIHitDecision("web", reason = "non_interactive"), decision)
    }

    @Test
    fun `topmost interactive island receives the gesture`() {
        val decision = NIHitRouting.decide(listOf(
            NIHitCandidate("map", overlay = false, interactive = true, excluded = false),
        ))
        assertEquals(NIHitDecision("island", "map", "interactive_island"), decision)
    }

    @Test
    fun `web exclusion retains web ownership`() {
        val decision = NIHitRouting.decide(listOf(
            NIHitCandidate("map", overlay = false, interactive = true, excluded = true),
        ))
        assertEquals(NIHitDecision("web", reason = "web_exclusion"), decision)
    }

    @Test
    fun `overlay retains web ownership and occludes lower islands`() {
        val decision = NIHitRouting.decide(listOf(
            NIHitCandidate("glass", overlay = true, interactive = false, excluded = false),
            NIHitCandidate("map", overlay = false, interactive = true, excluded = false),
        ))
        assertEquals(NIHitDecision("web", reason = "overlay_occlusion"), decision)
    }

    @Test
    fun `web sheet exclusion prevents native touch observation`() {
        assertEquals(false, NIObserverRouting.shouldObserve(pointIsInHost = true, excludedByWeb = true))
    }

    @Test
    fun `observer still receives a page touch in its visible region`() {
        assertEquals(true, NIObserverRouting.shouldObserve(pointIsInHost = true, excludedByWeb = false))
        assertEquals(false, NIObserverRouting.shouldObserve(pointIsInHost = false, excludedByWeb = false))
    }
}
