package io.ionic.libs.ionnativeislandslib

internal data class NIPendingCommandK<T>(val method: String, val payload: T)

/**
 * Main-thread-confined island identity and pre-mount command state.
 *
 * Keeping this policy outside the Capacitor bridge makes navigation/reset behavior deterministic
 * and unit-testable without Android UI objects.
 */
internal class NIIslandLifecycleState<T> {
    private val types = LinkedHashMap<String, String>()
    private val pending = LinkedHashMap<String, MutableList<NIPendingCommandK<T>>>()
    private val errored = LinkedHashSet<String>()
    private val awaitingAdoption = LinkedHashSet<String>()

    fun type(id: String): String? = types[id]

    /** Registers an id/type pair without ever allowing an existing id to change type. */
    fun registerType(id: String, type: String): Boolean {
        val existing = types[id]
        if (existing != null) return existing == type
        types[id] = type
        return true
    }

    fun removeType(id: String) {
        types.remove(id)
        pending.remove(id)
        errored.remove(id)
        awaitingAdoption.remove(id)
    }

    fun buffer(id: String, method: String, payload: T) {
        pending.getOrPut(id) { mutableListOf() }.add(NIPendingCommandK(method, payload))
    }

    fun drain(id: String): List<NIPendingCommandK<T>> = pending.remove(id)?.toList() ?: emptyList()

    /** Returns true only for the first report in the current page lifetime. */
    fun markErrored(id: String): Boolean {
        pending.remove(id)
        return errored.add(id)
    }

    fun isErrored(id: String): Boolean = id in errored

    fun markAwaitingAdoption(id: String) {
        if (id in types) awaitingAdoption.add(id)
    }

    /** Returns true once when a paused persistent island is adopted by a new ledger. */
    fun consumeAdoption(id: String): Boolean = awaitingAdoption.remove(id)

    fun isAwaitingAdoption(id: String): Boolean = id in awaitingAdoption

    /** Navigation reset keeps only explicitly persistent identities and drops all page-local work. */
    fun reset(keeping: Set<String> = emptySet()) {
        types.keys.retainAll(keeping)
        pending.clear()
        errored.clear()
        awaitingAdoption.clear()
        awaitingAdoption.addAll(keeping.filter { it in types })
    }

    fun clear() {
        types.clear()
        pending.clear()
        errored.clear()
        awaitingAdoption.clear()
    }
}
