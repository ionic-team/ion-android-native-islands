package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NIGestureRouteStateTest {
    @Test fun laterPointersAndMovesStayWithDownOwner() {
        val state = NIGestureRouteState<String>()

        assertEquals("map", state.route(NIGestureRouteState.Action.DOWN, "map"))
        assertEquals("map", state.route(NIGestureRouteState.Action.POINTER_DOWN, "web"))
        assertEquals("map", state.route(NIGestureRouteState.Action.MOVE, "web"))
        assertEquals("map", state.route(NIGestureRouteState.Action.POINTER_UP, "web"))
        assertEquals("map", state.current)
    }

    @Test fun upIsDeliveredToOwnerBeforeLatchClears() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")

        assertEquals("map", state.route(NIGestureRouteState.Action.UP))
        assertNull(state.current)
    }

    @Test fun cancelIsDeliveredToOwnerBeforeLatchClears() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")

        assertEquals("map", state.route(NIGestureRouteState.Action.CANCEL))
        assertNull(state.current)
    }

    @Test fun newDownCanChooseAReplacementOwner() {
        val state = NIGestureRouteState<String>()
        state.route(NIGestureRouteState.Action.DOWN, "map")
        state.route(NIGestureRouteState.Action.CANCEL)

        assertEquals("web", state.route(NIGestureRouteState.Action.DOWN, "web"))
        assertEquals("web", state.current)
    }
}
