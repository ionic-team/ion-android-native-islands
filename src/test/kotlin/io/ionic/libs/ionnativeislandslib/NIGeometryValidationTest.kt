package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIGeometryValidationTest {
    @Test
    fun `geometry accepts finite positive dimensions and nonnegative radii`() {
        assertTrue(
            NIGeometryValidation.validRect(
                rect(
                    x = 16_777_216.0,
                    y = -16_777_216.0,
                    width = 65_536.0,
                    height = 65_536.0,
                    radius = 65_536.0,
                ),
            ),
        )
    }

    @Test
    fun `geometry preserves positive dimensions and nonnegative radius semantics`() {
        assertFalse(NIGeometryValidation.validRect(rect(width = 0.0)))
        assertFalse(NIGeometryValidation.validRect(rect(height = -1.0)))
        assertFalse(NIGeometryValidation.validRect(rect(radius = -1.0)))
    }

    @Test
    fun `scroll extents and coordinates require finite numbers`() {
        assertTrue(NIGeometryValidation.validContentExtent(16_777_216.0))
        assertFalse(NIGeometryValidation.validContentExtent(0.0))
        assertFalse(NIGeometryValidation.validContentExtent(Double.NaN))
        assertTrue(NIGeometryValidation.validCoordinate(-16_777_216.0))
        assertFalse(NIGeometryValidation.validCoordinate(Double.POSITIVE_INFINITY))
    }

    private fun rect(
        x: Double = 0.0,
        y: Double = 0.0,
        width: Double = 1.0,
        height: Double = 1.0,
        radius: Double = 0.0,
    ): JSONObject =
        JSONObject()
            .put("x", x)
            .put("y", y)
            .put("w", width)
            .put("h", height)
            .put("r", JSONArray(listOf(0.0, radius, 0.0, 0.0)))
}
