package io.ionic.libs.ionnativeislandslib

/** Process-lifetime registry whose factory and policy are replaced/read as one atomic entry. */
internal class NIIslandFactoryRegistry<F> {
    data class Entry<F>(
        val allowedCommands: Set<String>,
        val capability: String,
        /** Permission the app must grant for this type's commands (default `custom.<type>.command`). */
        val permission: String?,
        /** Per-command permission overrides, keyed `<type>.<method>`. */
        val commandPermissions: Map<String, String>,
        val accessibilityOwner: String?,
        val factory: F,
    )

    private val entries = HashMap<String, Entry<F>>()

    @Synchronized
    fun register(
        type: String,
        allowedCommands: Set<String>,
        capability: String,
        permission: String? = null,
        commandPermissions: Map<String, String> = emptyMap(),
        accessibilityOwner: String? = null,
        factory: F,
    ) {
        entries[type] = Entry(
            allowedCommands.toSet(), capability, permission,
            commandPermissions.toMap(), accessibilityOwner, factory,
        )
    }

    @Synchronized
    fun entry(type: String): Entry<F>? = entries[type]
}
