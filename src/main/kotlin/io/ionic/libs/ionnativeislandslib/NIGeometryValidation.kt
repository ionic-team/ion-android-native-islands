package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

internal object NIGeometryValidation {
    fun validCoordinate(value: Any?): Boolean =
        strictNumber(value) != null

    fun validContentExtent(value: Any?): Boolean {
        val extent = strictNumber(value) ?: return false
        return extent > 0.0
    }

    fun validRect(value: JSONObject): Boolean {
        val x = strictNumber(value.opt("x")) ?: return false
        val y = strictNumber(value.opt("y")) ?: return false
        val width = strictNumber(value.opt("w")) ?: return false
        val height = strictNumber(value.opt("h")) ?: return false
        val radii =
            if (value.has("r")) {
                val list = value.opt("r") as? JSONArray ?: return false
                if (list.length() != 4) return false
                (0 until 4).map { strictNumber(list.opt(it)) ?: return false }
            } else {
                emptyList()
            }

        return validCoordinate(x) &&
            validCoordinate(y) &&
            width > 0.0 &&
            height > 0.0 &&
            radii.all { it >= 0.0 }
    }

    fun stickyError(
        value: Any?,
        scrollPath: List<String>,
        coordinateSpace: String,
    ): String? {
        val sticky = value as? JSONObject ?: return "sticky must be an object"
        val natural = sticky.opt("natural") as? JSONObject
        val bounds = sticky.opt("bounds") as? JSONObject
        if (natural == null || !validRect(natural) || bounds == null || !validRect(bounds)) {
            return "sticky has an invalid rect"
        }
        for (name in listOf("top", "right", "bottom", "left")) {
            if (sticky.has(name) && !validCoordinate(sticky.opt(name))) return "sticky has an invalid $name"
        }
        val scroller = sticky.opt("scroller")
        return when {
            scroller == null -> "sticky to the document needs a document region".takeIf {
                scrollPath.isNotEmpty() || coordinateSpace != "document"
            }
            scroller != scrollPath.lastOrNull() -> "sticky scroller must be the region's innermost scroller"
            else -> null
        }
    }

    private fun strictNumber(value: Any?): Double? {
        val number = value as? Number ?: return null
        return number.toDouble().takeIf(Double::isFinite)
    }
}
