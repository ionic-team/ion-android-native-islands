package io.ionic.libs.ionnativeislandslib

internal data class NIPendingCommand<T>(val method: String, val payload: T)

internal enum class NITypeRegistration {
    REGISTERED,
    MATCHED,
    TYPE_MISMATCH,
    CAPACITY_EXCEEDED,
}

internal enum class NIBufferResult {
    BUFFERED,
    PENDING_ID_LIMIT_EXCEEDED,
    PENDING_COMMAND_LIMIT_EXCEEDED,
}

internal class NIIslandLifecycleState<T> {
    private val types = LinkedHashMap<String, String>()
    private val pending = LinkedHashMap<String, MutableList<NIPendingCommand<T>>>()
    private val errored = LinkedHashSet<String>()

    companion object {
        const val MAX_TRACKED_TYPES = 256
        const val MAX_PENDING_IDS = 64
        const val MAX_PENDING_PER_ID = 32
    }

    fun type(id: String): String? = types[id]

    fun registerType(id: String, type: String): NITypeRegistration {
        val existing = types[id]
        if (existing != null) {
            return if (existing == type) {
                NITypeRegistration.MATCHED
            } else {
                NITypeRegistration.TYPE_MISMATCH
            }
        }
        if (types.size >= MAX_TRACKED_TYPES) {
            return NITypeRegistration.CAPACITY_EXCEEDED
        }
        types[id] = type
        return NITypeRegistration.REGISTERED
    }

    fun removeType(id: String) {
        types.remove(id)
        pending.remove(id)
        errored.remove(id)
    }

    fun retain(ids: Set<String>) {
        types.keys.retainAll(ids)
        pending.keys.retainAll(ids)
        errored.retainAll(ids)
    }

    fun buffer(id: String, method: String, payload: T): NIBufferResult {
        val queue = pending[id]
        if (queue == null && pending.size >= MAX_PENDING_IDS) {
            return NIBufferResult.PENDING_ID_LIMIT_EXCEEDED
        }
        if (queue != null && queue.size >= MAX_PENDING_PER_ID) {
            return NIBufferResult.PENDING_COMMAND_LIMIT_EXCEEDED
        }
        (queue ?: mutableListOf<NIPendingCommand<T>>().also { pending[id] = it })
            .add(NIPendingCommand(method, payload))
        return NIBufferResult.BUFFERED
    }

    fun drain(id: String): List<NIPendingCommand<T>> =
        pending.remove(id)?.toList() ?: emptyList()

    fun markErrored(id: String): Boolean {
        pending.remove(id)
        return errored.add(id)
    }

    fun isErrored(id: String): Boolean = id in errored

    fun reset() {
        types.clear()
        pending.clear()
        errored.clear()
    }

    fun clear() = reset()
}
