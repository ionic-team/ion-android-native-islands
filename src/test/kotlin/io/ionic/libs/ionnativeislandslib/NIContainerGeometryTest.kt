package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIContainerGeometryTest {
    @Test
    fun `document rect becomes viewport rect`() {
        val rect = IslandRect(10f, 20f, 30f, 40f, 4f)
        val result = NIContainerGeometry.screenRect(rect, 2f, 4f, 6f)
        assertEquals(16f, result.left)
        assertEquals(34f, result.top)
        assertEquals(76f, result.right)
        assertEquals(114f, result.bottom)
    }

    @Test
    fun `css scale follows web scale`() {
        assertEquals(3f, NIContainerGeometry.cssScale(2f, 1f, 1.5f))
    }

    @Test
    fun `rounded rect excludes transparent corners and clamps oversized radius`() {
        val rounded = NIContainerGeometry.screenRect(
            IslandRect(10f, 20f, 100f, 60f, 80f),
            cssScale = 2f,
            scrollX = 0f,
            scrollY = 0f,
        )

        assertEquals(false, rounded.contains(20f, 40f))
        assertEquals(true, rounded.contains(120f, 100f))
        assertEquals(true, rounded.contains(30f, 100f))
        assertEquals(false, rounded.contains(19f, 100f))
        assertEquals(60f, rounded.cornerRadius)
    }

    @Test
    fun `visual cutouts use island local pixels and keep their shape`() {
        val result = NIVisualCutoutGeometry.localize(
            island = IslandRect(100f, 200f, 300f, 180f, 24f),
            cutouts = listOf(IslandRect(120f, 230f, 80f, 40f, 30f)),
            density = 2f,
        ).single()

        assertEquals(40f, result.left)
        assertEquals(60f, result.top)
        assertEquals(200f, result.right)
        assertEquals(140f, result.bottom)
        assertEquals(40f, result.cornerRadius)
    }

    @Test
    fun `visual cutouts keep full rects outside the island`() {
        val result = NIVisualCutoutGeometry.localize(
            island = IslandRect(100f, 200f, 300f, 180f, 24f),
            cutouts = listOf(IslandRect(80f, 190f, 40f, 40f, 20f)),
            density = 2f,
        ).single()

        assertEquals(-40f, result.left)
        assertEquals(-20f, result.top)
        assertEquals(40f, result.right)
        assertEquals(60f, result.bottom)
        assertEquals(40f, result.cornerRadius)
    }

    @Test
    fun `protected surface clips a rectangular cover within its scrollport`() {
        val result = NIProtectedClipGeometry.visibleRect(
            120,
            50,
            NIVisualCutout(-10f, -10f, 130f, 60f, 0f),
            emptyList(),
            listOf(NIVisualCutout(-5f, 30f, 125f, 50f, 0f, listOf(NIVisualCutout(-10f, 0f, 130f, 50f, 0f)))),
        )

        assertEquals(NIViewRect(0f, 0f, 120f, 30f), result)
    }

    @Test
    fun `protected surface rejects a hole in its visible center`() {
        val result = NIProtectedClipGeometry.visibleRect(
            120,
            50,
            NIVisualCutout(0f, 0f, 120f, 50f, 0f),
            emptyList(),
            listOf(NIVisualCutout(10f, 10f, 110f, 40f, 0f)),
        )

        assertEquals(null, result)
    }

    @Test
    fun `screen-space cutouts support mixed coordinate spaces`() {
        val result = NIVisualCutoutGeometry.localize(
            island = NIViewRect(100f, 200f, 500f, 400f, 20f),
            cutouts = listOf(NIViewRect(160f, 240f, 260f, 300f, 12f)),
            zoom = 1.5f,
        ).single()

        assertEquals(40f, result.left)
        assertEquals(80f / 3f, result.top)
        assertEquals(320f / 3f, result.right)
        assertEquals(200f / 3f, result.bottom)
        assertEquals(8f, result.cornerRadius)
    }

    @Test
    fun `plane partition preserves CSS order on each side of the WebView`() {
        assertEquals(
            NIPlaneOrder(
                underlays = listOf("map", "chart"),
                overlays = listOf("button", "sheet"),
            ),
            partitionPlaneOrder(
                listOf("map", "button", "chart", "sheet"),
                mapOf(
                    "map" to NIHostPlane.UNDERLAY,
                    "button" to NIHostPlane.OVERLAY,
                    "chart" to NIHostPlane.UNDERLAY,
                    "sheet" to NIHostPlane.OVERLAY,
                ),
            ),
        )
    }

    @Test
    fun `scrollport intersection bounds visible geometry`() {
        assertEquals(
            NIViewRect(20f, 30f, 80f, 90f),
            NIContainerGeometry.intersection(
                NIViewRect(0f, 0f, 80f, 100f),
                NIViewRect(20f, 30f, 100f, 90f),
            ),
        )
        assertEquals(
            null,
            NIContainerGeometry.intersection(
                NIViewRect(0f, 0f, 10f, 10f),
                NIViewRect(10f, 0f, 20f, 10f),
            ),
        )
    }

    @Test
    fun `a region projects with the clip chain its own scroller imposes`() {
        // Native spans Y 0..100, an upper web region spans Y 20..80, and that
        // region's scroller exposes only Y 40..60. Subtracting the whole 20..80
        // rect would leave missing native pixels where the web content is
        // scrolled out of view, and treating it as covering 20..80 would let it
        // steal taps it cannot receive.
        val region = NIRegion(
            rect = IslandRect(0f, 20f, 200f, 60f, 0f),
            scrollPath = listOf("pane"),
            coordinateSpace = NICoordinateSpace.DOCUMENT,
        )
        // The scrollport arrives already on screen, projected from its own
        // origin, which is how a pane pinned to the viewport keeps the document
        // displacement off its aperture.
        val scrollport = NIViewRect(0f, 40f, 200f, 60f, 0f)
        val projected = NIRegionProjection.project(region, listOf(scrollport)) { rect, path, space ->
            assertEquals(listOf("pane"), path)
            assertEquals(NICoordinateSpace.DOCUMENT, space)
            NIViewRect(rect.x, rect.y, rect.x + rect.width, rect.y + rect.height, 0f)
        }

        assertEquals(20f, projected.rect.top)
        assertEquals(80f, projected.rect.bottom)
        assertEquals(40f, projected.clips.single().top)
        assertEquals(60f, projected.clips.single().bottom)
        // The clip chain decides coverage, so the hit test and the drawing clip
        // agree on the surviving 40..60 band.
        assertFalse(projected.covers(100f, 30f))
        assertTrue(projected.covers(100f, 50f))
        assertFalse(projected.covers(100f, 70f))
        // Localized into island space so rebuildClip() can intersect the two.
        val cutout = projected.asCutout(NIViewRect(0f, 0f, 200f, 100f, 0f), zoom = 1f)
        assertEquals(20f, cutout.top)
        assertEquals(80f, cutout.bottom)
        assertEquals(40f, cutout.clips.single().top)
        assertEquals(60f, cutout.clips.single().bottom)
    }


    @Test
    fun `the production selector takes the document displacement off only document apertures`() {
        // The same aperture under the same root displacement, differing only in
        // the origin the web side reported. This calls the selection the
        // container uses rather than restating it.
        val aperture = NIScrollContainer(
            id = "pane",
            rect = IslandRect(10f, 100f, 200f, 50f, 0f),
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

        // 10 and 100 at scale 2 is 20 and 200; in flow the displacement comes off.
        assertEquals(12f, inFlow.left)
        assertEquals(160f, inFlow.top)
        assertEquals(20f, pinned.left)
        assertEquals(200f, pinned.top)
    }
}
