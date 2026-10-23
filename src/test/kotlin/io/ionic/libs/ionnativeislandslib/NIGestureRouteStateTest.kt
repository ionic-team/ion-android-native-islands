package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NIGestureRouteStateTest {
    @Test fun laterPointersAndMovesStayWithDownOwner() {
        val state = NIGestureRouteState<String>()

        assertEquals("map", state.route(NIGestureRouteState.Action.DOWN, "map").target)
        assertEquals("map", state.route(NIGestureRouteState.Action.POINTER_DOWN, "web").target)
        assertEquals("map", state.route(NIGestureRouteState.Action.MOVE, "web").target)
        assertEquals("map", state.route(NIGestureRouteState.Action.POINTER_UP, "web").target)
        assertEquals("map", state.current)
    }

    @Test fun upIsDeliveredToOwnerBeforeLatchClears() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")

        assertEquals("map", state.route(NIGestureRouteState.Action.UP).target)
        assertNull(state.current)
    }

    @Test fun cancelIsDeliveredToOwnerBeforeLatchClears() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")

        assertEquals("map", state.route(NIGestureRouteState.Action.CANCEL).target)
        assertNull(state.current)
    }

    @Test fun newDownCanChooseAReplacementOwner() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")
        state.route(NIGestureRouteState.Action.CANCEL)

        assertEquals("web", state.route(NIGestureRouteState.Action.DOWN, "web").target)
        assertEquals("web", state.current)
    }

    @Test fun detachedOwnerIsSwallowedUntilGestureEnds() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")

        assertEquals(true, state.detach("map"))
        assertEquals(true, state.route(NIGestureRouteState.Action.MOVE).consume)
        assertEquals(true, state.route(NIGestureRouteState.Action.UP).consume)
        assertEquals(false, state.route(NIGestureRouteState.Action.MOVE).consume)
    }

    @Test fun handOffMovesTheRestOfTheGestureToTheNewOwner() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "button")

        state.handOff("web")
        assertEquals("web", state.route(NIGestureRouteState.Action.MOVE).target)
        assertEquals("web", state.route(NIGestureRouteState.Action.UP).target)
        assertNull(state.current)
    }
}
