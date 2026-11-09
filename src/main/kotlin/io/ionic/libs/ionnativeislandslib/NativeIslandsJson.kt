package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

/** Converts between bridge JSON and the plain maps and lists islands receive. */
internal object NativeIslandsJson {
    /** Nested objects become maps, arrays lists, and JSON null null. */
    fun objectToMap(value: JSONObject): Map<String, Any?> {
        val result = HashMap<String, Any?>()
        for (key in value.keys()) result[key] = fromJson(value.opt(key))
        return result
    }

    private fun fromJson(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> objectToMap(value)
        is JSONArray -> List(value.length()) { fromJson(value.opt(it)) }
        else -> value
    }

    fun toJson(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply {
            value.forEach { (key, item) -> put(key.toString(), toJson(item)) }
        }
        is Iterable<*> -> JSONArray().apply { value.forEach { put(toJson(it)) } }
        else -> value
    }
}

internal fun nativeIslandEventPayload(id: String, payload: Map<String, Any?>): JSONObject =
    (NativeIslandsJson.toJson(payload) as JSONObject).put("island", id)
