package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIScreenProjectionTest {
    @Test
    fun `a motion's scale multiplies the island's matrix, and touches follow the shape it draws`() {
        val press = NIMotion(
            listOf(
                NIMotionAnimation(
                    channel = NIMotionChannel.SCALE,
                    keyframes = listOf(
                        NIMotionKeyframe(0.0, doubleArrayOf(1.0, 1.0), NIEasing.Linear),
                        NIMotionKeyframe(1.0, doubleArrayOf(0.5, 0.5), NIEasing.Linear),
                    ),
                    easing = NIEasing.Linear,
                    delay = 0.0,
                    duration = 400.0,
                    iterations = 1.0,
                    iterationStart = 0.0,
                    direction = "normal",
                    startTime = 1000.0,
                    playbackRate = 1.0,
                    sampledTime = 0.0,
                ),
            ),
        )
        // An 80 x 40 island skewed by half its height across the 100 x 40 box it covers.
        val skewed = IslandComponent(
            id = "skewed",
            type = "fixture",
            rect = IslandRect(10f, 20f, 100f, 40f, NICornerRadii.SQUARE),
            interactive = true,
            active = true,
            motionPath = listOf("press"),
            motionOrigins = listOf(0f to 0f),
            transform = NITransform(80f, 40f, NIAffine(1f, 0f, 0.5f, 1f)),
        )

        val drawn = projection(scale = 2f, motions = mapOf("press" to press), time = 1200.0).drawn(skewed, skewed.rect!!)

        assertEquals(NIViewRect(20f, 40f, 170f, 100f, NICornerRadii.SQUARE), drawn.box)
        assertEquals(NIAffine(1.5f, 0f, 0.75f, 1.5f), drawn.matrix)
        assertTrue(drawn.covers(139f, 41.5f))
        assertFalse(drawn.covers(21f, 99f))
    }

    @Test
    fun `a sticky island sticks in a scaled scroller that moves its content by the offset drawn`() {
        val scrollers = NIInnerScrollState()
        val pane = NIScrollContainer(
            id = "pane",
            rect = IslandRect(0f, 100f, 200f, 100f, NICornerRadii.SQUARE),
            contentWidth = 400f,
            contentHeight = 800f,
            offsetX = 0f,
            offsetY = 40f,
            linear = NIAffine.scale(0.5f, 0.5f),
        )
        val header = IslandComponent(
            id = "header",
            type = "fixture",
            rect = IslandRect(10f, 150f, 50f, 20f, NICornerRadii.SQUARE),
            interactive = true,
            active = true,
            scrollPath = listOf("pane"),
            plane = NIHostPlane.OVERLAY,
            sticky = NISticky(
                scroller = "pane",
                natural = IslandRect(10f, 150f, 50f, 20f, NICornerRadii.SQUARE),
                bounds = IslandRect(0f, 100f, 200f, 400f, NICornerRadii.SQUARE),
                top = 0f,
            ),
        )
        fun top(offsetY: Float): Float {
            scrollers.replaceTopology(listOf(pane.copy(offsetY = offsetY)))
            return projection(scrollers = scrollers).drawn(header, header.rect!!).box.top
        }

        assertEquals(130f, top(40f))
        assertEquals(100f, top(120f))
        // Its own height is twice the box it covers.
        assertEquals(600f, pane.scrollRangeY)
    }

    private fun projection(
        scale: Float = 1f,
        motions: Map<String, NIMotion> = emptyMap(),
        time: Double? = null,
        scrollers: NIInnerScrollState = NIInnerScrollState(),
    ) = NIScreenProjection(scale, 0f, 0f, 400f, 800f, scrollers, motions, time)
}
