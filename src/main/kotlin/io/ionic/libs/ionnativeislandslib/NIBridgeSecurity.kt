package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

internal class NIBridgeSecurityError(
    val code: String,
    override val message: String,
) : Exception(message)

internal class NIBridgeSecurity {
    companion object {
        internal fun isValidIdentifier(value: String): Boolean =
            value.isNotEmpty()
    }

    fun validateActivation(type: String) {
        validateToken(type, "native component type")
    }

    fun validateCommand(
        island: String,
        type: String,
        method: String,
        params: Map<String, Any?>,
    ) {
        validateToken(island, "native component id")
        validateToken(method, "command")
        validateActivation(type)
        if (method != "create" && method != "update") {
            deny("unknown_command", "'$method' is not a supported native component command")
        }
        if (!params.values.all { isJsonValue(it) }) {
            deny("invalid_request", "command params must be JSON-compatible")
        }
    }

    fun validateOperation(
        operation: String,
        payload: JSONObject,
    ) {
        validateToken(operation, "operation")
        if (!isJsonValue(payload)) {
            deny("invalid_request", "operation payload must be JSON-compatible")
        }
    }

    private fun validateToken(
        value: String,
        kind: String,
    ) {
        if (value.isEmpty()) {
            deny("invalid_request", "malformed $kind")
        }
    }

    private fun isJsonValue(value: Any?): Boolean = when (value) {
        null, JSONObject.NULL -> true
        is String, is Boolean -> true
        is Number -> value.toDouble().isFinite()
        is Map<*, *> ->
            value.all { (key, child) ->
                key is String && isJsonValue(child)
            }
        is Iterable<*> -> value.all { isJsonValue(it) }
        is Array<*> -> value.all { isJsonValue(it) }
        is JSONObject ->
            value.keys().asSequence().all {
                isJsonValue(value.opt(it))
            }
        is JSONArray ->
            (0 until value.length()).all {
                isJsonValue(value.opt(it))
            }
        else -> false
    }

    private fun deny(code: String, message: String): Nothing =
        throw NIBridgeSecurityError(code, message)
}

data class NativeIslandsBridgeValidationError(
    val code: String,
    val message: String,
)

object NativeIslandsCapabilities {
    const val HELD_OFFSETS = "heldOffsets"

    const val TINT_ALPHA_GRADIENT = "tintAlphaGradient"

    @JvmStatic
    fun sessionCapabilities(): JSONObject =
        JSONObject()
            .put(HELD_OFFSETS, true)
            .put(TINT_ALPHA_GRADIENT, true)

    @JvmStatic
    fun layoutAcknowledgement(appliedAt: Double? = null): JSONObject =
        JSONObject().put(HELD_OFFSETS, true).apply {
            if (appliedAt != null && appliedAt.isFinite()) put("appliedAt", appliedAt)
        }
}

object NativeIslandsBridgeValidator {
    private val security = NIBridgeSecurity()

    @JvmStatic
    fun validateOperation(
        operation: String,
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            security.validateOperation(operation, payload)
        }

    @JvmStatic
    fun validateLayoutOperation(
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            if (payload.opt("components") !is JSONArray) {
                reject("applyLayout components must be an array")
            }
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
            if (payload.has("documentRange")) {
                val documentRange = strictNumber(payload.opt("documentRange"))
                if (documentRange == null || documentRange < 0.0) {
                    reject("applyLayout documentRange must be a safe non-negative number")
                }
            }
            if (payload.has("sentAt") && (strictNumber(payload.opt("sentAt")) ?: -1.0) < 0.0) {
                reject("applyLayout sentAt must be a non-negative number")
            }
            if (payload.has("tints") && payload.opt("tints") !is JSONObject) {
                reject("applyLayout tints must be an object")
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

    @JvmStatic
    fun validateScrollOffsetsOperation(
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            val sequence = strictInteger(payload.opt("sequence"))
            if (sequence == null || sequence < 0) {
                reject("applyScrollOffsets sequence must be a non-negative safe integer")
            }
            val offsets = payload.opt("offsets") as? JSONArray
                ?: reject("applyScrollOffsets offsets must be an array")
            if (payload.has("documentOffsetY") &&
                !NIGeometryValidation.validCoordinate(strictNumber(payload.opt("documentOffsetY")))
            ) {
                reject("applyScrollOffsets documentOffsetY must be a safe coordinate")
            }
            val ids = HashSet<String>()
            for (index in 0 until offsets.length()) {
                val value = offsets.optJSONObject(index)
                    ?: reject("scroll offset $index must be an object")
                val id = value.opt("id") as? String
                    ?: reject("scroll offset $index has an invalid id")
                if (!validIdentifier(id)) reject("scroll offset $index has an invalid id")
                if (!ids.add(id)) reject("duplicate scroll offset id '$id'")
                val x = strictNumber(value.opt("x"))
                val y = strictNumber(value.opt("y"))
                if (
                    !NIGeometryValidation.validCoordinate(x) ||
                    !NIGeometryValidation.validCoordinate(y)
                ) {
                    reject("scroll offset $index has invalid coordinates")
                }
            }
            if (payload.has("settled") && payload.opt("settled") !is Boolean) {
                reject("applyScrollOffsets settled must be a boolean")
            }
            if (payload.has("sentAt") && (strictNumber(payload.opt("sentAt")) ?: -1.0) < 0.0) {
                reject("applyScrollOffsets sentAt must be a non-negative number")
            }
        }

    @JvmStatic
    fun validateCommandOperation(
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
            if (payload.opt("method") == "create" && commandInstance(payload) == null) {
                reject("command create must carry a positive integer instance")
            }
        }

    @JvmStatic
    fun commandInstance(payload: JSONObject): Int? =
        strictInteger(payload.opt("instance"))?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()

    private fun validate(block: () -> Unit): NativeIslandsBridgeValidationError? =
        try {
            block()
            null
        } catch (error: NIBridgeSecurityError) {
            NativeIslandsBridgeValidationError(error.code, error.message)
        } catch (_: Exception) {
            NativeIslandsBridgeValidationError(
                "internal_error",
                "operation validation failed",
            )
        }

    private fun reject(message: String): Nothing =
        throw NIBridgeSecurityError("invalid_request", message)

    @JvmStatic
    fun readGenerations(payload: JSONObject, vararg keys: String): List<Long>? {
        if (keys.none(payload::has)) return keys.map { -1L }
        return keys.map { key ->
            val sequence = strictInteger(payload.opt(key)) ?: return null
            if (sequence < 0L) return null
            sequence
        }
    }

    private fun strictInteger(value: Any?): Long? {
        val number = strictNumber(value) ?: return null
        if (number % 1.0 != 0.0 || number > Long.MAX_VALUE.toDouble()) return null
        return number.toLong()
    }

    private fun strictNumber(value: Any?): Double? =
        (value as? Number)?.toDouble()?.takeIf(Double::isFinite)

    private fun validIdentifier(value: String): Boolean =
        NIBridgeSecurity.isValidIdentifier(value)
}
