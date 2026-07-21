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
    fun `tracked component types have an explicit bound`() {
        val state = NIIslandLifecycleState<String>()
        repeat(NIIslandLifecycleState.MAX_TRACKED_TYPES) { index ->
            assertEquals(
                NITypeRegistration.REGISTERED,
                state.registerType("island-$index", "acme.map"),
            )
        }
        assertEquals(
            NITypeRegistration.CAPACITY_EXCEEDED,
            state.registerType("overflow", "acme.map"),
        )
        assertEquals(null, state.type("overflow"))
    }

    @Test
    fun `pending component id overflow is reported without retaining the command`() {
        val state = NIIslandLifecycleState<String>()
        repeat(NIIslandLifecycleState.MAX_PENDING_IDS) { index ->
            assertEquals(
                NIBufferResult.BUFFERED,
                state.buffer("island-$index", "create", "payload"),
            )
        }
        assertEquals(
            NIBufferResult.PENDING_ID_LIMIT_EXCEEDED,
            state.buffer("overflow", "create", "payload"),
        )
        assertEquals(emptyList<NIPendingCommand<String>>(), state.drain("overflow"))
    }

    @Test
    fun `pending command overflow is reported and preserves the bounded queue`() {
        val state = NIIslandLifecycleState<String>()
        repeat(NIIslandLifecycleState.MAX_PENDING_PER_ID) { index ->
            assertEquals(
                NIBufferResult.BUFFERED,
                state.buffer("one", "update", "payload-$index"),
            )
        }
        assertEquals(
            NIBufferResult.PENDING_COMMAND_LIMIT_EXCEEDED,
            state.buffer("one", "update", "overflow"),
        )
        assertEquals(
            NIIslandLifecycleState.MAX_PENDING_PER_ID,
            state.drain("one").size,
        )
    }
}
