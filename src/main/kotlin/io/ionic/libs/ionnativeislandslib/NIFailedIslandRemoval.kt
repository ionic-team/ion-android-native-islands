package io.ionic.libs.ionnativeislandslib

internal object NIFailedIslandRemoval {
    fun <T : Any> remove(
        values: MutableMap<String, T>,
        id: String,
        expected: T,
        beforeDestroy: (T) -> Unit,
        destroy: (T) -> Unit,
    ): Boolean {
        if (values[id] !== expected) return false
        values.remove(id)
        runCatching { beforeDestroy(expected) }
        runCatching { destroy(expected) }
        return true
    }
}
