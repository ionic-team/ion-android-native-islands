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
                "map-1",
                "acme.map",
                "update",
                mapOf("value" to Any()),
            )
        }
        assertEquals("invalid_request", error.code)
    }

    @Test
    fun `operation rejects non JSON values before serialization can coerce them`() {
        val payload = JSONObject()
            .put("value", Any())
        val error = expectError {
            security.validateOperation("reset", payload)
        }
        assertEquals("invalid_request", error.code)
        assertEquals("operation payload must be JSON-compatible", error.message)
    }

    @Test
    fun `layout envelope requires exact top level collection types`() {
        val valid = JSONObject()
            .put("components", org.json.JSONArray())
            .put("order", org.json.JSONArray())
            .put("exclusions", JSONObject())
            .put("cutouts", JSONObject())
            .put("scrollContainers", org.json.JSONArray())
            .put("documentRange", 0)
        assertNull(NativeIslandsBridgeValidator.validateLayoutOperation(valid))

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
    }

    @Test
    fun `scroll offsets require finite unique coordinates and a safe sequence`() {
        val valid = JSONObject()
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
    fun `command envelope requires exact string and object types`() {
        val invalid = JSONObject()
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

    @Test
    fun `a create names the instance native keeps its view for`() {
        val create = JSONObject()
            .put("island", "map-1")
            .put("islandType", "acme.map")
            .put("method", "create")
        assertEquals(
            "command create must carry a positive integer instance",
            NativeIslandsBridgeValidator.validateCommandOperation(create)?.message,
        )
        assertEquals(
            "command create must carry a positive integer instance",
            NativeIslandsBridgeValidator.validateCommandOperation(JSONObject(create.toString()).put("instance", 0))?.message,
        )
        assertNull(NativeIslandsBridgeValidator.validateCommandOperation(create.put("instance", 2)))
        assertEquals(2, NativeIslandsBridgeValidator.commandInstance(create))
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
