package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context

enum class NativeIslandAccessibility {
    WEB,
    NATIVE,
}

object NativeIslandsRegistry {
    internal val factories =
        NIIslandFactoryRegistry<(Context, Activity) -> NativeIsland>()

    /**
     * Registers a native component type before its custom element is mounted.
     */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun register(
        componentName: String,
        accessibility: NativeIslandAccessibility = NativeIslandAccessibility.WEB,
        factory: (Context, Activity) -> NativeIsland,
    ) = register(componentName, accessibility, false, factory)

    @JvmStatic
    @Synchronized
    fun register(
        componentName: String,
        accessibility: NativeIslandAccessibility,
        requiresUnobscuredSurface: Boolean,
        factory: (Context, Activity) -> NativeIsland,
    ) {
        require(componentName.matches(Regex("^[A-Za-z_][A-Za-z0-9._:-]{0,63}$"))) {
            "componentName must be a valid native component identifier"
        }
        factories.register(
            componentName,
            accessibility,
            requiresUnobscuredSurface,
            factory,
        )
    }

    internal fun entry(
        type: String,
    ): NIIslandFactoryRegistry.Entry<(Context, Activity) -> NativeIsland>? =
        factories.entry(type)
}
