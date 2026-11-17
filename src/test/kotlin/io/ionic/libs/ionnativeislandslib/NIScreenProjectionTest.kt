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
            transform = NITransform(80f, 40f, NIPlaneMap(1f, 0f, 0.5f, 1f)),
        )

        val drawn = projection(scale = 2f, motions = mapOf("press" to press), time = 1200.0).drawn(skewed, skewed.rect!!)

        assertEquals(NIViewRect(20f, 40f, 170f, 100f, NICornerRadii.SQUARE), drawn.box)
        assertEquals(NIPlaneMap(1.5f, 0f, 0.75f, 1.5f), drawn.matrix)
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
            linear = NIPlaneMap.scale(0.5f, 0.5f),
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

    @Test
    fun `an island in perspective is drawn and touched through its homography`() {
        // What the web sends for a 200 x 100 card turned 60deg about y under an 800px perspective.
        val card = IslandComponent(
            id = "card",
            type = "fixture",
            rect = IslandRect(143.93f, 143.93f, 101.19f, 112.14f, NICornerRadii.SQUARE),
            interactive = true,
            active = true,
            transform = NITransform(200f, 100f, NIPlaneMap(0.6288f, 0.0681f, 0f, 1.1214f, 0f, 0f, 0.00121395f, 0f)),
        )
        val drawn = projection().drawn(card, card.rect!!)
        val corners = listOf(0f to 0f, 200f to 0f, 0f to 100f, 200f to 100f).map { (x, y) ->
            drawn.matrix.mapX(x, y) to drawn.matrix.mapY(x, y)
        }
        val expected = listOf(0f to 0f, 101.19f to 10.95f, 0f to 112.14f, 101.19f to 101.19f)
        for ((corner, want) in corners.zip(expected)) {
            assertEquals(want.first, corner.first, 0.05f)
            assertEquals(want.second, corner.second, 0.05f)
        }
        assertTrue(drawn.covers(143.93f + 5f, 143.93f + 56f))
        assertFalse("outside the far edge's slant", drawn.covers(143.93f + 98f, 143.93f + 3f))
        val inverse = requireNotNull(drawn.matrix.inverted())
        val x = drawn.matrix.mapX(150f, 40f)
        val y = drawn.matrix.mapY(150f, 40f)
        assertEquals(150f, inverse.mapX(x, y), 0.01f)
        assertEquals(40f, inverse.mapY(x, y), 0.01f)
    }

    @Test
    fun `a scroller in a sticky bar moves with the bar, and so do its scrollport and what it holds`() {
        val scrollers = NIInnerScrollState()
        val chips = NIScrollContainer(
            id = "chips",
            rect = IslandRect(0f, 300f, 400f, 80f, NICornerRadii.SQUARE),
            contentWidth = 800f,
            contentHeight = 80f,
            offsetX = 0f,
            offsetY = 0f,
            sticky = NISticky(
                scroller = null,
                natural = IslandRect(0f, 300f, 400f, 80f, NICornerRadii.SQUARE),
                bounds = IslandRect(0f, 0f, 400f, 3000f, NICornerRadii.SQUARE),
                top = 0f,
            ),
        )
        scrollers.replaceTopology(listOf(chips))
        val chip = IslandComponent(
            id = "chip",
            type = "fixture",
            rect = IslandRect(20f, 310f, 100f, 60f, NICornerRadii.SQUARE),
            interactive = true,
            active = true,
            scrollPath = listOf("chips"),
        )

        // Scrolled 500 down the document, the bar has stuck to the top of the screen.
        val scrolled = projection(scrollers = scrollers, documentY = 500f)

        assertEquals(10f, scrolled.drawn(chip, chip.rect!!).box.top)
        assertEquals(0f, scrolled.scrollports(listOf("chips")).single().top)
    }

    private fun projection(
        scale: Float = 1f,
        motions: Map<String, NIMotion> = emptyMap(),
        time: Double? = null,
        scrollers: NIInnerScrollState = NIInnerScrollState(),
        documentY: Float = 0f,
    ) = NIScreenProjection(scale, 0f, documentY, 400f, 800f, scrollers, motions, time)
}
