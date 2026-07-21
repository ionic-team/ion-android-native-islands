package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NIInnerScrollStateTest {
    private val viewport = IslandRect(10f, 20f, 200f, 300f, 12f)

    @Test
    fun `actual offset translates content relative to layout offset`() {
        val state = NIInnerScrollState()
        state.replaceTopology(
            listOf(
                NIScrollContainer(
                    id = "screen",
                    rect = viewport,
                    contentWidth = 200f,
                    contentHeight = 1200f,
                    offsetX = 0f,
                    offsetY = 100f,
                ),
            ),
        )

        assertEquals(
            IslandRect(40f, 420f, 100f, 60f, 8f),
            state.translate(
                IslandRect(40f, 520f, 100f, 60f, 8f),
                "screen",
            ),
        )
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(1, listOf(NIScrollOffset("screen", 0f, 160f))),
        )
        assertEquals(
            IslandRect(40f, 360f, 100f, 60f, 8f),
            state.translate(
                IslandRect(40f, 520f, 100f, 60f, 8f),
                "screen",
            ),
        )
    }

    @Test
    fun `stale sequence cannot overwrite a newer offset`() {
        val state = state()
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(8, listOf(NIScrollOffset("screen", 0f, 300f))),
        )
        assertEquals(
            NIScrollOffsetResult.Stale,
            state.apply(7, listOf(NIScrollOffset("screen", 0f, 100f))),
        )

        assertEquals(
            200f,
            state.translate(IslandRect(0f, 500f, 10f, 10f, 0f), "screen").y,
        )
    }

    @Test
    fun `signed transient offsets preserve the normalized physical convention`() {
        val state = state()
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(1, listOf(NIScrollOffset("screen", -40f, -25f))),
        )
        assertEquals(
            IslandRect(140f, 225f, 10f, 10f, 0f),
            state.translate(
                IslandRect(100f, 200f, 10f, 10f, 0f),
                "screen",
            ),
        )
    }

    @Test
    fun `nested paths subtract every container offset`() {
        val state = NIInnerScrollState()
        state.replaceTopology(
            listOf(
                NIScrollContainer(
                    id = "outer",
                    rect = IslandRect(0f, 0f, 400f, 700f, 0f),
                    contentWidth = 400f,
                    contentHeight = 1400f,
                    offsetX = 10f,
                    offsetY = 100f,
                ),
                NIScrollContainer(
                    id = "inner",
                    rect = IslandRect(20f, 420f, 300f, 240f, 12f),
                    contentWidth = 800f,
                    contentHeight = 900f,
                    offsetX = 25f,
                    offsetY = 40f,
                    scrollPath = listOf("outer"),
                ),
            ),
        )

        assertEquals(
            IslandRect(65f, 660f, 80f, 60f, 8f),
            state.translate(
                IslandRect(100f, 800f, 80f, 60f, 8f),
                listOf("outer", "inner"),
            ),
        )
        assertEquals(
            listOf(
                IslandRect(0f, 0f, 400f, 700f, 0f),
                IslandRect(10f, 320f, 300f, 240f, 12f),
            ),
            state.scrollports(listOf("outer", "inner")).map(NIScrollContainer::rect),
        )
    }

    @Test
    fun `settled state follows the latest accepted sequence`() {
        val state = state()
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(1, emptyList(), settled = false),
        )
        assertEquals(false, state.isSettled)
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(2, emptyList(), settled = true),
        )
        assertEquals(true, state.isSettled)
        assertEquals(
            NIScrollOffsetResult.Stale,
            state.apply(1, emptyList(), settled = false),
        )
        assertEquals(true, state.isSettled)
    }

    @Test
    fun `offset update is atomic when an id or safe bound is invalid`() {
        val state = state()
        val unknown = state.apply(
            1,
            listOf(
                NIScrollOffset("screen", 0f, 200f),
                NIScrollOffset("missing", 0f, 0f),
            ),
        )
        assertTrue(unknown is NIScrollOffsetResult.Invalid)
        assertEquals(
            500f,
            state.translate(IslandRect(0f, 500f, 10f, 10f, 0f), "screen").y,
        )

        val outOfBounds = state.apply(
            2,
            listOf(
                NIScrollOffset(
                    "screen",
                    0f,
                    NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX.toFloat() + 2f,
                ),
            ),
        )
        assertTrue(outOfBounds is NIScrollOffsetResult.Invalid)
        assertEquals(
            500f,
            state.translate(IslandRect(0f, 500f, 10f, 10f, 0f), "screen").y,
        )
    }

    private fun state(): NIInnerScrollState =
        NIInnerScrollState().apply {
            replaceTopology(
                listOf(
                    NIScrollContainer(
                        id = "screen",
                        rect = viewport,
                        contentWidth = 200f,
                        contentHeight = 1200f,
                        offsetX = 0f,
                        offsetY = 0f,
                    ),
                ),
            )
        }
}
