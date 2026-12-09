package io.ionic.libs.ionnativeislandslib

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

data class NativeIslandsBridgeValidationError(
    val code: String,
    val message: String,
)

object NativeIslandsCapabilities {
    const val HELD_OFFSETS = "heldOffsets"

    const val TINT_ALPHA_GRADIENT = "tintAlphaGradient"

    /** The `scale` motion channel, with each path's `motionOrigins`. */
    const val MOTION_SCALE = "motionScale"

    /** Motions timed by a scroller's offset (`timeline`). */
    const val SCROLL_TIMELINES = "scrollTimelines"

    /** Motions a script drags with a touch (`drag`), moved as the finger goes. */
    const val POINTER_DRAGS = "pointerDrags"
    const val STICKY_SCROLLERS = "stickyScrollers"
    const val NESTED_STICKY = "nestedSticky"

    /** Blurs an island below the WebView under a backdrop filter (`blurs`), from API 31. */
    const val BACKDROP_BLUR = "backdropBlur"

    /** Draws an island in perspective (`transform.perspective`), from API 29. */
    const val PROJECTION_3D = "projection3d"

    /** Lowers a protected surface below the window while the page covers it, from API 36. */
    const val PROTECTED_SURFACE_COVER = "protectedSurfaceCover"

    @JvmStatic
    fun sessionCapabilities(): JSONObject =
        JSONObject()
            .put(HELD_OFFSETS, true)
            .put(TINT_ALPHA_GRADIENT, true)
            .put(MOTION_SCALE, true)
            .put(SCROLL_TIMELINES, true)
            .put(POINTER_DRAGS, true)
            .put(STICKY_SCROLLERS, true)
            .put(NESTED_STICKY, true)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(PROJECTION_3D, true) }
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) put(BACKDROP_BLUR, true) }
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) put(PROTECTED_SURFACE_COVER, true) }

    @JvmStatic
    fun layoutAcknowledgement(appliedAt: Double? = null): JSONObject =
        JSONObject().put(HELD_OFFSETS, true).apply {
            if (appliedAt != null && appliedAt.isFinite()) put("appliedAt", appliedAt)
        }
}

/** Checks the envelope of each bridge operation before the controller unpacks it. */
object NativeIslandsBridgeValidator {
    private class Rejection(val code: String, override val message: String) : Exception(message)

    @JvmStatic
    fun validateOperation(
        operation: String,
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            if (operation.isEmpty()) reject("malformed operation")
            if (!isJsonValue(payload)) reject("operation payload must be JSON-compatible")
        }

    internal fun validateLayoutOperation(
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            if (payload.opt("components") !is JSONArray) {
                reject("applyLayout components must be an array")
            }
            documentScrollRangeError(payload)?.let { reject("applyLayout $it") }
            if (payload.opt("order") !is JSONArray) {
                reject("applyLayout order must be an array")
            }
            if (payload.opt("exclusions") !is JSONObject) {
                reject("applyLayout exclusions must be an object")
            }
            if (payload.opt("cutouts") !is JSONObject) {
                reject("applyLayout cutouts must be an object")
            }
            if (payload.opt("scrollContainers") !is JSONArray) {
                reject("applyLayout scrollContainers must be an array")
            }
            if (payload.has("sentAt") && (finiteNumber(payload.opt("sentAt")) ?: -1.0) < 0.0) {
                reject("applyLayout sentAt must be a non-negative number")
            }
            if (payload.has("tints") && payload.opt("tints") !is JSONObject) {
                reject("applyLayout tints must be an object")
            }
            if (payload.has("blurs") && payload.opt("blurs") !is JSONObject) {
                reject("applyLayout blurs must be an object")
            }
            if (payload.has("motions") && payload.opt("motions") !is JSONArray) {
                reject("applyLayout motions must be an array")
            }
            if (payload.has("motions") && !payload.has("sentAt")) {
                reject("applyLayout motions require sentAt")
            }
            if (payload.has("canvasColor") &&
                (payload.opt("canvasColor") as? String)?.matches(Regex("#[0-9a-fA-F]{6}")) != true
            ) {
                reject("applyLayout canvasColor must be an opaque hex color")
            }
        }

    internal fun validateScrollOffsetsOperation(
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            val sequence = strictInteger(payload.opt("sequence"))
            if (sequence == null || sequence < 0) {
                reject("applyScrollOffsets sequence must be a non-negative safe integer")
            }
            val offsets = payload.opt("offsets") as? JSONArray
                ?: reject("applyScrollOffsets offsets must be an array")
            if (payload.has("documentOffsetY") && finiteNumber(payload.opt("documentOffsetY")) == null) {
                reject("applyScrollOffsets documentOffsetY must be a safe coordinate")
            }
            documentScrollRangeError(payload)?.let { reject("applyScrollOffsets $it") }
            val ids = HashSet<String>()
            for (index in 0 until offsets.length()) {
                val value = offsets.optJSONObject(index)
                    ?: reject("scroll offset $index must be an object")
                val id = value.opt("id") as? String
                if (id == null || !validIdentifier(id)) reject("scroll offset $index has an invalid id")
                if (!ids.add(id)) reject("duplicate scroll offset id '$id'")
                if (finiteNumber(value.opt("x")) == null || finiteNumber(value.opt("y")) == null) {
                    reject("scroll offset $index has invalid coordinates")
                }
            }
            if (payload.has("settled") && payload.opt("settled") !is Boolean) {
                reject("applyScrollOffsets settled must be a boolean")
            }
            if (payload.has("sentAt") && (finiteNumber(payload.opt("sentAt")) ?: -1.0) < 0.0) {
                reject("applyScrollOffsets sentAt must be a non-negative number")
            }
        }

