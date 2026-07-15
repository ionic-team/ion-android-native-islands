package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context

/**
 * Process-lifetime registry of island types. Plugins and apps register the native factory
 * plus the type's command/permission policy here; the islands controller consults it at
 * ledger and command time. Registration must precede the first web ledger that references
 * the type — anchor it in a Capacitor plugin's `load()`, a Cordova plugin's `initialize`,
 * or the app's `MainActivity.onCreate`. Late registration self-heals on the next layout
 * pass; a page whose element already degraded recovers on reload.
 */
object NativeIslandsRegistry {
    internal val factories =
        NIIslandFactoryRegistry<(Context, Activity) -> NativeIsland>()
    private val persistentTypes = HashSet<String>()

    /**
     * Register an island type. `type` is the value web elements carry (vendor-prefix custom
     * types, e.g. `"os.locationButton"`). `allowedCommands` is the native command allowlist;
     * `capability` (and `permission`, default `custom.<type>.command`) name the grants the
     * host app must add to its plugin configuration for the type to activate.
     */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun register(
        type: String,
        allowedCommands: Set<String>,
        capability: String,
        permission: String? = null,
        commandPermissions: Map<String, String> = emptyMap(),
        accessibilityOwner: String = "web",
        persistent: Boolean = false,
        factory: (Context, Activity) -> NativeIsland,
    ) {
        require(accessibilityOwner == "web" || accessibilityOwner == "native") {
            "accessibilityOwner must be \"web\" or \"native\""
        }
        factories.register(
            type, allowedCommands, capability, permission,
            commandPermissions, accessibilityOwner, factory,
        )
        if (persistent) persistentTypes.add(type)
    }

    /**
     * Mark a type's engine as surviving web-document navigation (the next page adopts the
     * same island id). Registerable independently of the factory — either order works.
     */
    @JvmStatic
    @Synchronized
    fun registerPersistentType(type: String) {
        persistentTypes.add(type)
    }

    internal fun entry(type: String): NIIslandFactoryRegistry.Entry<(Context, Activity) -> NativeIsland>? =
        factories.entry(type)

    @Synchronized
    internal fun isPersistent(type: String?): Boolean =
        type != null && persistentTypes.contains(type)
}
