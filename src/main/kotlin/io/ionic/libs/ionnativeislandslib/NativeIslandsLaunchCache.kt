package io.ionic.libs.ionnativeislandslib

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** The islands of the screen an app opens on, kept to show before its page has laid out. */
internal object NativeIslandsLaunchCache {
    // v1 could hold a screen the person moved to, laid out long after launch.
    private const val PREFS_NAME = "io.ionic.nativeislands.launch_cache_v2"
    private const val OLD_PREFS_NAME = "io.ionic.nativeislands.launch_cache_v1"
    private const val STORAGE_KEY = "snapshot"

    /**
     * Only layouts from the first moments after launch write the cache, and only before the person
     * touches the page: a page they moved to would show at the next launch even when the app opens
     * somewhere else. The page's first layout must come within [FIRST_LAYOUT_NANOS] of launch, since
     * a page that loads the islands with a later screen sends none before it, and the cache takes
     * layouts for [LAUNCH_WINDOW_NANOS] from that first one, while the screen settles.
     */
    private const val FIRST_LAYOUT_NANOS = 10_000_000_000L
    private const val LAUNCH_WINDOW_NANOS = 3_000_000_000L

    fun inLaunchWindow(startedNanos: Long, liveSinceNanos: Long, nowNanos: Long): Boolean =
        liveSinceNanos - startedNanos <= FIRST_LAYOUT_NANOS && nowNanos - liveSinceNanos <= LAUNCH_WINDOW_NANOS

    data class Entry(
        val component: IslandComponent,
        val properties: Map<String, Any?>,
    )

    data class Snapshot(
        val canvasColor: String?,
        val order: List<String>,
        val entries: List<Entry>,
    )

    /** The snapshot the app last saved; null when there is none to show. */
    fun load(context: Context?): Snapshot? {
        context?.deleteSharedPreferences(OLD_PREFS_NAME)
        return deserialize(context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.getString(STORAGE_KEY, null))
    }

    fun clear(context: Context?) {
        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit { remove(STORAGE_KEY) }
    }

    /** Saves the islands of `layout` that show at a fixed place, or clears the snapshot when it has none. */
    fun save(context: Context?, layout: NILayout, properties: (id: String) -> Map<String, Any?>) {
        val components = layout.components.associateBy { it.id }
        val entries = layout.order.mapNotNull { id ->
            val component = components[id] ?: return@mapNotNull null
            val rect = component.rect ?: return@mapNotNull null
            // The snapshot keeps only a square box: an island the page turns, sticks or clips is left out.
            val shaped = component.transform != null || component.sticky != null || component.clips.isNotEmpty()
            if (!component.active || shaped || component.scrollPath.isNotEmpty() || rect.width <= 0f || rect.height <= 0f) {
                return@mapNotNull null
            }
            Entry(component, properties(id))
        }
        // A launch screen without islands to show first must not show another screen's.
        val serialized = if (entries.isEmpty()) {
            null
        } else {
            serialize(Snapshot(layout.canvasColor, entries.map { it.component.id }, entries)) ?: return
        }
        val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
        prefs.edit { if (serialized == null) remove(STORAGE_KEY) else putString(STORAGE_KEY, serialized) }
    }

    fun serialize(snapshot: Snapshot): String? {
        val entriesArray = JSONArray()
        for (entry in snapshot.entries) {
            val component = entry.component
            val rect = component.rect ?: continue
            val item = JSONObject()
                .put("id", component.id)
                .put("type", component.type)
                .put("plane", component.plane.name.lowercase())
                .put("coordinateSpace", component.coordinateSpace.name.lowercase())
                .put("opacity", component.opacity.toDouble())
                .put(
                    "rect",
                    JSONObject()
                        .put("x", rect.x.toDouble())
                        .put("y", rect.y.toDouble())
                        .put("w", rect.width.toDouble())
                        .put("h", rect.height.toDouble())
                        .put(
                            "r",
                            JSONArray()
                                .put(rect.cornerRadii.topLeft.toDouble())
                                .put(rect.cornerRadii.topRight.toDouble())
                                .put(rect.cornerRadii.bottomRight.toDouble())
                                .put(rect.cornerRadii.bottomLeft.toDouble()),
                        ),
                )
                .put("properties", NativeIslandsJson.toJson(entry.properties))
            if (!component.portal.isNullOrEmpty()) item.put("portal", component.portal)
            if (!component.transitionTag.isNullOrEmpty()) item.put("transitionTag", component.transitionTag)
            entriesArray.put(item)
        }
        if (entriesArray.length() == 0) return null
        val root = JSONObject()
            .put("version", 1)
            .put("order", JSONArray(snapshot.order))
            .put("entries", entriesArray)
        if (!snapshot.canvasColor.isNullOrEmpty()) root.put("canvasColor", snapshot.canvasColor)
        return root.toString()
    }

    fun deserialize(rawJson: String?): Snapshot? {
        if (rawJson.isNullOrEmpty()) return null
        val root = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return null
        }
        if (root.optInt("version") != 1) return null
        val rawOrder = root.optJSONArray("order") ?: return null
        val rawEntries = root.optJSONArray("entries") ?: return null
        val entries = ArrayList<Entry>()
        for (index in 0 until rawEntries.length()) {
            val raw = rawEntries.optJSONObject(index) ?: continue
            val id = raw.optString("id").takeIf(String::isNotEmpty) ?: continue
            val type = raw.optString("type").takeIf(String::isNotEmpty) ?: continue
            val rawRect = raw.optJSONObject("rect") ?: continue
            if (!NIGeometryValidation.validRect(rawRect)) continue
            val component = IslandComponent(
                id = id,
                type = type,
                rect = NILayoutPayload.rectFrom(rawRect),
                interactive = false,
                active = true,
                plane = NIHostPlane.of(raw.optString("plane")),
                coordinateSpace = NICoordinateSpace.of(raw.optString("coordinateSpace")),
                opacity = raw.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
                portal = NILayoutPayload.portalFrom(raw),
                transitionTag = NILayoutPayload.transitionTagFrom(raw),
            )
            val properties = NativeIslandsJson.objectToMap(raw.optJSONObject("properties") ?: JSONObject())
            entries.add(Entry(component, properties))
        }
        if (entries.isEmpty()) return null
        val validIds = entries.mapTo(HashSet()) { it.component.id }
        val order = (0 until rawOrder.length())
            .mapNotNull { rawOrder.optString(it).takeIf(validIds::contains) }
        if (order.isEmpty()) return null
        val canvasColor = root.optString("canvasColor").takeIf(String::isNotEmpty)
        return Snapshot(canvasColor = canvasColor, order = order, entries = entries)
    }
}
