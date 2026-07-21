package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject

internal data class NIMotionPreflightRequest(
    val containerIds: Set<String>,
    val sequence: Long,
) {
    companion object {
        private const val MAX_CONTAINER_IDS = 256
        private val IDENTIFIER = Regex("^[A-Za-z_][A-Za-z0-9._:-]*$")

        fun parse(value: String?): NIMotionPreflightRequest? {
            if (
                value == null ||
                value.toByteArray(Charsets.UTF_8).size > NIBridgeContract.MAX_REQUEST_BYTES
            ) {
                return null
            }
            val objectValue = try {
                JSONObject(value)
            } catch (_: Exception) {
                return null
            }
            val sequenceValue = objectValue.opt("sequence") as? Number ?: return null
            val numericSequence = sequenceValue.toDouble()
            if (
                !numericSequence.isFinite() ||
                numericSequence % 1.0 != 0.0 ||
                numericSequence < 0.0 ||
                numericSequence > NIInnerScrollState.MAX_SEQUENCE.toDouble()
            ) {
                return null
            }
            val values = objectValue.optJSONArray("containerIds") ?: return null
            if (values.length() > MAX_CONTAINER_IDS) return null
            val ids = LinkedHashSet<String>()
            for (index in 0 until values.length()) {
                val id = values.opt(index) as? String ?: return null
                if (
                    id.toByteArray(Charsets.UTF_8).size !in
                    1..NIBridgeContract.MAX_IDENTIFIER_BYTES ||
                    !IDENTIFIER.matches(id) ||
                    !ids.add(id)
                ) {
                    return null
                }
            }
            return NIMotionPreflightRequest(ids, numericSequence.toLong())
        }
    }
}
