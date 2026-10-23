package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NIInnerScrollStateTest {
    private val viewport = IslandRect(10f, 20f, 200f, 300f, NICornerRadii(12f))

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
            IslandRect(40f, 420f, 100f, 60f, NICornerRadii(8f)),
            state.translate(
                IslandRect(40f, 520f, 100f, 60f, NICornerRadii(8f)),
                "screen",
            ),
        )
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(1, listOf(NIScrollOffset("screen", 0f, 160f))),
        )
        assertEquals(
            IslandRect(40f, 360f, 100f, 60f, NICornerRadii(8f)),
            state.translate(
                IslandRect(40f, 520f, 100f, 60f, NICornerRadii(8f)),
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
            state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), "screen").y,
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
            IslandRect(140f, 225f, 10f, 10f, NICornerRadii(0f)),
            state.translate(
                IslandRect(100f, 200f, 10f, 10f, NICornerRadii(0f)),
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
                    rect = IslandRect(0f, 0f, 400f, 700f, NICornerRadii(0f)),
                    contentWidth = 400f,
                    contentHeight = 1400f,
                    offsetX = 10f,
                    offsetY = 100f,
                ),
                NIScrollContainer(
                    id = "inner",
                    rect = IslandRect(20f, 420f, 300f, 240f, NICornerRadii(12f)),
                    contentWidth = 800f,
                    contentHeight = 900f,
                    offsetX = 25f,
                    offsetY = 40f,
                    scrollPath = listOf("outer"),
                ),
            ),
        )

        assertEquals(
            IslandRect(65f, 660f, 80f, 60f, NICornerRadii(8f)),
            state.translate(
                IslandRect(100f, 800f, 80f, 60f, NICornerRadii(8f)),
                listOf("outer", "inner"),
            ),
        )
        assertEquals(
            listOf(
                IslandRect(0f, 0f, 400f, 700f, NICornerRadii(0f)),
                IslandRect(10f, 320f, 300f, 240f, NICornerRadii(12f)),
            ),
            state.scrollports(listOf("outer", "inner")).map(NIScrollContainer::rect),
        )
    }

    @Test
    fun `offset updates select only islands projected through changed scrollports`() {
        val rect = IslandRect(0f, 0f, 20f, 20f, NICornerRadii(0f))
        val componentPaths = mapOf(
            "direct" to listOf("outer"),
            "nested" to listOf("inner"),
            "unaffected" to listOf("other"),
            "cutout" to emptyList(),
            "tint" to emptyList(),
            "sticky" to emptyList(),
        )
        val cutouts = mapOf(
            "cutout" to listOf(NIRegion(rect, listOf("inner"), NICoordinateSpace.DOCUMENT)),
        )
        val tints = mapOf(
            "tint" to listOf(NIRegion(rect, listOf("other"), NICoordinateSpace.DOCUMENT)),
            "sticky" to listOf(
                NIRegion(
                    rect,
                    emptyList(),
                    NICoordinateSpace.DOCUMENT,
                    sticky = NISticky("inner", rect, rect),
                ),
            ),
        )
        val parentPaths = mapOf(
            "inner" to listOf("outer"),
            "outer" to emptyList(),
            "other" to emptyList(),
        )

        assertEquals(
            setOf("direct", "nested", "cutout", "sticky"),
            islandsAffectedByScrollOffsets(setOf("outer"), componentPaths, cutouts, tints) { parentPaths[it] },
        )
        assertEquals(
            setOf("unaffected", "tint"),
            islandsAffectedByScrollOffsets(setOf("other"), componentPaths, cutouts, tints) { parentPaths[it] },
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
            state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), "screen").y,
        )

        val outOfBounds = state.apply(
            2,
            listOf(
                NIScrollOffset(
                    "screen",
                    0f,
                    Float.NaN,
                ),
            ),
        )
        assertTrue(outOfBounds is NIScrollOffsetResult.Invalid)
        assertEquals(
            500f,
            state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), "screen").y,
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

    @Test
    fun `a layout baseline refuses a sample captured at or before it`() {
        val state = NIInnerScrollState()
        val topology = listOf(
            NIScrollContainer(
                id = "screen",
                rect = viewport,
                contentWidth = 200f,
                contentHeight = 1200f,
                offsetX = 0f,
                offsetY = 100f,
            ),
        )
        state.replaceTopology(topology, baselineSequence = 7L)

        assertEquals(
            NIScrollOffsetResult.Stale,
            state.apply(7, listOf(NIScrollOffset("screen", 0f, 999f))),
        )
        assertEquals(
            NIScrollOffsetResult.Stale,
            state.apply(6, listOf(NIScrollOffset("screen", 0f, 999f))),
        )
        assertEquals(
            IslandRect(40f, 420f, 100f, 60f, NICornerRadii(8f)),
            state.translate(IslandRect(40f, 520f, 100f, 60f, NICornerRadii(8f)), "screen"),
        )
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(8, listOf(NIScrollOffset("screen", 0f, 160f))),
        )
        assertEquals(
            IslandRect(40f, 360f, 100f, 60f, NICornerRadii(8f)),
            state.translate(IslandRect(40f, 520f, 100f, 60f, NICornerRadii(8f)), "screen"),
        )
    }

    @Test
    fun `a topology install without a baseline leaves ordering untouched`() {
        val state = NIInnerScrollState()
        val container = NIScrollContainer(
            id = "screen",
            rect = viewport,
            contentWidth = 200f,
            contentHeight = 1200f,
            offsetX = 0f,
            offsetY = 0f,
        )
        state.replaceTopology(listOf(container), baselineSequence = 5L)
        assertEquals(
            NIScrollOffsetResult.Applied,
            state.apply(9, listOf(NIScrollOffset("screen", 0f, 40f))),
        )

        state.replaceTopology(listOf(container))
        assertEquals(
            NIScrollOffsetResult.Stale,
            state.apply(9, listOf(NIScrollOffset("screen", 0f, 70f))),
        )
    }

    @Test
    fun `a scrollport keeps the origin the web side gave it`() {
        val pinned = NIScrollContainer(
            id = "pinned",
            rect = IslandRect(0f, 100f, 200f, 50f, NICornerRadii(0f)),
            contentWidth = 200f,
            contentHeight = 400f,
            offsetX = 0f,
            offsetY = 0f,
            coordinateSpace = NICoordinateSpace.VIEWPORT,
        )

        assertEquals(NICoordinateSpace.VIEWPORT, pinned.coordinateSpace)
        assertEquals(NICoordinateSpace.DOCUMENT, pinned.copy(coordinateSpace = NICoordinateSpace.DOCUMENT).coordinateSpace)
        assertEquals(
            NICoordinateSpace.DOCUMENT,
            NIScrollContainer(
                id = "unspecified",
                rect = IslandRect(0f, 0f, 1f, 1f, NICornerRadii(0f)),
                contentWidth = 1f,
                contentHeight = 1f,
                offsetX = 0f,
                offsetY = 0f,
            ).coordinateSpace,
        )
    }
}
