package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

// The core contract is compared for exact equality against the web runtime. These
// literals are pinned by the same test in TypeScript and Swift; editing any of them
// here without the coordinated bump fails four builds instead of breaking apps.
class NIBridgeContractFreezeTest {
    @Test
    fun coreContractValuesAreFrozen() {
        assertEquals(2, NIBridgeContract.PROTOCOL_VERSION)
        assertEquals("ni-core-1.0", NIBridgeContract.CONTRACT_DIGEST)
        assertEquals(16384, NIBridgeContract.MAX_REQUEST_BYTES)
        assertEquals(2097152, NIBridgeContract.MAX_RESPONSE_BYTES)
        assertEquals(64, NIBridgeContract.MAX_IDENTIFIER_BYTES)
        assertEquals(128, NIBridgeContract.MAX_COMMAND_BYTES)
        assertEquals(
            setOf(
                "invalid_request", "unknown_command", "permission_denied", "handler_failed",
                "payload_too_large", "unsupported_version", "internal_error",
            ),
            NIBridgeContract.ERRORS,
        )
        assertEquals(setOf("setBackdrop"), NIBridgeContract.COMMANDS["__page"])
        assertEquals("effects", NIBridgeContract.CAPABILITIES["__page"])
        assertEquals("effects.overlay", NIBridgeContract.PERMISSIONS["__page"])
    }
}
