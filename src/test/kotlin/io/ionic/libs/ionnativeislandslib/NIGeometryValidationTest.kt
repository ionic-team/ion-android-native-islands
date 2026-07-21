package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIGeometryValidationTest {
    @Test
    fun `geometry accepts the shared safe boundaries before Float narrowing`() {
        assertTrue(
            NIGeometryValidation.validRect(
                rect(
                    x = NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX,
                    y = -NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX,
                    width = NIBridgeContract.MAX_SIZE_CSS_PX,
                    height = NIBridgeContract.MAX_SIZE_CSS_PX,
                    radius = NIBridgeContract.MAX_RADIUS_CSS_PX,
                ),
            ),
        )
    }

    @Test
    fun `geometry rejects coordinates beyond the shared safe range`() {
        assertFalse(
            NIGeometryValidation.validRect(
                rect(x = NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX + 1.0),
            ),
        )
        assertFalse(
            NIGeometryValidation.validRect(
                rect(y = -NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX - 1.0),
            ),
        )
    }

    @Test
    fun `geometry rejects oversized dimensions and radius`() {
        assertFalse(
            NIGeometryValidation.validRect(
                rect(width = NIBridgeContract.MAX_SIZE_CSS_PX + 1.0),
            ),
        )
        assertFalse(
            NIGeometryValidation.validRect(
                rect(height = NIBridgeContract.MAX_SIZE_CSS_PX + 1.0),
            ),
        )
        assertFalse(
            NIGeometryValidation.validRect(
                rect(radius = NIBridgeContract.MAX_RADIUS_CSS_PX + 1.0),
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
    fun `scroll extents and offsets use the coordinate boundary`() {
        assertTrue(
            NIGeometryValidation.validContentExtent(
                NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX,
            ),
        )
        assertFalse(
            NIGeometryValidation.validContentExtent(
                NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX + 1.0,
            ),
        )
        assertTrue(
            NIGeometryValidation.validCoordinate(
                -NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX,
            ),
        )
        assertFalse(
            NIGeometryValidation.validCoordinate(
                -NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX - 1.0,
            ),
        )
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
            .put("r", radius)
}
