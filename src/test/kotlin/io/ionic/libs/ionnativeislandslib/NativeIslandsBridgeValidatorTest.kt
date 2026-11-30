package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeIslandsBridgeValidatorTest {
    @Test
    fun `a command reaches an island only as create or update with JSON params`() {
        assertNull(commandError("map-1", "acme.map", "update", mapOf("zoom" to listOf(4, null))))
        assertEquals("unknown_command", commandError("map-1", "acme.map", "capture", emptyMap())?.code)
        assertEquals(
            "command params must be JSON-compatible",
            commandError("map-1", "acme.map", "update", mapOf("value" to Any()))?.message,
        )
    }

    @Test
    fun `layout envelope requires its collections`() {
        val valid = JSONObject()
            .put("components", JSONArray())
            .put("order", JSONArray())
            .put("exclusions", JSONObject())
            .put("cutouts", JSONObject())
            .put("scrollContainers", JSONArray())
        assertNull(NativeIslandsBridgeValidator.validateLayoutOperation(valid))

        val invalid = JSONObject(valid.toString()).put("components", JSONObject())
        val error = NativeIslandsBridgeValidator.validateLayoutOperation(invalid)
        assertEquals("invalid_request", error?.code)
        assertEquals("applyLayout components must be an array", error?.message)

        val missingCutouts = JSONObject(valid.toString()).apply { remove("cutouts") }
        assertEquals(
            "applyLayout cutouts must be an object",
            NativeIslandsBridgeValidator.validateLayoutOperation(missingCutouts)?.message,
        )
    }

    @Test
    fun `scroll offsets require finite unique coordinates and a safe sequence`() {
        val valid = JSONObject()
            .put("sequence", 4)
            .put("offsets", JSONArray().put(JSONObject().put("id", "screen").put("x", -20.0).put("y", 120.5)))
            .put("settled", false)
        assertNull(NativeIslandsBridgeValidator.validateScrollOffsetsOperation(valid))

        val duplicate = JSONObject(valid.toString()).put(
            "offsets",
            JSONArray()
                .put(JSONObject().put("id", "screen").put("x", 0).put("y", 1))
                .put(JSONObject().put("id", "screen").put("x", 0).put("y", 2)),
        )
        assertEquals(
            "duplicate scroll offset id 'screen'",
            NativeIslandsBridgeValidator.validateScrollOffsetsOperation(duplicate)?.message,
        )
        assertEquals(
            "applyScrollOffsets sequence must be a non-negative safe integer",
            NativeIslandsBridgeValidator.validateScrollOffsetsOperation(JSONObject(valid.toString()).put("sequence", 4.5))?.message,
        )
    }

    @Test
    fun `command params may be omitted but explicit null is not an object`() {
        val omitted = JSONObject()
            .put("island", "map-1")
            .put("islandType", "acme.map")
            .put("method", "update")
        assertNull(NativeIslandsBridgeValidator.validateCommandOperation(omitted))
        assertEquals(
            "command params must be an object",
            NativeIslandsBridgeValidator.validateCommandOperation(JSONObject(omitted.toString()).put("params", JSONObject.NULL))?.message,
        )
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

    @Test
    fun `layout generations are sent together or not at all`() {
        assertEquals(listOf(-1L, -1L), NativeIslandsBridgeValidator.readGenerations(JSONObject(), "layoutSeq", "offsetSeq"))
        assertEquals(
            listOf(3L, 2L),
            NativeIslandsBridgeValidator.readGenerations(JSONObject().put("layoutSeq", 3).put("offsetSeq", 2), "layoutSeq", "offsetSeq"),
        )
        assertNull(NativeIslandsBridgeValidator.readGenerations(JSONObject().put("layoutSeq", 3), "layoutSeq", "offsetSeq"))
    }

    @Test
    fun `numbers too large to compute with are refused`() {
        assertEquals("invalid_request", commandError("map-1", "acme.map", "update", mapOf("zoom" to 1e300))?.code)
        val offsets = JSONObject()
            .put("sequence", 4)
            .put("offsets", JSONArray().put(JSONObject().put("id", "screen").put("x", 0).put("y", 1e300)))
            .put("settled", false)
        assertEquals("invalid_request", NativeIslandsBridgeValidator.validateScrollOffsetsOperation(offsets)?.code)
    }

    @Test
    fun `command params nested too deeply to walk are refused`() {
        fun nested(depth: Int): JSONObject {
            var params = JSONObject()
            repeat(depth) { params = JSONObject().put("child", params) }
            return params
        }
        fun command(params: JSONObject) = JSONObject()
            .put("island", "map-1")
            .put("islandType", "acme.map")
            .put("method", "update")
            .put("params", params)
        assertNull(NativeIslandsBridgeValidator.validateCommandOperation(command(nested(20))))
        assertEquals(
            "command params must be JSON-compatible",
            NativeIslandsBridgeValidator.validateCommandOperation(command(nested(10_000)))?.message,
        )
    }
}
