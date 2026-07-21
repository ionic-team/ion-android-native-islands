package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class NIBridgeSecurityTest {
    private val security = NIBridgeSecurity()

    @Test
    fun `registered command is accepted`() {
        security.validateCommand(
            6,
            "map-1",
            "acme.map",
            "update",
            mapOf("zoom" to 4),
        )
    }

    @Test
    fun `unknown command is rejected`() {
        val error = expectError {
            security.validateCommand(
                6,
                "map-1",
                "acme.map",
                "capture",
                emptyMap(),
            )
        }
        assertEquals("unknown_command", error.code)
    }

    @Test
    fun `non JSON command value is rejected`() {
        val error = expectError {
            security.validateCommand(
                6,
                "map-1",
                "acme.map",
                "update",
                mapOf("value" to Any()),
            )
        }
        assertEquals("invalid_request", error.code)
    }

    @Test
    fun `other protocol version is rejected`() {
        assertEquals(
            "unsupported_version",
            expectError { security.validateVersion(1) }.code,
        )
    }

    @Test
    fun `operation size is bounded`() {
        val payload = JSONObject()
            .put("protocolVersion", 6)
            .put("value", "x".repeat(64))
        assertEquals(
            "payload_too_large",
            expectError {
                security.validateOperation("applyLayout", payload, maxBytes = 32)
            }.code,
        )
    }

    @Test
    fun `operation protocol version rejects boolean coercion`() {
        val payload = JSONObject().put("protocolVersion", true)
        val error = expectError {
            security.validateOperation("reset", payload)
        }
        assertEquals("unsupported_version", error.code)
        assertEquals("bridge protocol is invalid; native expects 6", error.message)
    }

    @Test
    fun `operation protocol version rejects string coercion`() {
        val payload = JSONObject().put("protocolVersion", "1")
        assertEquals(
            "unsupported_version",
            expectError { security.validateOperation("reset", payload) }.code,
        )
    }

    @Test
    fun `operation protocol version accepts exact numeric six`() {
        security.validateOperation(
            "reset",
            JSONObject().put("protocolVersion", 6.0),
        )
    }

    @Test
    fun `operation rejects non JSON values before serialization can coerce them`() {
        val payload = JSONObject()
            .put("protocolVersion", 6)
            .put("value", Any())
        val error = expectError {
            security.validateOperation("reset", payload)
        }
        assertEquals("invalid_request", error.code)
        assertEquals("operation payload must be JSON-compatible", error.message)
    }

    @Test
    fun `frozen operation byte bound accepts exact limit and rejects next byte`() {
        val empty = JSONObject()
            .put("protocolVersion", 6)
            .put("value", "")
        val emptyBytes = empty.toString().toByteArray(Charsets.UTF_8).size
        val exact = JSONObject()
            .put("protocolVersion", 6)
            .put("value", "x".repeat(NIBridgeContract.MAX_REQUEST_BYTES - emptyBytes))
        assertEquals(
            NIBridgeContract.MAX_REQUEST_BYTES,
            exact.toString().toByteArray(Charsets.UTF_8).size,
        )
        security.validateOperation("reset", exact)

        val tooLarge = JSONObject(exact.toString())
            .put(
                "value",
                "x".repeat(NIBridgeContract.MAX_REQUEST_BYTES - emptyBytes + 1),
            )
        assertEquals(
            "payload_too_large",
            expectError { security.validateOperation("reset", tooLarge) }.code,
        )
    }

    @Test
    fun `layout envelope requires exact top level collection types`() {
        val valid = JSONObject()
            .put("protocolVersion", 6)
            .put("components", org.json.JSONArray())
            .put("order", org.json.JSONArray())
            .put("exclusions", JSONObject())
            .put("cutouts", JSONObject())
            .put("scrollContainers", org.json.JSONArray())
        assertNull(NativeIslandsBridgeValidator.validateLayoutOperation(valid))
        assertNull(
            NativeIslandsBridgeValidator.validateLayoutOperation(
                JSONObject(valid.toString()).put("motionPresentation", true),
            ),
        )

        val invalid = JSONObject(valid.toString()).put("components", JSONObject())
        val error = NativeIslandsBridgeValidator.validateLayoutOperation(invalid)
        assertEquals("invalid_request", error?.code)
        assertEquals("applyLayout components must be an array", error?.message)

        val missingCutouts = JSONObject(valid.toString()).apply { remove("cutouts") }
        val missingError = NativeIslandsBridgeValidator.validateLayoutOperation(missingCutouts)
        assertEquals("invalid_request", missingError?.code)
        assertEquals("applyLayout cutouts must be an object", missingError?.message)

        val missingScrollContainers = JSONObject(valid.toString()).apply {
            remove("scrollContainers")
        }
        val scrollError =
            NativeIslandsBridgeValidator.validateLayoutOperation(missingScrollContainers)
        assertEquals("invalid_request", scrollError?.code)
        assertEquals(
            "applyLayout scrollContainers must be an array",
            scrollError?.message,
        )

        val invalidPresentation = JSONObject(valid.toString())
            .put("motionPresentation", "true")
        val presentationError =
            NativeIslandsBridgeValidator.validateLayoutOperation(invalidPresentation)
        assertEquals("invalid_request", presentationError?.code)
        assertEquals(
            "applyLayout motionPresentation must be a boolean",
            presentationError?.message,
        )

    }

    @Test
    fun `layout envelope has a separate bounded size budget`() {
        val valid = JSONObject()
            .put("protocolVersion", 6)
            .put("components", org.json.JSONArray())
            .put("order", org.json.JSONArray())
            .put("exclusions", JSONObject())
            .put("cutouts", JSONObject())
            .put("scrollContainers", org.json.JSONArray())
            .put("padding", "x".repeat(NIBridgeContract.MAX_REQUEST_BYTES))
        assertNull(NativeIslandsBridgeValidator.validateLayoutOperation(valid))

        valid.put("padding", "x".repeat(NIBridgeContract.MAX_LAYOUT_BYTES))
        assertEquals(
            "payload_too_large",
            NativeIslandsBridgeValidator.validateLayoutOperation(valid)?.code,
        )
    }

    @Test
    fun `scroll offsets require bounded unique coordinates and a safe sequence`() {
        val valid = JSONObject()
            .put("protocolVersion", 6)
            .put("sequence", 4)
            .put(
                "offsets",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("id", "screen")
                        .put("x", -20.0)
                        .put("y", 120.5)
                        .put("timestamp", 42.0)
                        .put("velocityY", 300.0),
                ),
            )
            .put("settled", false)
        assertNull(
            NativeIslandsBridgeValidator.validateScrollOffsetsOperation(valid),
        )

        val exactCoordinateBound = JSONObject(valid.toString()).put(
            "offsets",
            org.json.JSONArray().put(
                JSONObject()
                    .put("id", "screen")
                    .put("x", NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX)
                    .put("y", -NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX),
            ),
        )
        assertNull(
            NativeIslandsBridgeValidator
                .validateScrollOffsetsOperation(exactCoordinateBound),
        )

        val beyondCoordinateBound = JSONObject(valid.toString()).put(
            "offsets",
            org.json.JSONArray().put(
                JSONObject()
                    .put("id", "screen")
                    .put(
                        "x",
                        NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX + 1.0,
                    )
                    .put("y", 0),
            ),
        )
        assertEquals(
            "scroll offset 0 has invalid coordinates",
            NativeIslandsBridgeValidator
                .validateScrollOffsetsOperation(beyondCoordinateBound)
                ?.message,
        )

        val duplicate = JSONObject(valid.toString()).put(
            "offsets",
            org.json.JSONArray()
                .put(JSONObject().put("id", "screen").put("x", 0).put("y", 1))
                .put(JSONObject().put("id", "screen").put("x", 0).put("y", 2)),
        )
        assertEquals(
            "duplicate scroll offset id 'screen'",
            NativeIslandsBridgeValidator
                .validateScrollOffsetsOperation(duplicate)
                ?.message,
        )

        val fractionalSequence = JSONObject(valid.toString()).put("sequence", 4.5)
        assertEquals(
            "applyScrollOffsets sequence must be a non-negative safe integer",
            NativeIslandsBridgeValidator
                .validateScrollOffsetsOperation(fractionalSequence)
                ?.message,
        )

        val invalidSettled = JSONObject(valid.toString()).put("settled", "false")
        assertEquals(
            "applyScrollOffsets settled must be a boolean",
            NativeIslandsBridgeValidator
                .validateScrollOffsetsOperation(invalidSettled)
                ?.message,
        )
    }

    @Test
    fun `scroll presentation requires bounded unique container ids`() {
        val valid = JSONObject()
            .put("protocolVersion", 6)
            .put("sequence", 4)
            .put("containerIds", org.json.JSONArray(listOf("screen", "sheet")))
        assertNull(NativeIslandsBridgeValidator.validateScrollPresentationOperation(valid))

        val duplicate = JSONObject(valid.toString())
            .put("containerIds", org.json.JSONArray(listOf("screen", "screen")))
        assertEquals(
            "invalid_request",
            NativeIslandsBridgeValidator.validateScrollPresentationOperation(duplicate)?.code,
        )

        val empty = JSONObject(valid.toString()).put("containerIds", org.json.JSONArray())
        assertEquals(
            "invalid_request",
            NativeIslandsBridgeValidator.validateScrollPresentationOperation(empty)?.code,
        )
    }

    @Test
    fun `command envelope requires exact string and object types`() {
        val invalid = JSONObject()
            .put("protocolVersion", 6)
            .put("island", true)
            .put("islandType", "acme.map")
            .put("method", "update")
            .put("params", JSONObject())
        val error = NativeIslandsBridgeValidator.validateCommandOperation(invalid)
        assertEquals("invalid_request", error?.code)
        assertEquals("command island must be a string", error?.message)
    }

    @Test
    fun `command params may be omitted but explicit null is not an object`() {
        val omitted = JSONObject()
            .put("protocolVersion", 6)
            .put("island", "map-1")
            .put("islandType", "acme.map")
            .put("method", "update")
        assertNull(NativeIslandsBridgeValidator.validateCommandOperation(omitted))

        val explicitNull = JSONObject(omitted.toString())
            .put("params", JSONObject.NULL)
        val error = NativeIslandsBridgeValidator.validateCommandOperation(explicitNull)
        assertEquals("invalid_request", error?.code)
        assertEquals("command params must be an object", error?.message)
    }

    private fun expectError(block: () -> Unit): NIBridgeSecurityError =
        try {
            block()
            fail("expected NIBridgeSecurityError")
            error("unreachable")
        } catch (error: NIBridgeSecurityError) {
            error
        }
}
