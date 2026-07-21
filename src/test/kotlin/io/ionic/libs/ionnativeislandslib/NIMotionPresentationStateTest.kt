package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIMotionPresentationStateTest {
    @Test
    fun `hide tracks independent containers without duplicating transitions`() {
        val state = NIMotionPresentationState()

        assertEquals(setOf("feed"), state.hide(listOf("feed")))
        assertTrue(state.isHiddenAny(listOf("feed")))
        assertEquals(emptySet<String>(), state.hide(listOf("feed")))
        assertEquals(setOf("sheet"), state.hide(listOf("feed", "sheet")))
        assertTrue(state.isHiddenAny(listOf("sheet")))
    }

    @Test
    fun `clear restores every hidden container`() {
        val state = NIMotionPresentationState()
        state.hide(listOf("feed", "sheet"))

        assertEquals(setOf("feed", "sheet"), state.clear())
        assertFalse(state.isHiddenAny(listOf("feed", "sheet")))
    }

    @Test
    fun `dependency sets detect motion in any related container`() {
        val state = NIMotionPresentationState()
        state.hide(listOf("inner"))

        assertTrue(state.isHiddenAny(setOf("outer", "inner")))
        assertFalse(state.isHiddenAny(setOf("sidebar")))
    }
}
