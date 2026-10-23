package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NIIslandLifecycleStateTest {
    @Test
    fun `component type cannot change`() {
        val state = NIIslandLifecycleState<String>()
        assertEquals(
            NITypeRegistration.REGISTERED,
            state.registerType("one", "acme.map"),
        )
        assertEquals(
            NITypeRegistration.MATCHED,
            state.registerType("one", "acme.map"),
        )
        assertEquals(
            NITypeRegistration.TYPE_MISMATCH,
            state.registerType("one", "acme.camera"),
        )
    }

    @Test
    fun `commands buffer and drain in order`() {
        val state = NIIslandLifecycleState<String>()
        state.buffer("one", "create", "first")
        state.buffer("one", "update", "second")
        assertEquals(
            listOf(
                NIPendingCommand("create", "first"),
                NIPendingCommand("update", "second"),
            ),
            state.drain("one"),
        )
        assertEquals(emptyList<NIPendingCommand<String>>(), state.drain("one"))
    }

    @Test
    fun `reset clears page state`() {
        val state = NIIslandLifecycleState<String>()
        state.registerType("one", "acme.map")
        state.buffer("one", "create", "first")
        state.markErrored("one")
        state.reset()
        assertEquals(null, state.type("one"))
        assertFalse(state.isErrored("one"))
    }

    @Test
    fun `retain clears state for components no longer in layout`() {
        val state = NIIslandLifecycleState<String>()
        state.registerType("keep", "acme.map")
        state.registerType("remove", "acme.map")
        state.buffer("remove", "create", "pending")
        state.markErrored("remove")
        state.retain(setOf("keep"))
        assertEquals("acme.map", state.type("keep"))
        assertEquals(null, state.type("remove"))
        assertEquals(emptyList<NIPendingCommand<String>>(), state.drain("remove"))
        assertFalse(state.isErrored("remove"))
    }

    @Test
    fun `a create for the instance native keeps updates it and another instance recreates it`() {
        val state = NIIslandLifecycleState<String>()
        assertEquals(NICreation.CREATE, state.create("one", 1))
        assertEquals(NICreation.UPDATE, state.create("one", 1))
        assertEquals(1, state.instance("one"))
        assertEquals(NICreation.RECREATE, state.create("one", 2))
        assertEquals(2, state.instance("one"))
    }

    @Test
    fun `an instance is forgotten with the view`() {
        val state = NIIslandLifecycleState<String>()
        state.registerType("dropped", "acme.map")
        state.registerType("kept", "acme.map")
        state.create("dropped", 1)
        state.create("kept", 1)
        state.retain(setOf("kept"))
        assertEquals(null, state.instance("dropped"))
        assertEquals(NICreation.CREATE, state.create("dropped", 1))
        state.markErrored("kept")
        assertEquals(null, state.instance("kept"))
        state.create("kept", 3)
        state.reset()
        assertEquals(null, state.instance("kept"))
    }

    @Test
    fun `a buffered create keeps its instance`() {
        val state = NIIslandLifecycleState<String>()
        state.buffer("one", "create", "first", instance = 4)
        assertEquals(listOf(NIPendingCommand("create", "first", 4)), state.drain("one"))
    }
}
