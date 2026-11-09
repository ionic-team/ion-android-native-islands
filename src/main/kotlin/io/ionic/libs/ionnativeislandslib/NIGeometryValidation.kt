package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

internal object NIGeometryValidation {
    fun validRect(value: JSONObject): Boolean {
        finiteNumber(value.opt("x")) ?: return false
        finiteNumber(value.opt("y")) ?: return false
        val width = finiteNumber(value.opt("w")) ?: return false
        val height = finiteNumber(value.opt("h")) ?: return false
        if (value.has("r")) {
            val radii = value.opt("r") as? JSONArray ?: return false
            if (radii.length() != 4) return false
            if ((0 until 4).any { (finiteNumber(radii.opt(it)) ?: -1.0) < 0.0 }) return false
        }
        return width > 0.0 && height > 0.0
    }

    fun transformError(value: Any?): String? {
        val transform = value as? JSONObject ?: return "transform must be an object"
        val size = transform.opt("size") as? JSONArray
        if (size == null || size.length() != 2 || (0 until 2).any { (finiteNumber(size.opt(it)) ?: 0.0) <= 0.0 }) {
            return "transform has an invalid size"
        }
        val matrix = transform.opt("matrix") as? JSONArray
        if (matrix == null || matrix.length() != 6 || (0 until 6).any { finiteNumber(matrix.opt(it)) == null }) {
            return "transform has an invalid matrix"
        }
        return null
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
            if (sticky.has(name) && finiteNumber(sticky.opt(name)) == null) return "sticky has an invalid $name"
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
}
