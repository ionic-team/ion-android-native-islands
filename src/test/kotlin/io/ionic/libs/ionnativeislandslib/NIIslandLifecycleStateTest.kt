package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NIIslandLifecycleStateTest {
    @Test fun identityCannotChangeType() {
        val state = NIIslandLifecycleState<String>()
        assertTrue(state.registerType("island-1", "map"))
        assertTrue(state.registerType("island-1", "map"))
        assertFalse(state.registerType("island-1", "camera"))
        assertEquals("map", state.type("island-1"))
    }

    @Test fun bufferedCommandsDrainExactlyOnceInOrder() {
        val state = NIIslandLifecycleState<Int>()
        state.buffer("island-1", "create", 1)
        state.buffer("island-1", "setTheme", 2)
        assertEquals(
            listOf(NIPendingCommandK("create", 1), NIPendingCommandK("setTheme", 2)),
            state.drain("island-1"),
        )
        assertTrue(state.drain("island-1").isEmpty())
    }

    @Test fun mountErrorDropsPendingAndDeduplicatesReports() {
        val state = NIIslandLifecycleState<String>()
        state.buffer("island-1", "create", "payload")
        assertTrue(state.markErrored("island-1"))
        assertFalse(state.markErrored("island-1"))
        assertTrue(state.isErrored("island-1"))
        assertTrue(state.drain("island-1").isEmpty())
    }

    @Test fun resetKeepsOnlyPersistentIdentityAndDropsPageLocalState() {
        val state = NIIslandLifecycleState<String>()
        state.registerType("persistent", "godot")
        state.registerType("ordinary", "map")
        state.buffer("persistent", "create", "old-page")
        state.markErrored("ordinary")
        state.reset(keeping = setOf("persistent"))
        assertEquals("godot", state.type("persistent"))
        assertNull(state.type("ordinary"))
        assertTrue(state.drain("persistent").isEmpty())
        assertFalse(state.isErrored("ordinary"))
        assertTrue(state.isAwaitingAdoption("persistent"))
        assertTrue(state.consumeAdoption("persistent"))
        assertFalse(state.consumeAdoption("persistent"))
    }

    @Test fun removingIdentityDropsEveryAssociatedState() {
        val state = NIIslandLifecycleState<String>()
        state.registerType("island-1", "map")
        state.buffer("island-1", "create", "payload")
        state.markAwaitingAdoption("island-1")
        state.removeType("island-1")
        assertNull(state.type("island-1"))
        assertTrue(state.drain("island-1").isEmpty())
        assertFalse(state.isAwaitingAdoption("island-1"))
    }
}
