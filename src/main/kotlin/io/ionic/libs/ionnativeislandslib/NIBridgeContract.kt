// The core bridge contract, hand-written and pinned by NIBridgeContractFreezeTest.
// The web (src/contract.ts) and iOS (NIBridgeContract.swift) carry the same values;
// change any of them only as a coordinated bump across the packages. Island types carry
// their own policy through the factory registry — only the internal `__page`
// pseudo-island lives here.

package io.ionic.libs.ionnativeislandslib

internal object NIBridgeContract {
    const val PROTOCOL_VERSION = 2
    const val CONTRACT_DIGEST = "ni-core-1.0"
    const val MAX_REQUEST_BYTES = 16384
    const val MAX_RESPONSE_BYTES = 2097152
    const val MAX_IDENTIFIER_BYTES = 64
    const val MAX_COMMAND_BYTES = 128
    val ERRORS = setOf(
        "invalid_request", "unknown_command", "permission_denied", "handler_failed",
        "payload_too_large", "unsupported_version", "internal_error",
    )
    val COMMANDS: Map<String, Set<String>> = mapOf(
        "__page" to setOf("setBackdrop"),
    )
    val CAPABILITIES: Map<String, String> = mapOf(
        "__page" to "effects",
    )
    val PERMISSIONS: Map<String, String> = mapOf(
        "__page" to "effects.overlay",
    )
    val COMMAND_PERMISSIONS: Map<String, String> = emptyMap()
    val ACCESSIBILITY_OWNERS: Map<String, String> = emptyMap()
}
