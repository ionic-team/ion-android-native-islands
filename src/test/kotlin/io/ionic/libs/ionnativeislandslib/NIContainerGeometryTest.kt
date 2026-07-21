package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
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
}
