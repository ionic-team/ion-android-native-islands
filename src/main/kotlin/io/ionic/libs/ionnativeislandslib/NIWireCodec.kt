package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

/** Canonical JSON for byte-addressed bridge paths and golden-vector parity tests. */
internal object NIWireCodec {
    fun decode(value: String): Any = when (val parsed = org.json.JSONTokener(value).nextValue()) {
        null -> JSONObject.NULL
        else -> parsed
    }

    fun encodeToString(value: Any?): String = buildString { appendValue(value) }

    private fun StringBuilder.appendValue(value: Any?) {
        when (value) {
            null, JSONObject.NULL -> append("null")
            is String -> append(JSONObject.quote(value))
            is Boolean -> append(if (value) "true" else "false")
            is Number -> append(JSONObject.numberToString(value))
            is JSONObject -> {
                append('{')
                val keys = value.keys().asSequence().toList().sorted()
                keys.forEachIndexed { index, key ->
                    if (index > 0) append(',')
                    append(JSONObject.quote(key)).append(':')
                    appendValue(value.opt(key))
                }
                append('}')
            }
            is JSONArray -> {
                append('[')
                for (index in 0 until value.length()) {
                    if (index > 0) append(',')
                    appendValue(value.opt(index))
                }
                append(']')
            }
            is Map<*, *> -> {
                append('{')
                val entries = value.entries.map {
                    (it.key as? String ?: throw IllegalArgumentException("wire object keys must be strings")) to it.value
                }.sortedBy { it.first }
                entries.forEachIndexed { index, (key, item) ->
                    if (index > 0) append(',')
                    append(JSONObject.quote(key)).append(':')
                    appendValue(item)
                }
                append('}')
            }
            is Iterable<*> -> {
                append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) append(',')
                    appendValue(item)
                }
                append(']')
            }
            else -> throw IllegalArgumentException("wire value is not JSON-compatible: ${value.javaClass.name}")
        }
    }
}
