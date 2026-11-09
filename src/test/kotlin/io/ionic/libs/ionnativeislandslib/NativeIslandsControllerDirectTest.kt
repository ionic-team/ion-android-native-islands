package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NativeIslandsControllerDirectTest {
    private val controller = NativeIslandsController { _, _ -> }

    @Test
    fun `direct operations are applied synchronously and answered by id`() {
        val replies = ArrayList<JSONObject>()
        fun send(message: String) = controller.receiveDirect(message) { replies.add(JSONObject(it)) }
        send(
            """
            {
              "id": 7,
              "operation": "applyLayout",
              "payload": {
                "components": [],
                "order": [],
                "exclusions": {},
                "cutouts": {},
                "scrollContainers": [],
                "layoutSeq": 1,
                "offsetSeq": 1,
                "sentAt": 120.5
              }
            }
            """.trimIndent(),
        )
        assertEquals(1, replies.size)
        assertEquals(7L, replies[0].getLong("id"))
        assertEquals(true, replies[0].getJSONObject("result").getBoolean("heldOffsets"))

        send(
            """
            {
              "id": 8,
              "operation": "command",
              "payload": {
                "island": "card-1",
                "islandType": "app-preview",
                "method": "create",
                "params": {"title": "Title"},
                "instance": 1
              }
            }
            """.trimIndent(),
        )
        assertEquals(8L, replies[1].getLong("id"))
        assertFalse(replies[1].has("error"))

        send(
            """
            {
              "id": 9,
              "operation": "command",
              "payload": {
                "island": "card-1",
                "islandType": "wrong-type",
                "method": "update",
                "params": {}
              }
            }
            """.trimIndent(),
        )
        assertEquals(9L, replies[2].getLong("id"))
        assertEquals("invalid_request", replies[2].getJSONObject("error").getString("code"))
    }
}
