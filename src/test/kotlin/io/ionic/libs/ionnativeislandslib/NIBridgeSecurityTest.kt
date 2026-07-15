package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NIBridgeSecurityTest {
    @Test
    fun canonicalWireGoldenVectorsMatch() {
        for (vector in NIGoldenVectors.ALL) {
            assertEquals(vector.canonical, NIWireCodec.encodeToString(NIWireCodec.decode(vector.input)))
        }
    }

    private fun subject(permissions: Set<String> = setOf("map.control", "layout.control")) =
        NIBridgeSecurity(
            origins = setOf("https://localhost"),
            capabilities = setOf("maps"),
            permissions = permissions,
        )

    @Test fun acceptsRegisteredCommand() {
        subject().validateCommand(2, NIBridgeSecurity.CONTRACT_DIGEST, "map-1", "map", "setCamera", mapOf("lat" to 1), "https://localhost", setOf("create", "setCamera", "panTo"), "maps", "map.control")
    }

    @Test fun rejectsOriginPermissionUnknownCommandAndOversizedPayload() {
        assertCode("permission_denied") {
            subject().validateCommand(2, NIBridgeSecurity.CONTRACT_DIGEST, "map-1", "map", "setCamera", emptyMap(), "https://evil.example", setOf("create", "setCamera", "panTo"), "maps", "map.control")
        }
        assertCode("permission_denied") {
            subject(emptySet()).validateCommand(2, NIBridgeSecurity.CONTRACT_DIGEST, "map-1", "map", "setCamera", emptyMap(), "https://localhost", setOf("create", "setCamera", "panTo"), "maps", "map.control")
        }
        assertCode("unknown_command") {
            subject().validateCommand(2, NIBridgeSecurity.CONTRACT_DIGEST, "map-1", "map", "erase", emptyMap(), "https://localhost", setOf("create", "setCamera", "panTo"), "maps", "map.control")
        }
        assertCode("payload_too_large") {
            subject().validateCommand(
                2, NIBridgeSecurity.CONTRACT_DIGEST, "map-1", "map", "setCamera",
                mapOf("blob" to "x".repeat(NIBridgeSecurity.MAX_REQUEST_BYTES)), "https://localhost", setOf("create", "setCamera", "panTo"), "maps", "map.control")
        }
    }

    @Test fun operationGateUsesSamePolicy() {
        subject().validateOperation(
            "applyLayout", JSONObject().put("protocolVersion", 2)
                .put("contractDigest", NIBridgeSecurity.CONTRACT_DIGEST)
                .put("components", org.json.JSONArray()),
            "https://localhost", "layout.control")
        assertCode("permission_denied") {
            subject(emptySet()).validateOperation(
                "applyLayout", JSONObject().put("protocolVersion", 2)
                    .put("contractDigest", NIBridgeSecurity.CONTRACT_DIGEST),
                "https://localhost", "layout.control")
        }
        assertCode("unsupported_version") {
            subject().validateCommand(2, "stale", "map-1", "map", "setCamera", emptyMap(), "https://localhost", setOf("create", "setCamera", "panTo"), "maps", "map.control")
        }
    }

    @Test fun customFactoryPolicyAndResponseLimitsFailClosed() {
        val custom = NIBridgeSecurity(
            origins = setOf("https://localhost"),
            capabilities = setOf("custom.fixture"),
            permissions = setOf("custom.fixture.command"),
        )
        custom.validateCommand(
            2, NIBridgeSecurity.CONTRACT_DIGEST, "fixture-1", "fixture", "setTheme",
            emptyMap(), "https://localhost", setOf("create", "setTheme"), "custom.fixture",
        )
        assertCode("unknown_command") {
            custom.validateCommand(
                2, NIBridgeSecurity.CONTRACT_DIGEST, "fixture-1", "fixture", "erase",
                emptyMap(), "https://localhost", setOf("create", "setTheme"), "custom.fixture",
            )
        }
        assertCode("invalid_request") {
            custom.validateCommand(
                2, NIBridgeSecurity.CONTRACT_DIGEST, "bad id!", "fixture", "create",
                emptyMap(), "https://localhost", setOf("create"), "custom.fixture",
            )
        }
        assertCode("payload_too_large") {
            custom.validateResponse(
                JSONObject().put("value", "x".repeat(NIBridgeSecurity.MAX_RESPONSE_BYTES)),
            )
        }
    }

    private fun assertCode(code: String, action: () -> Unit) {
        try {
            action()
            throw AssertionError("expected $code")
        } catch (error: NIBridgeSecurityError) {
            assertEquals(code, error.code)
        }
    }
}
