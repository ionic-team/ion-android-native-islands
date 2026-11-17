package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NIStickyTest {
    private fun rect(x: Float, y: Float, width: Float, height: Float) =
        IslandRect(x, y, width, height, NICornerRadii.SQUARE)

    private val header = NISticky(
        scroller = "pane",
        natural = rect(0f, 0f, 400f, 60f),
        bounds = rect(0f, 0f, 400f, 2000f),
        top = 0f,
    )

    @Test
    fun `a header sticks to the top of its scrollport`() {
        assertEquals(0f to 0f, header.offset(rect(0f, 0f, 400f, 800f)))
        assertEquals(0f to 300f, header.offset(rect(0f, 300f, 400f, 800f)))
    }

    @Test
    fun `a sticky box inside another sticks inside the block the outer one has moved`() {
        // A 300 high sidebar stuck at the top until its block ends, holding a box sticking 20 below.
        val sidebar = header.copy(natural = rect(0f, 100f, 400f, 300f), bounds = rect(0f, 0f, 400f, 600f))
        val label = header.copy(natural = rect(0f, 350f, 400f, 40f), bounds = rect(0f, 100f, 400f, 300f), top = 20f, within = sidebar)

        assertEquals(0f to 200f, label.offset(rect(0f, 500f, 400f, 800f)))
        assertEquals(0f to 210f, label.offset(rect(0f, 560f, 400f, 800f)))
    }

    @Test
    fun `a sticky box stays inside its containing block`() {
        val section = header.copy(bounds = rect(0f, 0f, 400f, 500f))

        assertEquals(0f to 440f, section.offset(rect(0f, 900f, 400f, 800f)))
    }

    @Test
    fun `a footer sticks to the bottom and top wins when both apply`() {
        val footer = header.copy(natural = rect(0f, 1940f, 400f, 60f), top = null, bottom = 0f)

        assertEquals(0f to -1200f, footer.offset(rect(0f, 0f, 400f, 800f)))
        assertEquals(0f to 0f, footer.offset(rect(0f, 1200f, 400f, 800f)))
        assertEquals(0f to 300f, footer.copy(natural = header.natural, top = 0f).offset(rect(0f, 300f, 400f, 800f)))
    }

    @Test
    fun `sticky descriptions are validated against the region`() {
        fun rectJson(y: Double, height: Double) =
            JSONObject().put("x", 0.0).put("y", y).put("w", 400.0).put("h", height).put("r", JSONArray(listOf(0, 0, 0, 0)))
        val sticky = JSONObject()
            .put("scroller", "pane")
            .put("natural", rectJson(0.0, 60.0))
            .put("bounds", rectJson(0.0, 2000.0))
            .put("top", 0.0)

        assertNull(NIGeometryValidation.stickyError(sticky, listOf("pane"), "document"))
        assertEquals(
            "sticky scroller must be the region's innermost scroller",
            NIGeometryValidation.stickyError(sticky, listOf("pane", "inner"), "document"),
        )
        assertEquals(
            "sticky to the document needs a document region",
            NIGeometryValidation.stickyError(JSONObject(sticky.toString()).apply { remove("scroller") }, emptyList(), "viewport"),
        )
        assertEquals(
            "sticky has an invalid top",
            NIGeometryValidation.stickyError(JSONObject(sticky.toString()).put("top", "0"), listOf("pane"), "document"),
        )
    }
}
