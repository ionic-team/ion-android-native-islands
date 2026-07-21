package io.ionic.libs.ionnativeislandslib

internal class NIIslandFactoryRegistry<F> {
    data class Entry<F>(
        val accessibility: NativeIslandAccessibility,
        val requiresUnobscuredSurface: Boolean,
        val factory: F,
    )

    private val entries = HashMap<String, Entry<F>>()

    @Synchronized
    fun register(
        type: String,
        accessibility: NativeIslandAccessibility,
        requiresUnobscuredSurface: Boolean,
        factory: F,
    ) {
        val incoming = Entry(accessibility, requiresUnobscuredSurface, factory)
        val existing = entries[type]
        if (existing != null) {
            require(
                existing.accessibility == incoming.accessibility &&
                    existing.requiresUnobscuredSurface == incoming.requiresUnobscuredSurface,
            ) {
                "native component '$type' is already registered with different options"
            }
            return
        }
        entries[type] = incoming
    }

    @Synchronized
    fun entry(type: String): Entry<F>? = entries[type]
}
