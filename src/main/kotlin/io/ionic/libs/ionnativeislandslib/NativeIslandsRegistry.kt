package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context

enum class NativeIslandAccessibility {
    WEB,
    NATIVE,
}

object NativeIslandsRegistry {
    internal data class Entry(
        val accessibility: NativeIslandAccessibility,
        val requiresUnobscuredSurface: Boolean,
        val factory: (Context, Activity) -> NativeIsland,
    )

    private val entries = HashMap<String, Entry>()

    /** Registers a native component type before its custom element is mounted. */
    @JvmStatic
    @JvmOverloads
    fun register(
        componentName: String,
        accessibility: NativeIslandAccessibility = NativeIslandAccessibility.WEB,
        factory: (Context, Activity) -> NativeIsland,
    ) = register(componentName, accessibility, false, factory)

    /** Registering a name again replaces its factory; it must repeat the same options. */
    @JvmStatic
    @Synchronized
    fun register(
        componentName: String,
        accessibility: NativeIslandAccessibility,
        requiresUnobscuredSurface: Boolean,
        factory: (Context, Activity) -> NativeIsland,
    ) {
        require(validIdentifier(componentName)) {
            "componentName must be a valid native component identifier"
        }
        val existing = entries[componentName]
        require(
            existing == null ||
                existing.accessibility == accessibility &&
                existing.requiresUnobscuredSurface == requiresUnobscuredSurface,
        ) {
            "native component '$componentName' is already registered with different options"
        }
        entries[componentName] = Entry(accessibility, requiresUnobscuredSurface, factory)
    }

    /**
     * Removes [componentName] while it still makes [factory], so a registration made since stays.
     * A factory that holds onto its host, such as a plugin instance, is unregistered when the host goes.
     */
    @JvmStatic
    @Synchronized
    fun unregister(
        componentName: String,
        factory: (Context, Activity) -> NativeIsland,
    ) {
        if (entries[componentName]?.factory === factory) entries.remove(componentName)
    }

    /**
     * Makes a registered component for a native host that places it itself and owns its
     * lifecycle. Null when nothing is registered under the name.
     */
    @JvmStatic
    fun make(
        componentName: String,
        context: Context,
        activity: Activity,
    ): NativeIsland? = entry(componentName)?.factory?.invoke(context, activity)

    @Synchronized
    internal fun entry(type: String): Entry? = entries[type]
}
