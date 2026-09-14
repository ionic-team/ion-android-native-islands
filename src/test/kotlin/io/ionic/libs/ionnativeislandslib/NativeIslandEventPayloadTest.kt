package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeIslandEventPayloadTest {
    @Test
    fun `event inputs are JSON objects and arrays rather than native collection strings`() {
        val event = nativeIslandEventPayload(
            "preview-1",
            mapOf(
                "island" to "cannot-override-host",
                "input" to mapOf(
                    "count" to 1,
                    "enabled" to true,
                    "items" to listOf(mapOf("title" to "Water"), null),
                    "optional" to null,
                ),
            ),
        )

        val input = event.getJSONObject("input")
        assertEquals(1, input.getInt("count"))
        assertTrue(input.getBoolean("enabled"))
        assertTrue(input.has("optional"))
        assertTrue(input.isNull("optional"))
        assertEquals("Water", input.getJSONArray("items").getJSONObject(0).getString("title"))
        assertTrue(input.getJSONArray("items").isNull(1))
        assertEquals("preview-1", event.getString("island"))
        assertEquals(1, JSONObject(event.toString()).getJSONObject("input").getInt("count"))
    }
}
