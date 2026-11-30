package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

internal object NIGeometryValidation {
    /** Past this many CSS px a coordinate is refused: views laid out that far turn to NaN. */
    private const val MAX_GEOMETRY = 1e8

    private fun geometry(value: Any?): Double? = finiteNumber(value)?.takeIf { kotlin.math.abs(it) <= MAX_GEOMETRY }

    fun validRect(value: JSONObject): Boolean =
        validBox(value) && value.optDouble("w") > 0.0 && value.optDouble("h") > 0.0

    /** A box of any size, empty too: a sticky box sticks, carrying what overflows it, at no height of its own. */
    private fun validBox(value: JSONObject): Boolean {
        geometry(value.opt("x")) ?: return false
        geometry(value.opt("y")) ?: return false
        val width = geometry(value.opt("w")) ?: return false
        val height = geometry(value.opt("h")) ?: return false
        if (value.has("r")) {
            val radii = value.opt("r") as? JSONArray ?: return false
            if (radii.length() != 4) return false
            if ((0 until 4).any { (geometry(radii.opt(it)) ?: -1.0) < 0.0 }) return false
        }
        return width >= 0.0 && height >= 0.0
    }

    fun transformError(value: Any?): String? {
        val transform = value as? JSONObject ?: return "transform must be an object"
        val size = transform.opt("size") as? JSONArray
        if (size == null || size.length() != 2 || (0 until 2).any { (finiteNumber(size.opt(it)) ?: 0.0) <= 0.0 }) {
            return "transform has an invalid size"
        }
        if (!finiteNumbers(transform.opt("matrix"), 6)) return "transform has an invalid matrix"
        if (transform.has("perspective") && !finiteNumbers(transform.opt("perspective"), 2)) {
            return "transform has an invalid perspective"
        }
        return null
    }

    private fun finiteNumbers(value: Any?, count: Int): Boolean {
        val array = value as? JSONArray ?: return false
        return array.length() == count && (0 until count).all { finiteNumber(array.opt(it)) != null }
    }

    fun stickyError(
        value: Any?,
        scrollPath: List<String>,
        coordinateSpace: String,
    ): String? {
        val sticky = value as? JSONObject ?: return "sticky must be an object"
        val natural = sticky.opt("natural") as? JSONObject
        val bounds = sticky.opt("bounds") as? JSONObject
        if (natural == null || !validBox(natural) || bounds == null || !validBox(bounds)) {
            return "sticky has an invalid rect"
        }
        for (name in listOf("top", "right", "bottom", "left")) {
            if (sticky.has(name) && finiteNumber(sticky.opt(name)) == null) return "sticky has an invalid $name"
        }
        if (sticky.has("within")) stickyError(sticky.opt("within"), scrollPath, coordinateSpace)?.let { return "within: $it" }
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
