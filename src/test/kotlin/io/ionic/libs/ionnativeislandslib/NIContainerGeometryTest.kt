package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIContainerGeometryTest {
    @Test
    fun `document rect becomes viewport rect`() {
        val rect = IslandRect(10f, 20f, 30f, 40f, NICornerRadii(4f))
        val result = NIContainerGeometry.screenRect(rect, 2f, 4f, 6f)
        assertEquals(16f, result.left)
        assertEquals(34f, result.top)
        assertEquals(76f, result.right)
        assertEquals(114f, result.bottom)
    }

    @Test
    fun `rounded rect excludes transparent corners and clamps oversized radius`() {
        val rounded = NIContainerGeometry.screenRect(
            IslandRect(10f, 20f, 100f, 60f, NICornerRadii(80f)),
            cssScale = 2f,
            scrollX = 0f,
            scrollY = 0f,
        )

        assertEquals(false, rounded.contains(20f, 40f))
        assertEquals(true, rounded.contains(120f, 100f))
        assertEquals(true, rounded.contains(30f, 100f))
        assertEquals(false, rounded.contains(19f, 100f))
        assertEquals(NICornerRadii(60f), rounded.cornerRadii)
    }

    @Test
    fun `protected surface clips a rectangular cover within its scrollport`() {
        val result = NIProtectedClipGeometry.visibleRect(
            120,
            50,
            NIVisualCutout(-10f, -10f, 130f, 60f, NICornerRadii(0f)),
            emptyList(),
            listOf(NIVisualCutout(-5f, 30f, 125f, 50f, NICornerRadii(0f), listOf(NIVisualCutout(-10f, 0f, 130f, 50f, NICornerRadii(0f))))),
        )

        assertEquals(NIViewRect(0f, 0f, 120f, 30f), result)
    }

    @Test
    fun `protected surface ignores a rounded cover outside what it still shows`() {
        val result = NIProtectedClipGeometry.visibleRect(
            120,
            50,
            NIVisualCutout(0f, 0f, 120f, 50f, NICornerRadii(0f)),
            emptyList(),
            listOf(NIVisualCutout(-10f, -10f, 80f, 60f, NICornerRadii(0f)), NIVisualCutout(10f, 10f, 70f, 40f, NICornerRadii(8f))),
        )

        assertEquals(NIViewRect(80f, 0f, 120f, 50f), result)
    }

    @Test
    fun `protected surface rejects a hole in its visible center`() {
        val result = NIProtectedClipGeometry.visibleRect(
            120,
            50,
            NIVisualCutout(0f, 0f, 120f, 50f, NICornerRadii(0f)),
            emptyList(),
            listOf(NIVisualCutout(10f, 10f, 110f, 40f, NICornerRadii(0f))),
        )

        assertEquals(null, result)
    }

    @Test
    fun `screen-space cutouts land in the host's pixels by its corner alone`() {
        val result = NIVisualCutoutGeometry.localize(
            left = 100f,
            top = 200f,
            cutouts = listOf(NIViewRect(160f, 240f, 260f, 300f, NICornerRadii(12f))),
        ).single()

        assertEquals(NIVisualCutout(60f, 40f, 160f, 100f, NICornerRadii(12f)), result)
    }

    @Test
    fun `the production selector takes the document displacement off only document apertures`() {
        val aperture = NIScrollContainer(
            id = "pane",
            rect = IslandRect(10f, 100f, 200f, 50f, NICornerRadii(0f)),
            contentWidth = 200f,
            contentHeight = 400f,
            offsetX = 0f,
            offsetY = 0f,
        )

        val inFlow = NIContainerGeometry.scrollportRect(
            aperture,
            cssScale = 2f,
            rootScrollX = 8f,
            documentY = 40f,
        )
        val pinned = NIContainerGeometry.scrollportRect(
            aperture.copy(coordinateSpace = NICoordinateSpace.VIEWPORT),
            cssScale = 2f,
            rootScrollX = 8f,
            documentY = 40f,
        )

        assertEquals(12f, inFlow.left)
        assertEquals(160f, inFlow.top)
        assertEquals(20f, pinned.left)
        assertEquals(200f, pinned.top)
    }

    @Test
    fun `corners round independently`() {
        val top = NICornerRadii(100f, 100f, 0f, 0f)
        val rect = NIViewRect(0f, 0f, 200f, 100f, top)

        assertEquals(false, rect.contains(2f, 2f))
        assertEquals(true, rect.contains(1f, 99f))
        assertEquals(true, rect.contains(199f, 99f))
        assertEquals(top, top.fitted(200f, 100f))
        assertEquals(NICornerRadii(60f), NICornerRadii(160f).fitted(200f, 120f))
    }

    @Test
    fun `an outline draws corners that share one radius`() {
        assertEquals(
            NIOutlineShape(16f, left = 0, top = 0, right = 0, bottom = 16),
            NIOutlineShape.of(NICornerRadii(16f, 16f, 0f, 0f)),
        )
        assertEquals(
            NIOutlineShape(16f, left = 0, top = 0, right = 16, bottom = 16),
            NIOutlineShape.of(NICornerRadii(16f, 0f, 0f, 0f)),
        )
        assertEquals(NIOutlineShape.SQUARE, NIOutlineShape.of(NICornerRadii.SQUARE))
        assertEquals(null, NIOutlineShape.of(NICornerRadii(16f, 0f, 16f, 0f)))
        assertEquals(null, NIOutlineShape.of(NICornerRadii(16f, 8f, 0f, 0f)))
    }

    @Test
    fun `a scrollport holding the whole island clips nothing`() {
        val square = NICornerRadii.SQUARE
        assertTrue(NIVisualCutout(-10f, -20f, 110f, 220f, square).containsBox(100f, 200f))
        assertTrue(NIVisualCutout(0f, 0f, 100f, 200f, square).containsBox(100f, 200f))
        assertFalse(NIVisualCutout(0f, 5f, 100f, 200f, square).containsBox(100f, 200f))
        assertFalse(NIVisualCutout(-10f, -10f, 90f, 210f, square).containsBox(100f, 200f))
        assertFalse(NIVisualCutout(0f, 0f, 100f, 200f, NICornerRadii(12f)).containsBox(100f, 200f))
        assertTrue(NIVisualCutout(-20f, -20f, 120f, 220f, NICornerRadii(12f)).containsBox(100f, 200f))
        assertTrue(NIVisualCutout(-40f, -5f, 140f, 205f, NICornerRadii(30f)).containsBox(100f, 200f))
        assertFalse(NIVisualCutout(-5f, -5f, 105f, 205f, NICornerRadii(30f)).containsBox(100f, 200f))
    }

    @Test
    fun `a cutout reaches the island only where it and its clips meet the island's box`() {
        val square = NICornerRadii.SQUARE
        val sidebar = NIVisualCutout(-300f, -10f, 20f, 60f, square)
        assertTrue(sidebar.reaches(100f, 50f))
        assertFalse(sidebar.copy(right = 0f).reaches(100f, 50f))
        assertFalse(NIVisualCutout(0f, 50f, 100f, 90f, square).reaches(100f, 50f))
        assertTrue(sidebar.copy(clips = listOf(NIVisualCutout(0f, 0f, 100f, 50f, square))).reaches(100f, 50f))
        assertFalse(sidebar.copy(clips = listOf(NIVisualCutout(60f, 0f, 100f, 50f, square))).reaches(100f, 50f))
    }

    @Test
    fun `offscreen culling intersects scrollports and inflated viewport with prewarm margin`() {
        assertEquals(96f, NIContainerGeometry.prewarmMargin(400f, density = 2f))
        assertEquals(300f, NIContainerGeometry.prewarmMargin(2000f, density = 2f))

        val viewport = NIViewRect(0f, 0f, 400f, 800f)
        val margin = 120f
        assertTrue(NIContainerGeometry.intersectsViewport(NIViewRect(10f, 919f, 110f, 999f), emptyList(), viewport, margin))
        assertFalse(NIContainerGeometry.intersectsViewport(NIViewRect(10f, 920f, 110f, 1000f), emptyList(), viewport, margin))
        assertFalse(
            NIContainerGeometry.intersectsViewport(
                NIViewRect(10f, 400f, 110f, 480f),
                listOf(NIViewRect(0f, 0f, 400f, 300f)),
                viewport,
                margin,
            ),
        )
    }
}
