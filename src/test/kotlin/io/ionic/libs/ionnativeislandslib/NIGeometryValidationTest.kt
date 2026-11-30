package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIGeometryValidationTest {
    @Test
    fun `a rect needs a positive size and non-negative finite radii`() {
        assertTrue(NIGeometryValidation.validRect(rect(x = 16_777_216.0, y = -16_777_216.0, radius = 65_536.0)))
        assertFalse(NIGeometryValidation.validRect(rect(width = 0.0)))
        assertFalse(NIGeometryValidation.validRect(rect(height = -1.0)))
        assertFalse(NIGeometryValidation.validRect(rect(radius = -1.0)))
        assertFalse(NIGeometryValidation.validRect(rect(x = 1e300)))
        assertFalse(NIGeometryValidation.validRect(rect(width = 1e9)))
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
            .put("r", JSONArray().put(0.0).put(radius).put(0.0).put(0.0))
}