    internal fun validateCommandOperation(
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            if (payload.opt("island") !is String) {
                reject("command island must be a string")
            }
            if (payload.opt("islandType") !is String) {
                reject("command islandType must be a string")
            }
            if (payload.opt("method") !is String) {
                reject("command method must be a string")
            }
            if (
                payload.has("params") &&
                payload.opt("params") !is JSONObject
            ) {
                reject("command params must be an object")
            }
            // Checked before the params are converted, which walks them recursively.
            if (!isJsonValue(payload.opt("params"))) reject("command params must be JSON-compatible")
            if (payload.opt("method") == "create" && commandInstance(payload) == null) {
                reject("command create must carry a positive integer instance")
            }
        }

    internal fun commandInstance(payload: JSONObject): Int? =
        strictInteger(payload.opt("instance"))?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()

    /** The generations named by `keys`: all -1 when none is sent, null when any is invalid or missing. */
    internal fun readGenerations(payload: JSONObject, vararg keys: String): List<Long>? {
        if (keys.none(payload::has)) return keys.map { -1L }
        return keys.map { key ->
            val sequence = strictInteger(payload.opt(key)) ?: return null
            if (sequence < 0L) return null
            sequence
        }
    }

    private fun validate(block: () -> Unit): NativeIslandsBridgeValidationError? =
        try {
            block()
            null
        } catch (error: Rejection) {
            NativeIslandsBridgeValidationError(error.code, error.message)
        } catch (_: Exception) {
            NativeIslandsBridgeValidationError("internal_error", "operation validation failed")
        }

    private fun reject(message: String): Nothing = throw Rejection("invalid_request", message)

    private fun documentScrollRangeError(payload: JSONObject): String? {
        if (!payload.has("documentScrollRange")) return null
        val range = payload.opt("documentScrollRange") as? JSONObject
        val x = finiteNumber(range?.opt("x"))
        val y = finiteNumber(range?.opt("y"))
        return if (x == null || y == null || x < 0.0 || y < 0.0) "documentScrollRange must be non-negative x and y" else null
    }

    private fun strictInteger(value: Any?): Long? {
        val number = finiteNumber(value) ?: return null
        if (number % 1.0 != 0.0 || number > Long.MAX_VALUE.toDouble()) return null
        return number.toLong()
    }
}

internal fun validIdentifier(value: String): Boolean = value.isNotEmpty()

/** Past this magnitude a number is refused: large enough for any real value, small enough to compute with. */
private const val MAX_MAGNITUDE = 1e15

/** Past this nesting a JSON value is refused, before anything walks it recursively. */
private const val MAX_DEPTH = 64

internal fun finiteNumber(value: Any?): Double? =
    (value as? Number)?.toDouble()?.takeIf { it.isFinite() && kotlin.math.abs(it) <= MAX_MAGNITUDE }

/** Why a command cannot reach its island; null when it can. */
internal fun commandError(
    island: String,
    type: String,
    method: String,
    params: Map<String, Any?>,
): NativeIslandsBridgeValidationError? {
    fun invalid(message: String) = NativeIslandsBridgeValidationError("invalid_request", message)
    return when {
        island.isEmpty() -> invalid("malformed native component id")
        method.isEmpty() -> invalid("malformed command")
        type.isEmpty() -> invalid("malformed native component type")
        method != "create" && method != "update" ->
            NativeIslandsBridgeValidationError("unknown_command", "'$method' is not a supported native component command")
        !params.values.all(::isJsonValue) -> invalid("command params must be JSON-compatible")
        else -> null
    }
}

private fun isJsonValue(value: Any?, depth: Int = 0): Boolean = depth <= MAX_DEPTH && when (value) {
    null, JSONObject.NULL, is String, is Boolean -> true
    is Number -> finiteNumber(value) != null
    is Map<*, *> -> value.all { (key, child) -> key is String && isJsonValue(child, depth + 1) }
    is Iterable<*> -> value.all { isJsonValue(it, depth + 1) }
    is Array<*> -> value.all { isJsonValue(it, depth + 1) }
    is JSONObject -> value.keys().asSequence().all { isJsonValue(value.opt(it), depth + 1) }
    is JSONArray -> (0 until value.length()).all { isJsonValue(value.opt(it), depth + 1) }
    else -> false
}

/** The `documentScrollRange` in a validated payload; null when it carries none. */
internal fun documentScrollRange(payload: JSONObject): NIDocumentScrollRange? =
    payload.optJSONObject("documentScrollRange")?.let {
        NIDocumentScrollRange(it.getDouble("x").toFloat(), it.getDouble("y").toFloat())
    }
