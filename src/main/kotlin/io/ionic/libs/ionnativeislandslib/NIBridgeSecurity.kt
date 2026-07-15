package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject

class NIBridgeSecurityError(val code: String, override val message: String) : Exception(message)

/** Authoritative native security boundary shared by Capacitor and virtual-HTTP dispatch. */
class NIBridgeSecurity(
    private val origins: Set<String>,
    private val capabilities: Set<String>,
    private val permissions: Set<String>,
) {
    companion object {
        const val MAX_REQUEST_BYTES = NIBridgeContract.MAX_REQUEST_BYTES
        const val MAX_RESPONSE_BYTES = NIBridgeContract.MAX_RESPONSE_BYTES
        const val MAX_IDENTIFIER_BYTES = NIBridgeContract.MAX_IDENTIFIER_BYTES
        const val MAX_COMMAND_BYTES = NIBridgeContract.MAX_COMMAND_BYTES
        const val PROTOCOL_VERSION = NIBridgeContract.PROTOCOL_VERSION
        const val CONTRACT_DIGEST = NIBridgeContract.CONTRACT_DIGEST

        private val IDENTIFIER = Regex("^[A-Za-z_][A-Za-z0-9._:-]*$")
        private val COMMAND = Regex("^[A-Za-z][A-Za-z0-9._-]*$")
    }

    fun validateActivation(type: String, origin: String?, customCapability: String? = null) {
        validateToken(type, "island type", MAX_IDENTIFIER_BYTES, IDENTIFIER)
        validateOrigin(origin)
        val capability = customCapability ?: NIBridgeContract.CAPABILITIES[type] ?: "custom.$type"
        if (capability !in capabilities) deny("permission_denied", "capability '$capability' is not enabled")
    }

    fun validateCommand(
        version: Int,
        contractDigest: String,
        island: String,
        type: String,
        method: String,
        params: Map<String, Any?>,
        origin: String?,
        customCommands: Set<String>? = null,
        customCapability: String? = null,
        customPermission: String? = null,
        customCommandPermissions: Map<String, String>? = null,
    ) {
        validateVersion(version)
        validateContract(contractDigest)
        validateToken(island, "island id", MAX_IDENTIFIER_BYTES, IDENTIFIER)
        validateToken(method, "command", MAX_COMMAND_BYTES, COMMAND)
        validateActivation(type, origin, customCapability)
        val allowed = customCommands ?: NIBridgeContract.COMMANDS[type]
        if (allowed?.contains(method) != true) deny("unknown_command", "'$method' is not registered for island type '$type'")
        val permission = customCommandPermissions?.get("$type.$method")
            ?: NIBridgeContract.COMMAND_PERMISSIONS["$type.$method"]
            ?: customPermission
            ?: NIBridgeContract.PERMISSIONS[type]
            ?: "custom.$type.command"
        if (permission !in permissions) deny("permission_denied", "command '$type.$method' requires '$permission'")

        val encoded = try { JSONObject(params).toString().toByteArray(Charsets.UTF_8) }
        catch (_: Exception) { deny("invalid_request", "command params must be JSON-compatible") }
        if (encoded.size > MAX_REQUEST_BYTES) deny("payload_too_large", "payload ${encoded.size}B exceeds ${MAX_REQUEST_BYTES}B")
    }

    fun validateResponse(result: JSONObject) {
        val bytes = result.toString().toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_RESPONSE_BYTES) deny("payload_too_large", "response ${bytes}B exceeds ${MAX_RESPONSE_BYTES}B")
    }

    fun validateOperation(
        operation: String,
        payload: JSONObject,
        origin: String?,
        permission: String,
        maxBytes: Int = MAX_REQUEST_BYTES,
    ) {
        validateVersion(payload.optInt("protocolVersion", -1))
        validateContract(payload.optString("contractDigest", ""))
        validateToken(operation, "operation", MAX_COMMAND_BYTES, COMMAND)
        validateOrigin(origin)
        if (permission !in permissions) deny("permission_denied", "operation '$operation' requires '$permission'")
        val bytes = payload.toString().toByteArray(Charsets.UTF_8).size
        if (bytes > maxBytes) deny("payload_too_large", "payload ${bytes}B exceeds ${maxBytes}B")
    }

    fun validateVersion(version: Int) {
        if (version != PROTOCOL_VERSION) {
            deny("unsupported_version", "bridge protocol $version is unsupported; native expects $PROTOCOL_VERSION")
        }
    }

    fun validateContract(digest: String) {
        if (digest != CONTRACT_DIGEST) {
            deny("unsupported_version", "bridge contract digest mismatch; run cap sync with matching web and native packages")
        }
    }

    private fun validateOrigin(origin: String?) {
        if (origin.isNullOrBlank()) deny("permission_denied", "missing web origin")
        if (origin !in origins) deny("permission_denied", "origin '$origin' is not allowed")
    }

    private fun validateToken(value: String, kind: String, maxBytes: Int, regex: Regex) {
        if (value.isEmpty() || value.toByteArray(Charsets.UTF_8).size > maxBytes || !regex.matches(value)) {
            deny("invalid_request", "malformed $kind")
        }
    }

    private fun deny(code: String, message: String): Nothing = throw NIBridgeSecurityError(code, message)
}
