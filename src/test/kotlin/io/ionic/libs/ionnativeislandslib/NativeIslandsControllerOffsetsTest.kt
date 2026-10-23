package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeIslandsControllerOffsetsTest {
    private val controller = NativeIslandsController { _, _ -> }

    @Test
    fun `future offsets keep the newest generation and final settled sample`() {
        hold(layoutSeq = 8, sequence = 10, y = 100f, settled = false)
        hold(layoutSeq = 9, sequence = 11, y = 200f, settled = false)
        hold(layoutSeq = 8, sequence = 12, y = 150f, settled = true)
        hold(layoutSeq = 9, sequence = 10, y = 999f, settled = true)
        hold(layoutSeq = 9, sequence = 13, y = 240f, settled = true)

        val pending = requireNotNull(readField("pendingOffsets"))
        assertEquals(9L, readField(pending, "layoutSeq"))
        assertEquals(13L, readField(pending, "sequence"))
        assertEquals(true, readField(pending, "settled"))
        assertEquals(
            240f,
            (readField(pending, "offsets") as List<*>).single().let { (it as NIScrollOffset).y },
        )
    }

    @Test
    fun `receiveDirect applies layout and command synchronously and replies with acknowledgement or error`() {
        val replies = ArrayList<org.json.JSONObject>()
        NativeIslandsController.withDirectReply(
            reply = { replies.add(org.json.JSONObject(it)) },
        ) {
            controller.receiveScrollOffsets(
                """
                {
                  "id": 7,
                  "operation": "applyLayout",
                  "payload": {
                    "protocolVersion": 9,
                    "components": [],
                    "order": [],
                    "exclusions": {},
                    "cutouts": {},
                    "scrollContainers": [],
                    "documentRange": 0,
                    "layoutSeq": 1,
                    "offsetSeq": 1,
                    "sentAt": 120.5
                  }
                }
                """.trimIndent(),
            )
        }
        assertEquals(1, replies.size)
        assertEquals(7L, replies[0].getLong("id"))
        assertEquals(true, replies[0].getJSONObject("result").getBoolean("heldOffsets"))

        controller.receiveDirect(
            """
            {
              "id": 8,
              "operation": "command",
              "payload": {
                "protocolVersion": 9,
                "island": "card-1",
                "islandType": "charm-preview",
                "method": "create",
                "params": {"title": "Comeback"},
                "instance": 1
              }
            }
            """.trimIndent(),
        ) { replies.add(org.json.JSONObject(it)) }
        assertEquals(2, replies.size)
        assertEquals(8L, replies[1].getLong("id"))
        assertEquals(false, replies[1].has("error"))

        controller.receiveDirect(
            """
            {
              "id": 9,
              "operation": "command",
              "payload": {
                "protocolVersion": 9,
                "island": "card-1",
                "islandType": "wrong-type",
                "method": "update",
                "params": {}
              }
            }
            """.trimIndent(),
        ) { replies.add(org.json.JSONObject(it)) }
        assertEquals(3, replies.size)
        assertEquals(9L, replies[2].getLong("id"))
        assertEquals("invalid_request", replies[2].getJSONObject("error").getString("code"))
    }

    private fun hold(layoutSeq: Long, sequence: Long, y: Float, settled: Boolean) {
        NativeIslandsController::class.java
            .getDeclaredMethod(
                "holdOffsets",
                Long::class.javaPrimitiveType!!,
                Long::class.javaPrimitiveType!!,
                List::class.java,
                Boolean::class.javaPrimitiveType!!,
                Float::class.javaObjectType,
            ).apply { isAccessible = true }
            .invoke(
                controller,
                layoutSeq,
                sequence,
                listOf(NIScrollOffset("screen", 0f, y)),
                settled,
                null,
            )
    }

    private fun readField(name: String): Any? {
        val field = NativeIslandsController::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(controller)
    }

    private fun readField(target: Any, name: String): Any? {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(target)
    }
}
