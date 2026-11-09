package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NIGestureRouteStateTest {
    @Test fun laterPointersAndMovesStayWithDownOwner() {
        val state = NIGestureRouteState<String>()

        assertEquals("map", state.route(NIGestureRouteState.Action.DOWN, "map").target)
        assertEquals("map", state.route(NIGestureRouteState.Action.POINTER_DOWN, "web").target)
        assertEquals("map", state.route(NIGestureRouteState.Action.MOVE, "web").target)
        assertEquals("map", state.route(NIGestureRouteState.Action.POINTER_UP, "web").target)
    }

    @Test fun upAndCancelReachTheOwnerBeforeTheLatchClears() {
        for (end in listOf(NIGestureRouteState.Action.UP, NIGestureRouteState.Action.CANCEL)) {
            val state = NIGestureRouteState<String>()
            state.route(NIGestureRouteState.Action.DOWN, "map")

            assertEquals("map", state.route(end).target)
            assertNull(state.route(NIGestureRouteState.Action.MOVE).target)
        }
    }

    @Test fun detachedOwnerIsSwallowedUntilGestureEnds() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")

        assertTrue(state.detach("map"))
        assertTrue(state.route(NIGestureRouteState.Action.MOVE).consume)
        assertTrue(state.route(NIGestureRouteState.Action.UP).consume)
        assertFalse(state.route(NIGestureRouteState.Action.MOVE).consume)
    }

    @Test fun handOffMovesTheRestOfTheGestureToTheNewOwner() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "button")

        state.handOff("web")
        assertEquals("web", state.route(NIGestureRouteState.Action.MOVE).target)
        assertEquals("web", state.route(NIGestureRouteState.Action.UP).target)
    }
}
