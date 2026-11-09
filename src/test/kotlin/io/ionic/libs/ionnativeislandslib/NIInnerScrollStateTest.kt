package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NIInnerScrollStateTest {
    private val viewport = IslandRect(10f, 20f, 200f, 300f, NICornerRadii(12f))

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
            state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), listOf("screen")).y,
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
        ).mapValues { (id, path) -> IslandComponent(id, "card", rect, interactive = false, active = true, scrollPath = path) }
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
            state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), listOf("screen")).y,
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
            state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), listOf("screen")).y,
        )
    }

    @Test
    fun `a projected step stays inside the scroll range`() {
        val state = state()
        assertEquals(setOf<String>(), state.step(listOf(NIScrollOffset("screen", -30f, -50f))))
        assertEquals(
            300f,
            state.translate(IslandRect(0f, 300f, 10f, 10f, NICornerRadii(0f)), listOf("screen")).y,
        )
        assertEquals(setOf("screen"), state.step(listOf(NIScrollOffset("screen", 0f, 2000f))))
        assertEquals(
            -600f,
            state.translate(IslandRect(0f, 300f, 10f, 10f, NICornerRadii(0f)), listOf("screen")).y,
        )
    }

    @Test
    fun `only a report that applies is carried on`() {
        val state = state()
        val followed = ArrayList<List<NIScrollOffset>>()
        val follow = { offsets: List<NIScrollOffset> ->
            followed.add(offsets)
            offsets.map { it.copy(y = it.y + 5f) }
        }
        state.apply(8, listOf(NIScrollOffset("screen", 0f, 300f)), follow)
        assertEquals(NIScrollOffsetResult.Stale, state.apply(8, listOf(NIScrollOffset("screen", 0f, 100f)), follow))

        assertEquals(listOf(listOf(NIScrollOffset("screen", 0f, 300f))), followed)
        assertEquals(195f, state.translate(IslandRect(0f, 500f, 10f, 10f, NICornerRadii(0f)), listOf("screen")).y)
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
    fun `a layout baseline refuses samples captured at or before it and no baseline keeps the order`() {
        val state = NIInnerScrollState()
        val container = NIScrollContainer(
            id = "screen",
            rect = viewport,
            contentWidth = 200f,
            contentHeight = 1200f,
            offsetX = 0f,
            offsetY = 100f,
        )
        state.replaceTopology(listOf(container), baselineSequence = 7L)

        assertEquals(NIScrollOffsetResult.Stale, state.apply(7, listOf(NIScrollOffset("screen", 0f, 999f))))
        assertEquals(NIScrollOffsetResult.Stale, state.apply(6, listOf(NIScrollOffset("screen", 0f, 999f))))
        assertEquals(
            IslandRect(40f, 420f, 100f, 60f, NICornerRadii(8f)),
            state.translate(IslandRect(40f, 520f, 100f, 60f, NICornerRadii(8f)), listOf("screen")),
        )
        assertEquals(NIScrollOffsetResult.Applied, state.apply(8, listOf(NIScrollOffset("screen", 0f, 160f))))
        assertEquals(
            IslandRect(40f, 360f, 100f, 60f, NICornerRadii(8f)),
            state.translate(IslandRect(40f, 520f, 100f, 60f, NICornerRadii(8f)), listOf("screen")),
        )

        state.replaceTopology(listOf(container))
        assertEquals(NIScrollOffsetResult.Stale, state.apply(8, listOf(NIScrollOffset("screen", 0f, 70f))))
    }

    @Test
    fun aReportAgainstAnEarlierLayoutMovesTheScrollersItShares() {
        val reported = listOf(NIScrollOffset("shared", 0f, 120f), NIScrollOffset("gone", 0f, 40f))
        assertEquals(reported, offsetsForLayout(reported, 7, 7) { true })
        assertEquals(null, offsetsForLayout(reported, 8, 7) { true })
        assertEquals(listOf(reported[0]), offsetsForLayout(reported, 5, 7) { it == "shared" })
        assertEquals(emptyList<NIScrollOffset>(), offsetsForLayout(reported, 5, 7) { false })
    }
}
