package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import org.json.JSONObject

/** A checked `command` for island `island`. */
internal class NIIslandCommand(
    val island: String,
    val type: String,
    val method: String,
    val params: Map<String, Any?>,
    val instance: Int?,
)

/** Where mounted islands' views go on screen: the container around the page. */
internal interface NIIslandStage {
    /** The context island views are made in. */
    val viewContext: Context

    /** Shows `view` as island `id`'s; `accessibility` applies when the island had no view on screen. */
    fun setIslandView(id: String, view: View, accessibility: NativeIslandAccessibility, protectedSurface: Boolean)

    /** Takes island `id`'s view off screen, cancelling a gesture it owns. */
    fun removeIsland(id: String)

    /** Shows island `oldId`'s view as island `newId`'s. */
    fun transferIsland(oldId: String, newId: String)

    /** Takes every island's view off screen, cancelling a gesture in progress, and forgets the layout. */
    fun removeAllIslands()
}

/**
 * The native islands of one page by id: each one's component, type, instance, pending commands and
 * last properties, as the page creates, moves, recreates and drops them. Main thread only.
 */
internal class NIMountedIslands(
    private val events: (event: String, payload: JSONObject) -> Unit,
    private val mainHandler: Handler,
    /** Where islands show; null while the page has no container. */
    private val stage: () -> NIIslandStage?,
    private val activity: () -> Activity?,
    /** Runs after an island's properties change. */
    private val propertiesChanged: () -> Unit,
) {
    /** What native holds for one island id. */
    private class Entry {
        /** The type the page first used the id with; null once the page has let the id go. */
        var type: String? = null
        var island: NativeIsland? = null

        /** The page's instance the island was created for. */
        var instance: Int? = null

        /** Commands held until the island is mounted. */
        val pending = ArrayList<NIIslandCommand>()
        var errored = false

        /** The properties last delivered, for the launch snapshot. */
        var properties: MutableMap<String, Any?>? = null

        /** Created from the launch snapshot, and the page has not sent `create` for it yet. */
        var fromSnapshot = false

        /** The portal of the island's component in the last layout accepted. */
        var portal: String? = null

        /** Forgets what the page said about the id: its type, held commands, failure and instance. */
        fun forgetPage() {
            type = null
            pending.clear()
            errored = false
            instance = null
        }

        val isEmpty: Boolean
            get() = type == null && island == null && pending.isEmpty() && !errored && instance == null &&
                properties == null && !fromSnapshot
    }

    private val entries = HashMap<String, Entry>()
    private var hostResumed = false

    val isEmpty: Boolean get() = entries.values.none { it.island != null }

    fun setViewportVisible(id: String, visible: Boolean) {
        entries[id]?.island?.setViewportVisible(visible)
    }

    fun properties(id: String): Map<String, Any?> = entries[id]?.properties?.toMap().orEmpty()

    fun setHostResumed(resumed: Boolean) {
        hostResumed = resumed
        for (island in islands()) if (resumed) island.onResume() else island.onPause()
    }

    /**
     * Mounts the islands `layout` shows and destroys the rest; the layout's components as they can
     * be shown. A component whose island cannot show keeps its place, inactive. With
     * `adoptSnapshot`, an incoming island may take over a launch snapshot island's view.
     */
    fun accept(layout: NILayout, adoptSnapshot: Boolean): List<IslandComponent> {
        transferPortalsAndSnapshotIslands(layout.components, adoptSnapshot)
        retain(layout.components.mapTo(HashSet()) { it.id })
        val accepted = layout.components.mapNotNull { component ->
            if (!registerType(component.id, component.type)) {
                reportError(component.id, "invalid_request: component type does not match its registered layout type")
                return@mapNotNull null
            }
            if (!component.active) return@mapNotNull component
            val surfaceCutouts = layout.cutouts[component.id].orEmpty()
            val unprotected = NativeIslandsRegistry.entry(component.type)?.requiresUnobscuredSurface == true &&
                (
                    component.plane != NIHostPlane.OVERLAY ||
                        layout.exclusions[component.id].orEmpty().any { it !in surfaceCutouts }
                    )
            if (unprotected) {
                reportError(
                    component.id,
                    "unsupported_surface: protected native surface is below the WebView or shown where it cannot take touches",
                )
            }
            if (unprotected || !ensureIsland(component.id, component.type)) {
                component.copy(rect = null, active = false)
            } else {
                component
            }
        }
        destroyIslandsOutside(accepted.mapTo(HashSet()) { it.id })
        for (component in accepted) entries[component.id]?.portal = component.portal
        return accepted
    }

    /** Delivers `command` to its island, or holds it until the island is mounted. */
    fun command(command: NIIslandCommand, failure: (code: String, message: String) -> Unit, complete: () -> Unit) {
        val id = command.island
        val registeredType = entries[id]?.type
        if (registeredType != null && registeredType != command.type) {
            failure("invalid_request", "component type does not match its registered layout type")
            return
        }
        commandError(id, command.type, command.method, command.params)?.let {
            failure(it.code, it.message)
            return
        }
        registerType(id, command.type)
        val entry = entry(id)
        val target = entry.island
        if (target != null) {
            try {
                deliver(id, target, command.method, command.params, command.instance)
            } catch (throwable: Throwable) {
                failIsland(id, throwable)
                failure("handler_failed", throwable.message ?: "native command handler failed")
                return
            }
        } else if (entry.errored) {
            failure("handler_failed", "native component failed to mount")
            return
        } else {
            entry.pending.add(command)
        }
        complete()
    }

    /**
     * Mounts the snapshot's islands, unless one has no registered type; the components of those mounted.
     * An island in `made` is already created with the saved properties and shows as it is; the others
     * are made. `createFailed` runs when an island throws on the saved properties; that island is dropped.
     */
    fun mountSnapshot(
        snapshot: NativeIslandsLaunchCache.Snapshot,
        made: Map<String, NativeIsland> = emptyMap(),
        createFailed: () -> Unit,
    ): List<IslandComponent> {
        if (!snapshot.entries.all { NativeIslandsRegistry.entry(it.component.type) != null }) {
            made.values.forEach(NativeIsland::onDestroy)
            return emptyList()
        }
        val components = ArrayList<IslandComponent>()
        for (saved in snapshot.entries) {
            val id = saved.component.id
            registerType(id, saved.component.type)
            val existing = made[id]
            val island = (if (existing != null) showIsland(id, saved.component.type, existing) else constructIsland(id, saved.component.type))
                ?: continue
            try {
                if (existing == null) island.create(saved.properties)
            } catch (_: Exception) {
                if (island is NativeIslandEventEmitting) island.eventSink = null
                stage()?.removeIsland(id)
                entries.remove(id)
                runCatching { island.onDestroy() }
                createFailed()
                continue
            }
            val entry = entry(id)
            entry.properties = HashMap(saved.properties)
            entry.fromSnapshot = true
            entry.portal = saved.component.portal
            components.add(saved.component)
        }
        return components
    }

    /** Forgets what the page sent but keeps the islands and their types, for the next page to adopt. */
    fun resetKeepingIslands() {
        for (entry in entries.values) {
            val type = entry.type
            entry.forgetPage()
            if (entry.island != null) entry.type = type
        }
        entries.values.removeAll { it.isEmpty }
    }

    fun destroyAll() {
        // The stage cancels a native gesture in progress before its island is destroyed.
        stage()?.removeAllIslands()
        islands().forEach(NativeIsland::onDestroy)
        entries.clear()
    }

    private fun islands(): List<NativeIsland> = entries.values.mapNotNull { it.island }

    private fun entry(id: String): Entry = entries.getOrPut(id, ::Entry)

    /** Records the first type an id is used with; false when `type` differs from it. */
    private fun registerType(id: String, type: String): Boolean {
        val entry = entry(id)
        if (entry.type == null) entry.type = type
        return entry.type == type
    }

    /** Forgets what the page said about every id outside `ids`; their islands stay until destroyed. */
    private fun retain(ids: Set<String>) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            if (id in ids) continue
            entry.forgetPage()
            if (entry.isEmpty) iterator.remove()
        }
    }

    private fun destroyIslandsOutside(liveIds: Set<String>) {
        for ((id, entry) in entries.entries.toList()) {
            val island = entry.island ?: continue
            if (id in liveIds) continue
            // Detach first so an active native gesture receives ACTION_CANCEL
            // while its component is still alive.
            stage()?.removeIsland(id)
            island.onDestroy()
            entries.remove(id)
        }
        retain(liveIds)
    }

    private fun ensureIsland(id: String, type: String): Boolean {
        val entry = entries[id]
        if (entry?.errored == true) return false
        if ((entry?.island ?: constructIsland(id, type)) == null) return false
        return deliverPending(id)
    }

    /** Makes island `id` of `type` and shows its view in place of the one it had; null after reporting a failure. */
    private fun constructIsland(id: String, type: String): NativeIsland? {
        val registration = NativeIslandsRegistry.entry(type)
        val stage = stage()
        val activity = activity()
        if (registration == null || stage == null || activity == null) {
            reportError(id, "unknown_type: $type")
            return null
        }
        val component = try {
            registration.factory(stage.viewContext, activity)
        } catch (error: Exception) {
            reportError(id, "handler_failed: factory for $type threw ${error.javaClass.simpleName.ifEmpty { "Exception" }}")
            return null
        }
        return showIsland(id, type, component)
    }

    /** Shows `component` as island `id` of `type`, in place of the view it had; null after reporting a failure. */
    private fun showIsland(id: String, type: String, component: NativeIsland): NativeIsland? {
        val registration = NativeIslandsRegistry.entry(type)
        val stage = stage()
        if (registration == null || stage == null) {
            component.onDestroy()
            reportError(id, "unknown_type: $type")
            return null
        }
        entry(id).island = component
        bindEventSink(id, component)
        stage.setIslandView(id, component.view, registration.accessibility, registration.requiresUnobscuredSurface)
        if (hostResumed) component.onResume() else component.onPause()
        return component
    }

    private fun deliverPending(id: String): Boolean {
        val entry = entries[id] ?: return true
        val commands = entry.pending.toList()
        entry.pending.clear()
        for (command in commands) {
            val target = entries[id]?.island ?: return false
            try {
                deliver(id, target, command.method, command.params, command.instance)
            } catch (throwable: Throwable) {
                failIsland(id, throwable)
                return false
            }
        }
        return true
    }

    /** Takes down the island `id` holds, which a create that failed while replacing it has already swapped in. */
    private fun failIsland(id: String, throwable: Throwable) {
        val entry = entries[id]
        val island = entry?.island
        if (entry != null && island != null) {
            entry.island = null
            runCatching {
                if (island is NativeIslandEventEmitting) island.eventSink = null
                stage()?.removeIsland(id)
            }
            runCatching { island.onDestroy() }
        }
        reportError(id, "handler_failed: ${throwable.message ?: "native command handler failed"}")
    }

    private fun bindEventSink(id: String, component: NativeIsland) {
        if (component !is NativeIslandEventEmitting) return
        component.eventSink = { event, payload ->
            val data = nativeIslandEventPayload(id, payload)
            val emit = Runnable {
                val entry = entries[id]
                if (entry?.island !== component) return@Runnable
                entry.instance?.let { data.put("instance", it) }
                events(event, data)
            }
            if (Looper.myLooper() == Looper.getMainLooper()) emit.run() else mainHandler.post(emit)
        }
    }

    private fun deliver(
        id: String,
        island: NativeIsland,
        method: String,
        properties: Map<String, Any?>,
        instance: Int?,
    ) {
        when (method) {
            "create" -> create(id, island, properties, instance!!)
            "update" -> {
                val entry = entry(id)
                (entry.properties ?: HashMap<String, Any?>().also { entry.properties = it }).putAll(properties)
                island.update(properties)
            }
            else -> throw IllegalArgumentException("unsupported native component command '$method'")
        }
        propertiesChanged()
    }

    /** Creates `island` for the page's `instance`: updates it when it is that instance's, recreates it for another. */
    private fun create(id: String, island: NativeIsland, properties: Map<String, Any?>, instance: Int) {
        val entry = entry(id)
        entry.properties = HashMap(properties)
        val previous = entry.instance
        entry.instance = instance
        // An island adopted from the launch snapshot is already created; the page's create updates it.
        if (entry.fromSnapshot) {
            entry.fromSnapshot = false
            island.update(properties)
            return
        }
        when (previous) {
            null -> island.create(properties)
            instance -> island.update(properties)
            else -> {
                if (island is NativeIslandEventEmitting) island.eventSink = null
                val replacement = constructIsland(id, entry.type!!)
                if (replacement == null) {
                    stage()?.removeIsland(id)
                    entry.island = null
                    entry.properties = null
                }
                island.onDestroy()
                replacement?.create(properties)
            }
        }
    }

    /** Fails island `id` for the page's view instance it had, or was to be created for. */
    private fun reportError(id: String, reason: String) {
        val entry = entry(id)
        // The page heeds a failure only for its current instance: the latest one it asked to create.
        val instance = entry.instance ?: entry.pending.lastOrNull { it.instance != null }?.instance
        entry.pending.clear()
        entry.instance = null
        if (entry.errored) return
        entry.errored = true
        val error = JSONObject().put("island", id).put("reason", reason)
        if (instance != null) error.put("instance", instance)
        events("islandError", error)
    }

    /** Gives an incoming island the view of a departing one it continues: same portal, or the launch snapshot's. */
    private fun transferPortalsAndSnapshotIslands(components: List<IslandComponent>, adoptSnapshot: Boolean) {
        val activeIncomingIds = components.filter { it.active }.mapTo(HashSet()) { it.id }
        val claimedDonors = HashSet<String>()
        for (component in components) {
            if (!component.active || entries[component.id]?.island != null) continue
            val candidates = entries.filter { (id, entry) ->
                entry.island != null && id !in activeIncomingIds && id !in claimedDonors && entry.type == component.type
            }.keys.sorted()
            val donorId = component.portal?.takeIf(String::isNotEmpty)
                ?.let { portal -> candidates.firstOrNull { entries[it]?.portal == portal } }
                ?: candidates.firstOrNull { adoptSnapshot && entries[it]?.fromSnapshot == true }
                ?: continue
            val donor = entries.remove(donorId) ?: continue
            val island = donor.island ?: continue
            claimedDonors.add(donorId)
            val entry = entry(component.id)
            entry.island = island
            bindEventSink(component.id, island)
            donor.type?.let { entry.type = it }
            entry.pending.addAll(0, donor.pending)
            if (donor.errored) entry.errored = true
            if (entry.instance == null) entry.instance = donor.instance
            donor.properties?.let { entry.properties = it }
            if (donor.fromSnapshot) entry.fromSnapshot = true
            entry.portal = donor.portal
            stage()?.transferIsland(donorId, component.id)
        }
    }
}
