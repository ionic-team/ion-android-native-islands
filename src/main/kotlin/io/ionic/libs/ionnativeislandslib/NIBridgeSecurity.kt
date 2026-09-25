package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

internal class NIBridgeSecurityError(
    val code: String,
    override val message: String,
) : Exception(message)

internal class NIBridgeSecurity {
    companion object {
        const val MAX_REQUEST_BYTES = NIBridgeContract.MAX_REQUEST_BYTES
        const val MAX_IDENTIFIER_BYTES = NIBridgeContract.MAX_IDENTIFIER_BYTES
        const val MAX_COMMAND_BYTES = NIBridgeContract.MAX_COMMAND_BYTES
        const val PROTOCOL_VERSION = NIBridgeContract.PROTOCOL_VERSION

        private val IDENTIFIER = Regex("^[A-Za-z_][A-Za-z0-9._:-]*$")
        private val COMMAND = Regex("^[A-Za-z][A-Za-z0-9._-]*$")
    }

    fun validateActivation(type: String) {
        validateToken(type, "native component type", MAX_IDENTIFIER_BYTES, IDENTIFIER)
    }

    fun validateCommand(
        version: Int,
        island: String,
        type: String,
        method: String,
        params: Map<String, Any?>,
    ) {
        validateVersion(version)
        validateToken(island, "native component id", MAX_IDENTIFIER_BYTES, IDENTIFIER)
        validateToken(method, "command", MAX_COMMAND_BYTES, COMMAND)
        validateActivation(type)
        if (method != "create" && method != "update") {
            deny("unknown_command", "'$method' is not a supported native component command")
        }
        if (!params.values.all { isJsonValue(it) }) {
            deny("invalid_request", "command params must be JSON-compatible")
        }
        val encoded = try {
            JSONObject(params).toString().toByteArray(Charsets.UTF_8)
        } catch (_: Exception) {
            deny("invalid_request", "command params must be JSON-compatible")
        }
        if (encoded.size > MAX_REQUEST_BYTES) {
            deny(
                "payload_too_large",
                "payload ${encoded.size}B exceeds ${MAX_REQUEST_BYTES}B",
            )
        }
    }

    fun validateOperation(
        operation: String,
        payload: JSONObject,
        maxBytes: Int = MAX_REQUEST_BYTES,
    ) {
        validateVersion(strictProtocolVersion(payload))
        validateToken(operation, "operation", MAX_COMMAND_BYTES, COMMAND)
        if (!isJsonValue(payload)) {
            deny("invalid_request", "operation payload must be JSON-compatible")
        }
        val bytes = try {
            payload.toString().toByteArray(Charsets.UTF_8).size
        } catch (_: Exception) {
            deny("invalid_request", "operation payload must be JSON-compatible")
        }
        if (bytes > maxBytes) {
            deny("payload_too_large", "payload ${bytes}B exceeds ${maxBytes}B")
        }
    }

    fun validateVersion(version: Int) {
        if (version != PROTOCOL_VERSION) {
            deny(
                "unsupported_version",
                "bridge protocol $version is unsupported; native expects $PROTOCOL_VERSION",
            )
        }
    }

    private fun strictProtocolVersion(payload: JSONObject): Int {
        val value = payload.opt("protocolVersion")
        val number = value as? Number
            ?: deny(
                "unsupported_version",
                "bridge protocol is invalid; native expects $PROTOCOL_VERSION",
            )
        val numeric = number.toDouble()
        if (
            !numeric.isFinite() ||
            numeric % 1.0 != 0.0 ||
            numeric < Int.MIN_VALUE.toDouble() ||
            numeric > Int.MAX_VALUE.toDouble()
        ) {
            deny(
                "unsupported_version",
                "bridge protocol is invalid; native expects $PROTOCOL_VERSION",
            )
        }
        return numeric.toInt()
    }

    private fun validateToken(
        value: String,
        kind: String,
        maxBytes: Int,
        expression: Regex,
    ) {
        if (
            value.isEmpty() ||
            value.toByteArray(Charsets.UTF_8).size > maxBytes ||
            !expression.matches(value)
        ) {
            deny("invalid_request", "malformed $kind")
        }
    }

