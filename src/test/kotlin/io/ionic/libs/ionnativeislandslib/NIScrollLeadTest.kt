package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIScrollLeadTest {
    private val period = 1000.0 / 60.0
    private val previous = HashMap<String, NIScrollSample>()

    private fun lead(y: Float, at: Double?, settled: Boolean = false, x: Float = 0f, id: String = "a") =
        leadScrollOffsets(listOf(NIScrollOffset(id, x, y)), at, settled, period, previous).single()

    @Test
    fun firstSampleIsExact() {
        assertEquals(120f, lead(120f, 1000.0).y, 0f)
    }

    @Test
    fun constantVelocityLeadsByOnePeriod() {
        lead(100f, 1000.0)
        val led = lead(116f, 1000.0 + period, x = 8f)
        assertEquals(132f, led.y, 0.01f)
        assertEquals(16f, led.x, 0.01f)
    }

    @Test
    fun settledSampleIsExact() {
        lead(100f, 1000.0)
        assertEquals(116f, lead(116f, 1000.0 + period, settled = true).y, 0f)
    }

    @Test
    fun gapOverFiftyMillisecondsIsExact() {
        lead(100f, 1000.0)
        assertEquals(900f, lead(900f, 1051.0).y, 0f)
    }

    @Test
    fun nonIncreasingTimestampIsExact() {
        lead(100f, 1000.0)
        assertEquals(110f, lead(110f, 1000.0).y, 0f)
    }

    @Test
    fun leadStopsAtZero() {
        lead(10f, 1000.0)
        assertEquals(0f, lead(4f, 1000.0 + period).y, 0f)
    }

    @Test
    fun settledSampleStillRecordsVelocityBase() {
        lead(100f, 1000.0)
        lead(116f, 1000.0 + period, settled = true)
        assertEquals(148f, lead(132f, 1000.0 + 2 * period).y, 0.01f)
    }

    @Test
    fun scrollersAreIndependent() {
        lead(100f, 1000.0, id = "a")
        assertEquals(50f, lead(50f, 1000.0 + period, id = "b").y, 0f)
    }

    @Test
    fun intermediateVsyncAdvancesBetweenSamplesAndStopsAtOneInterval() {
        val displayPeriod = 1000.0 / 120.0
        val sampleInterval = 1000.0 / 60.0
        val velocities = HashMap<String, NIScrollVelocity>()
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 100f)), 1000.0, false, displayPeriod, previous, velocities)
        val led = leadScrollOffsets(
            listOf(NIScrollOffset("a", 0f, 132f)),
            1000.0 + sampleInterval,
            false,
            displayPeriod,
            previous,
            velocities,
        ).single()
        assertEquals(148f, led.y, 0.01f)
        val vsync1 = 1_018_000_000L
        assertEquals(0, stepScrollOffsets(vsync1, velocities).size)

        val vsync2 = vsync1 + (displayPeriod * 1_000_000.0).toLong()
        val step2 = stepScrollOffsets(vsync2, velocities).single()
        assertEquals(164f, step2.y, 0.05f)

        val vsync3 = vsync1 + (2.0 * displayPeriod * 1_000_000.0).toLong() + 1_000L
        val step3 = stepScrollOffsets(vsync3, velocities).single()
        assertEquals(180f, step3.y, 0.05f)
        assertEquals(0, velocities.size)
    }

    @Test
    fun startingFromRestLeadsFirstFlingSample() {
        val displayPeriod = 1000.0 / 120.0
        val velocities = HashMap<String, NIScrollVelocity>()
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 215f)), 1000.0, true, displayPeriod, previous, velocities)
        val first = leadScrollOffsets(
            listOf(NIScrollOffset("a", 0f, 234f)),
            1300.0,
            false,
            displayPeriod,
            previous,
            velocities,
        ).single()
        assertEquals(244f, first.y, 0.05f)
        assertEquals(1, velocities.size)
    }

    @Test
    fun compressedCatchUpSampleUsesTwoSampleWindow() {
        val displayPeriod = 1000.0 / 120.0
        val velocities = HashMap<String, NIScrollVelocity>()
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 100f)), 1000.0, false, displayPeriod, previous, velocities)
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 200f)), 1050.0, false, displayPeriod, previous, velocities)
        val catchUp = leadScrollOffsets(
            listOf(NIScrollOffset("a", 0f, 206f)),
            1053.0,
            false,
            displayPeriod,
            previous,
            velocities,
        ).single()
        assertEquals(206f + 2f * displayPeriod.toFloat(), catchUp.y, 0.1f)
    }

    @Test
    fun settledSampleClearsActiveVelocity() {
        val velocities = HashMap<String, NIScrollVelocity>()
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 100f)), 1000.0, false, period, previous, velocities)
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 116f)), 1000.0 + period, false, period, previous, velocities)
        assertEquals(1, velocities.size)
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 116f)), 1000.0 + 2 * period, true, period, previous, velocities)
        assertEquals(0, velocities.size)
    }

    @Test
    fun duplicateGenerationAtSameTimestampKeepsLeadAndVelocity() {
        val velocities = HashMap<String, NIScrollVelocity>()
        leadScrollOffsets(listOf(NIScrollOffset("a", 0f, 100f)), 1000.0, false, period, previous, velocities)
        val first = leadScrollOffsets(
            listOf(NIScrollOffset("a", 0f, 116f)),
            1000.0 + period,
            false,
            period,
            previous,
            velocities,
        ).single()
        val second = leadScrollOffsets(
            listOf(NIScrollOffset("a", 0f, 116f)),
            1000.0 + period,
            false,
            period,
            previous,
            velocities,
        ).single()
        assertEquals(132f, first.y, 0.01f)
        assertEquals(132f, second.y, 0.01f)
        assertEquals(1, velocities.size)
    }
}
