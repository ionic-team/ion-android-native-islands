package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NIMotionPreflightRequestTest {
    @Test
    fun `valid request preserves exact container ids and sequence`() {
        val request = NIMotionPreflightRequest.parse(
            JSONObject()
                .put("containerIds", JSONArray(listOf("feed", "sheet")))
                .put("sequence", 42)
                .toString(),
        )

        assertEquals(setOf("feed", "sheet"), request?.containerIds)
        assertEquals(42L, request?.sequence)
    }

    @Test
    fun `invalid or duplicate container ids are rejected`() {
        assertNull(request("not an id", 1))
        assertNull(
            NIMotionPreflightRequest.parse(
                JSONObject()
                    .put("containerIds", JSONArray(listOf("feed", "feed")))
                    .put("sequence", 1)
                    .toString(),
            ),
        )
    }

    @Test
    fun `sequence must be a non-negative safe integer`() {
        assertNull(request("feed", -1))
        assertNull(request("feed", 1.5))
        assertNull(request("feed", NIInnerScrollState.MAX_SEQUENCE.toDouble() + 1.0))
    }

    @Test
    fun `injected helper is narrow and does not patch web prototypes`() {
        val source = NIMotionPreflightScript.source("token")

        assertTrue(source.contains(NIMotionPreflightScript.HELPER_NAME))
        assertTrue(source.contains(NIMotionPreflightScript.INTERFACE_NAME))
        assertTrue(source.contains("typeof window[\"${NIMotionPreflightScript.HELPER_NAME}\"]"))
        assertFalse(source.contains(".prototype"))
        assertFalse(source.contains("addEventListener"))
    }

    private fun request(
        id: String,
        sequence: Number,
    ): NIMotionPreflightRequest? =
        NIMotionPreflightRequest.parse(
            JSONObject()
                .put("containerIds", JSONArray(listOf(id)))
                .put("sequence", sequence)
                .toString(),
        )
}