    private fun isJsonValue(
        value: Any?,
        depth: Int = 0,
    ): Boolean {
        if (depth > 32) return false
        return when (value) {
            null, JSONObject.NULL -> true
            is String, is Boolean -> true
            is Number -> value.toDouble().isFinite()
            is Map<*, *> ->
                value.all { (key, child) ->
                    key is String && isJsonValue(child, depth + 1)
                }
            is Iterable<*> -> value.all { isJsonValue(it, depth + 1) }
            is Array<*> -> value.all { isJsonValue(it, depth + 1) }
            is JSONObject ->
                value.keys().asSequence().all {
                    isJsonValue(value.opt(it), depth + 1)
                }
            is JSONArray ->
                (0 until value.length()).all {
                    isJsonValue(value.opt(it), depth + 1)
                }
            else -> false
        }
    }

    private fun deny(code: String, message: String): Nothing =
        throw NIBridgeSecurityError(code, message)
}

data class NativeIslandsBridgeValidationError(
    val code: String,
    val message: String,
)

/**
 * Shared envelope validation used by the Capacitor and Cordova Android shells.
 *
 * The shells intentionally validate before reading values so JSONObject/bridge
 * coercion cannot change the contract seen by the shared controller.
 */
/**
 * What this native library can do, reported when a layout is acknowledged.
 *
 * The web package and the native binary ship separately: a server can serve
 * newer plugin JavaScript to an app whose installed library is older. So the
 * web side cannot assume a behaviour it needs; it has to be told.
 */
object NativeIslandsCapabilities {
    /**
     * Offsets captured against a layout that is still in flight are held until
     * that layout is installed, rather than dropped for naming containers this
     * library has not heard of yet. A web runtime that sees this may stop
     * waiting for each layout to be acknowledged before sending a sample.
     */
    const val HELD_OFFSETS = "heldOffsets"

    /**
     * An island whose coordinates start at the viewport may also sit inside a
     * scrolling pane, which is what a pane pinned to the viewport produces.
     * Libraries before this one refused that combination and failed the whole
     * layout, so the web side has to know before it builds one. That is why
     * this is reported when a session starts, not when a layout is accepted.
     */
    const val VIEWPORT_SCROLL_PATHS = "viewportScrollPaths"
    const val CANVAS_COLOR = "canvasColor"

    /** Reported when a session starts, before any layout exists. */
    @JvmStatic
    fun sessionCapabilities(): JSONObject =
        JSONObject()
            .put(HELD_OFFSETS, true)
            .put(VIEWPORT_SCROLL_PATHS, true)
            .put(CANVAS_COLOR, true)

    @JvmStatic
    fun layoutAcknowledgement(): JSONObject = JSONObject().put(HELD_OFFSETS, true)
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
            security.validateOperation(
                "applyLayout",
                payload,
                maxBytes = NIBridgeContract.MAX_LAYOUT_BYTES,
            )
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
                if (
                    documentRange == null ||
                    documentRange < 0.0 ||
                    documentRange > NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX
                ) {
                    reject("applyLayout documentRange must be a safe non-negative number")
                }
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
            security.validateOperation("applyScrollOffsets", payload)
            val sequence = strictInteger(payload.opt("sequence"))
            if (sequence == null || sequence < 0 || sequence > NIInnerScrollState.MAX_SEQUENCE) {
                reject("applyScrollOffsets sequence must be a non-negative safe integer")
            }
            val offsets = payload.opt("offsets") as? JSONArray
                ?: reject("applyScrollOffsets offsets must be an array")
            if (offsets.length() > 256) reject("too many scroll offsets")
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
        }

    @JvmStatic
    fun validateCommandOperation(
        payload: JSONObject,
    ): NativeIslandsBridgeValidationError? =
        validate {
            security.validateOperation("command", payload)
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
        }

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

    /**
     * Reads generation counters, or null when they are malformed. Absent
     * together means a producer older than these fields and yields -1, which
     * the scene accepts as ungenerationed. Present means every named key must
     * be a non-negative safe integer, so a partial set cannot read as that
     * sentinel and disable ordering without anyone noticing.
     */
    @JvmStatic
    fun readGenerations(payload: JSONObject, vararg keys: String): List<Long>? {
        if (keys.none(payload::has)) return keys.map { -1L }
        return keys.map { key ->
            val sequence = strictInteger(payload.opt(key)) ?: return null
            if (sequence < 0L || sequence > NIInnerScrollState.MAX_SEQUENCE) return null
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
        value.toByteArray(Charsets.UTF_8).size in 1..NIBridgeContract.MAX_IDENTIFIER_BYTES &&
            value.matches(Regex("^[A-Za-z_][A-Za-z0-9._:-]*$"))
}
