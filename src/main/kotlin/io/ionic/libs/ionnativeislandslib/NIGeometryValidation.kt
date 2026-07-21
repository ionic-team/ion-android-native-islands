package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject

internal object NIGeometryValidation {
    fun validCoordinate(value: Any?): Boolean {
        val coordinate = strictNumber(value) ?: return false
        return coordinate in -NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX..
            NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX
    }

    fun validContentExtent(value: Any?): Boolean {
        val extent = strictNumber(value) ?: return false
        return extent > 0.0 &&
            extent <= NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX
    }

    fun validRect(value: JSONObject): Boolean {
        val x = strictNumber(value.opt("x")) ?: return false
        val y = strictNumber(value.opt("y")) ?: return false
        val width = strictNumber(value.opt("w")) ?: return false
        val height = strictNumber(value.opt("h")) ?: return false
        val radius =
            if (value.has("r")) strictNumber(value.opt("r")) ?: return false else 0.0

        return validCoordinate(x) &&
            validCoordinate(y) &&
            width > 0.0 &&
            width <= NIBridgeContract.MAX_SIZE_CSS_PX &&
            height > 0.0 &&
            height <= NIBridgeContract.MAX_SIZE_CSS_PX &&
            radius >= 0.0 &&
            radius <= NIBridgeContract.MAX_RADIUS_CSS_PX
    }

    private fun strictNumber(value: Any?): Double? {
        val number = value as? Number ?: return null
        return number.toDouble().takeIf(Double::isFinite)
    }
}
