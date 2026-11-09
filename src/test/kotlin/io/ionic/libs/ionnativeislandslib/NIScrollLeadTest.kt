package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIScrollLeadTest {
    private val motions = HashMap<String, NIScrollMotion>()

    private fun follow(y: Float, at: Double, now: Double, ends: Map<String, Pair<Float, Float>> = emptyMap(), settled: Boolean = false) =
        followScrollOffsets(listOf(NIScrollOffset("a", 0f, y)), at, settled, now, motions, ends).single().y

    @Test
    fun aSampleIsCarriedOnByItsAge() {
        follow(100f, 1000.0, 1000.0)
        assertEquals(140f, follow(120f, 1020.0, 1040.0), 0.01f)
        assertEquals(120f, follow(120f, 1040.0, 1060.0, settled = true), 0f)
    }

    @Test
    fun aSampleStaysInsideTheScrollRange() {
        val ends = mapOf("a" to Pair(0f, 130f))
        follow(100f, 1000.0, 1000.0, ends)
        assertEquals(130f, follow(120f, 1020.0, 1060.0, ends), 0f)
    }
}
