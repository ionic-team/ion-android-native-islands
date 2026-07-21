// The core bridge contract, hand-written and pinned by NIBridgeContractFreezeTest.
// The web (src/contract.ts) and iOS (NIBridgeContract.swift) carry the same values;
// change any of them only as a coordinated bump across the packages.

package io.ionic.libs.ionnativeislandslib

internal object NIBridgeContract {
    const val PROTOCOL_VERSION = 6
    const val MAX_REQUEST_BYTES = 16384
    const val MAX_LAYOUT_BYTES = 1_048_576
    const val MAX_IDENTIFIER_BYTES = 64
    const val MAX_COMMAND_BYTES = 128
    const val MAX_COORDINATE_MAGNITUDE_CSS_PX = 16_777_216.0
    const val MAX_SIZE_CSS_PX = 65_536.0
    const val MAX_RADIUS_CSS_PX = 65_536.0
    val ERRORS = setOf(
        "invalid_request", "unknown_command", "handler_failed",
        "payload_too_large", "unsupported_version", "internal_error",
    )
}
