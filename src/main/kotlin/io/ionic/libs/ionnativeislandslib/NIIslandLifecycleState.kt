package io.ionic.libs.ionnativeislandslib

internal data class NIPendingCommand<T>(val method: String, val payload: T, val instance: Int? = null)

internal enum class NICreation {
    CREATE,
    UPDATE,
    RECREATE,
}

internal enum class NITypeRegistration {
    REGISTERED,
    MATCHED,
    TYPE_MISMATCH,
}

internal class NIIslandLifecycleState<T> {
    private val types = LinkedHashMap<String, String>()
    private val pending = LinkedHashMap<String, MutableList<NIPendingCommand<T>>>()
    private val errored = LinkedHashSet<String>()

    private val instances = HashMap<String, Int>()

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
        types[id] = type
        return NITypeRegistration.REGISTERED
    }

    fun removeType(id: String) {
        types.remove(id)
        pending.remove(id)
        errored.remove(id)
        instances.remove(id)
    }

    fun retain(ids: Set<String>) {
        types.keys.retainAll(ids)
        pending.keys.retainAll(ids)
        errored.retainAll(ids)
        instances.keys.retainAll(ids)
    }

    fun create(id: String, instance: Int): NICreation =
        when (instances.put(id, instance)) {
            null -> NICreation.CREATE
            instance -> NICreation.UPDATE
            else -> NICreation.RECREATE
        }

    fun instance(id: String): Int? = instances[id]

    fun buffer(id: String, method: String, payload: T, instance: Int? = null) {
        pending.getOrPut(id) { mutableListOf() }
            .add(NIPendingCommand(method, payload, instance))
    }

    fun drain(id: String): List<NIPendingCommand<T>> =
        pending.remove(id)?.toList() ?: emptyList()

    fun markErrored(id: String): Boolean {
        pending.remove(id)
        instances.remove(id)
        return errored.add(id)
    }

    fun isErrored(id: String): Boolean = id in errored

    fun reset() {
        types.clear()
        pending.clear()
        errored.clear()
        instances.clear()
    }

    fun clear() = reset()
}
