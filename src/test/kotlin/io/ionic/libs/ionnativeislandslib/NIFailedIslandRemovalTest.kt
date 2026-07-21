package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIFailedIslandRemovalTest {
    @Test
    fun `failed value is removed and cleanup is invoked exactly once`() {
        val failed = Any()
        val values = hashMapOf("one" to failed)
        var removedViews = 0
        var destroys = 0

        assertTrue(
            NIFailedIslandRemoval.remove(
                values,
                "one",
                failed,
                beforeDestroy = { removedViews++ },
                destroy = { destroys++ },
            ),
        )
        assertFalse(
            NIFailedIslandRemoval.remove(
                values,
                "one",
                failed,
                beforeDestroy = { removedViews++ },
                destroy = { destroys++ },
            ),
        )

        assertEquals(emptyMap<String, Any>(), values)
        assertEquals(1, removedViews)
        assertEquals(1, destroys)
    }

    @Test
    fun `destroy is still attempted once when view cleanup throws`() {
        val failed = Any()
        val values = hashMapOf("one" to failed)
        var destroys = 0

        assertTrue(
            NIFailedIslandRemoval.remove(
                values,
                "one",
                failed,
                beforeDestroy = { throw IllegalStateException("view cleanup") },
                destroy = { destroys++ },
            ),
        )

        assertEquals(1, destroys)
        assertEquals(emptyMap<String, Any>(), values)
    }
}
