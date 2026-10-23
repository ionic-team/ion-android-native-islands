package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIRootScrollRouterTest {
    @Test
    fun `transparent rounded corner cannot own a drag`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(
            listOf(container("pane", 0f, IslandRect(0f, 0f, 100f, 100f, NICornerRadii(40f)))),
            0f,
        )

        assertEquals(null, router.ownerAt(1f, 1f))
        assertEquals("pane", router.ownerAt(50f, 50f))
    }

    @Test
    fun `root deltas move only the selected owner`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane-a", 80f), container("pane-b", 240f)), 5_000f)

        router.select("pane-a", 5_000f)
        router.advance(5_000_000f)
        router.advance(5_000_120f)

        assertEquals(200f, router.offset("pane-a"))
        assertEquals(240f, router.offset("pane-b"))
    }

    @Test
    fun `owner deltas clamp at both bounds without storing overshoot`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 580f)), 5_000f)
        router.select("pane", 5_000f)

        router.advance(5_000_000f)
        router.advance(5_000_100f)
        router.advance(5_000_080f)

        assertEquals(580f, router.offset("pane"))
    }

    @Test
    fun `document bounds return the root position that consumed visible travel`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(emptyList(), 5_000f, documentRange = 300f)
        router.select(null, 5_000f)

        router.advance(5_500f)
        assertEquals(300f, router.pageOffset())
    }

    @Test
    fun `outward samples cannot pull the document away from its bound`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(emptyList(), 5_000f, documentRange = 300f)
        router.select(null, 5_000f)

        router.advance(5_500f)
        router.advance(5_500.73f)
        router.advance(5_502.18f)
        assertEquals(300f, router.pageOffset())
    }

    @Test
    fun `the first reverse sample is never mistaken for bookkeeping`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 600f)), 5_000f)
        router.select("pane", 5_000f)

        router.advance(5_020f)
        router.advance(5_019f)

        assertEquals(599f, router.offset("pane"))
    }

    @Test
    fun `owner switch settles pending travel on the previous owner`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane-a", 0f), container("pane-b", 0f)), 5_000f)
        router.select("pane-a", 5_000f)
        router.advance(5_000_000f)

        router.select("pane-b", 5_000_020f)
        router.advance(5_000_030f)

        assertEquals(20f, router.offset("pane-a"))
        assertEquals(10f, router.offset("pane-b"))
    }

    @Test
    fun `document to owner switch rebases the carrier jump`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 0f, documentRange = 300f)
        router.advance(80f)

        router.select("pane", 80f)
        router.advance(80f)
        router.advance(5_000_000f)
        router.advance(5_000_020f)

        assertEquals(80f, router.pageOffset())
        assertEquals(140f, router.offset("pane"))
    }

    @Test
    fun `owner to document switch rebases the restored root`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 0f, documentRange = 300f)
        router.advance(80f)
        router.select("pane", 80f)
        router.advance(5_000_000f)
        router.advance(5_000_020f)

        router.select(null, 5_000_020f)
        router.advance(5_000_020f)
        router.advance(80f)
        router.advance(60f)

        assertEquals(60f, router.pageOffset())
        assertEquals(140f, router.offset("pane"))
    }

    @Test
    fun `deepest visible scrollport owns the touch`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(
            listOf(
                container("outer", 0f, IslandRect(10f, 20f, 300f, 400f, NICornerRadii(0f))),
                container("inner", 0f, IslandRect(30f, 200f, 260f, 180f, NICornerRadii(0f)), listOf("outer")),
            ),
            0f,
        )

        assertEquals("inner", router.ownerAt(100f, 250f))
        assertEquals("outer", router.ownerAt(100f, 100f))
    }

    @Test
    fun `nested hit regions follow routed ancestor offsets`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(
            listOf(
                container("outer", 150f, IslandRect(10f, 20f, 300f, 400f, NICornerRadii(0f))),
                container("inner", 0f, IslandRect(30f, 200f, 260f, 180f, NICornerRadii(0f)), listOf("outer")),
            ),
            0f,
        )

        assertEquals("inner", router.ownerAt(100f, 60f))
        assertEquals("outer", router.ownerAt(100f, 300f))
    }

    @Test
    fun `path translation sums cached owner offsets`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("outer", 40f), container("inner", 60f)), 0f)

        val translated = router.translate(
            IslandRect(20f, 900f, 100f, 60f, NICornerRadii(0f)),
            listOf("outer", "inner"),
        )

        assertEquals(800f, translated.y)
    }

    @Test
    fun `document deltas clamp to the layout range`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(emptyList(), 5_000f, documentRange = 300f)
        router.select(null, 5_000f)

        router.advance(5_500f)
        router.advance(4_900f)

        assertEquals(0f, router.pageOffset())
    }

    @Test
    fun `stock document offset starts at the current root position`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(emptyList(), 80f, documentRange = 300f)

        assertEquals(80f, router.pageOffset())

        router.advance(120f)

        assertEquals(120f, router.pageOffset())
    }

    @Test
    fun `removing the active owner before root restoration rebases the jump`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 80f, documentRange = 300f)
        router.select("pane", 80f)
        router.advance(5_000_000f)
        router.advance(5_000_020f)

        router.replaceTopology(emptyList(), 5_000_020f, documentRange = 300f)
        router.advance(80f)
        router.advance(60f)

        assertEquals(60f, router.pageOffset())
    }

    @Test
    fun `removing the active owner after root restoration preserves document travel`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 80f, documentRange = 300f)
        router.select("pane", 80f)
        router.advance(5_000_000f)
        router.advance(5_000_020f)

        router.advance(80f)
        router.replaceTopology(emptyList(), 80f, documentRange = 300f)
        router.advance(60f)

        assertEquals(60f, router.pageOffset())
    }

    @Test
    fun `topology replacement preserves pending root travel`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 5_000f)
        router.select("pane", 5_000f)
        router.advance(5_000_000f)
        router.replaceTopology(listOf(container("pane", 120f)), 5_000_010f)

        router.advance(5_000_010f)

        assertEquals(130f, router.offset("pane"))
    }

    @Test
    fun `topology replacement adopts programmatic owner scrolling`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 80f)
        router.select("pane", 80f)
        router.advance(5_000_000f)

        router.replaceTopology(listOf(container("pane", 220f)), 5_000_000f)

        assertEquals(220f, router.offset("pane"))
    }

    @Test
    fun `owner offset clamps when keyboard or rotation shrinks its range`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 580f)), 80f)
        router.select("pane", 80f)
        router.advance(5_000_000f)

        router.replaceTopology(
            listOf(container("pane", 580f, IslandRect(0f, 0f, 500f, 700f, NICornerRadii(0f)))),
            5_000_000f,
        )

        assertEquals(300f, router.offset("pane"))
        assertEquals("pane", router.ownerAt(400f, 650f))
    }

    @Test
    fun `document offset follows a viewport range clamp`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(emptyList(), 250f, documentRange = 300f)

        router.replaceTopology(emptyList(), 180f, documentRange = 180f)

        assertEquals(180f, router.pageOffset())
    }

    @Test
    fun `focus and viewport changes preserve the first reverse delta`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 80f)
        router.select("pane", 80f)
        router.advance(5_000_000f)

        router.replaceTopology(listOf(container("pane", 220f)), 5_000_000f)
        router.replaceTopology(
            listOf(container("pane", 220f, IslandRect(0f, 0f, 500f, 700f, NICornerRadii(0f)))),
            5_000_000f,
        )
        router.advance(4_999_980f)

        assertEquals(200f, router.offset("pane"))
    }

    @Test
    fun `explicit rebase absorbs a scale discontinuity`() {
        val router = NIRootScrollRouter()
        router.replaceTopology(listOf(container("pane", 120f)), 5_000f)
        router.select("pane", 5_000f)

        router.rebase(4_700f)
        router.advance(4_710f)

        assertEquals(130f, router.offset("pane"))
    }

    private fun NIRootScrollRouter.ownerAt(x: Float, y: Float): String? = ownerAt { container ->
        NIContainerGeometry.scrollportRect(
            container.copy(rect = translate(container.rect, container.scrollPath)),
            1f, 0f, pageOffset(),
        ).contains(x, y)
    }

    private fun container(
        id: String,
        offset: Float,
        rect: IslandRect = IslandRect(0f, 0f, 300f, 400f, NICornerRadii(0f)),
        path: List<String> = emptyList(),
    ) = NIScrollContainer(
        id = id,
        rect = rect,
        contentWidth = 300f,
        contentHeight = 1_000f,
        offsetX = 0f,
        offsetY = offset,
        scrollPath = path,
        viewportFixed = true,
    )
}
