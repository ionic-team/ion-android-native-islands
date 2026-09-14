package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

internal fun nativeIslandEventPayload(id: String, payload: Map<String, Any?>): JSONObject =
    (nativeIslandJsonValue(payload) as JSONObject).put("island", id)

private fun nativeIslandJsonValue(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is Map<*, *> -> JSONObject().apply {
        value.forEach { (key, item) -> put(key.toString(), nativeIslandJsonValue(item)) }
    }
    is List<*> -> JSONArray().apply {
        value.forEach { put(nativeIslandJsonValue(it)) }
    }
    else -> value
}

class NativeIslandsController(
    private val events: (event: String, payload: JSONObject) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val security = NIBridgeSecurity()
    private val islands = HashMap<String, NativeIsland>()
    private val initializedIslands = HashSet<String>()
    private val lifecycle = NIIslandLifecycleState<Map<String, Any?>>()
    private var container: NativeIslandsContainer? = null
    private var webViewRef = WeakReference<WebView>(null)
    private var activityRef = WeakReference<Activity>(null)
    private var hostResumed = false

    fun bind(webView: WebView?, activity: Activity?) {
        if (webView != null) webViewRef = WeakReference(webView)
        if (activity != null) activityRef = WeakReference(activity)
    }

    fun ensureContainer() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::ensureContainer)
            return
        }
        if (container != null) return
        val webView = webViewRef.get() ?: return
        val parent = webView.parent as? ViewGroup ?: return
        val newContainer = NativeIslandsContainer(webView.context)
        val index = parent.indexOfChild(webView)
        val layoutParams = webView.layoutParams
        parent.removeView(webView)
        newContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        parent.addView(newContainer, index, layoutParams)
        newContainer.attach(webView)
        newContainer.onIslandVisibility = { id, visible ->
            islands[id]?.setViewportVisible(visible)
        }
        container = newContainer
        NativeIslandsScenes.register(webView, newContainer)
    }

    @Suppress("UNUSED_PARAMETER")
    fun validateLayout(
        components: JSONArray,
        order: JSONArray,
        exclusions: JSONObject,
        cutouts: JSONObject,
        scrollContainers: JSONArray,
        documentRange: Float = 0f,
    ): String? {
        if (components.length() > 256) return "too many components"
        if (order.length() > 256) return "too many paint-order entries"
        if (!documentRange.isFinite() || documentRange < 0f) return "invalid document range"
        val scrollContainerPaths = validateScrollContainers(scrollContainers)
            .let { result ->
                if (result.error != null) return result.error
                result.paths
        }
        val ids = HashSet<String>()
        val activeIds = HashSet<String>()
        val componentMotionDependencies = HashMap<String, Set<String>>()
        for (index in 0 until components.length()) {
            val component =
                components.optJSONObject(index) ?: return "component $index must be an object"
            val id =
                component.opt("id") as? String
                    ?: return "component $index has an invalid id"
            val type =
                component.opt("type") as? String
                    ?: return "component $index has an invalid type"
            if (!validIdentifier(id)) return "component $index has an invalid id"
            if (!validIdentifier(type)) return "component $index has an invalid type"
            if (!ids.add(id)) return "duplicate component id '$id'"
            val active =
                component.opt("active") as? Boolean
                    ?: return "component '$id' active must be a boolean"
            if (component.opt("interactive") !is Boolean) {
                return "component '$id' interactive must be a boolean"
            }
            val plane =
                component.opt("plane") as? String
                    ?: return "component '$id' plane must be a string"
            if (plane != "underlay" && plane != "overlay") {
                return "component '$id' has an invalid plane"
            }
            val coordinateSpace =
                component.opt("coordinateSpace") as? String
                    ?: return "component '$id' coordinateSpace must be a string"
            if (coordinateSpace != "document" && coordinateSpace != "viewport") {
                return "component '$id' has an invalid coordinateSpace"
            }
            val scrollPath = validatePath(component.opt("scrollPath"), "component '$id' scrollPath")
                .let { result ->
                    if (result.error != null) return result.error
                    result.ids
                }
            validateTopologyPath(scrollPath, scrollContainerPaths, "component '$id' scrollPath")
                ?.let { return it }
            if (coordinateSpace == "viewport" && scrollPath.isNotEmpty()) {
                return "component '$id' viewport coordinateSpace requires an empty scrollPath"
            }
            val motionDependencies =
                validatePath(
                    component.opt("motionDependencies"),
                    "component '$id' motionDependencies",
                    MAX_MOTION_DEPENDENCIES,
                ).let { result ->
                    if (result.error != null) return result.error
                    result.ids
                }
            val unknownDependency =
                motionDependencies.firstOrNull { it !in scrollContainerPaths }
            if (unknownDependency != null) {
                return "component '$id' motionDependencies references unknown scroll container '$unknownDependency'"
            }
            if (!motionDependencies.containsAll(scrollPath)) {
                return "component '$id' motionDependencies must include its scrollPath"
            }
            componentMotionDependencies[id] = motionDependencies.toSet()
            if (!component.has("rect")) return "component '$id' must include rect"
            if (component.isNull("rect")) {
                if (active) return "active component '$id' must include a valid rect"
            } else {
                val rect =
                    component.optJSONObject("rect")
                        ?: return "component '$id' rect must be an object"
                if (!NIGeometryValidation.validRect(rect)) {
                    return "component '$id' has an invalid rect"
                }
            }
            if (active) activeIds.add(id)
        }
        val ordered = HashSet<String>()
        for (index in 0 until order.length()) {
            val id =
                order.opt(index) as? String
                    ?: return "paint order entry $index must be a component id"
            if (id !in ids) return "paint order references unknown component '$id'"
            if (!ordered.add(id)) return "duplicate paint-order component '$id'"
        }
        if (ordered != activeIds) {
            return "paint order must contain every active component and no inactive components"
        }
        validateRegions(
            "exclusion",
            exclusions,
            ids,
            scrollContainerPaths,
            componentMotionDependencies,
        )?.let { return it }
        validateRegions(
            "cutout",
            cutouts,
            ids,
            scrollContainerPaths,
            componentMotionDependencies,
        )?.let { return it }
        return null
    }

    private fun validateRegions(
        name: String,
        values: JSONObject,
        componentIds: Set<String>,
        scrollContainerPaths: Map<String, List<String>>,
        componentMotionDependencies: Map<String, Set<String>>,
    ): String? {
        var ownerCount = 0
        val keys = values.keys()
        while (keys.hasNext()) {
            ownerCount += 1
            if (ownerCount > 256) return "too many $name owners"
            val id = keys.next()
            if (id !in componentIds) return "${name}s reference unknown component '$id'"
            val regions =
                values.optJSONArray(id) ?: return "${name}s for '$id' must be an array"
            if (regions.length() > 256) return "too many ${name}s for '$id'"
            for (index in 0 until regions.length()) {
                val region =
                    regions.optJSONObject(index)
                        ?: return "$name $index for '$id' must be an object"
                val rect =
                    region.optJSONObject("rect")
                        ?: return "$name $index for '$id' rect must be an object"
                if (!NIGeometryValidation.validRect(rect)) {
                    return "$name $index for '$id' has an invalid rect"
                }
                val coordinateSpace =
                    region.opt("coordinateSpace") as? String
                        ?: return "$name $index for '$id' coordinateSpace must be a string"
                if (coordinateSpace != "document" && coordinateSpace != "viewport") {
                    return "$name $index for '$id' has an invalid coordinateSpace"
                }
                val scrollPath =
                    validatePath(
                        region.opt("scrollPath"),
                        "$name $index for '$id' scrollPath",
                    ).let { result ->
                        if (result.error != null) return result.error
                        result.ids
                    }
                validateTopologyPath(
                    scrollPath,
                    scrollContainerPaths,
                    "$name $index for '$id' scrollPath",
                )?.let { return it }
                if (coordinateSpace == "viewport" && scrollPath.isNotEmpty()) {
                    return "$name $index for '$id' viewport coordinateSpace requires an empty scrollPath"
                }
                if (!componentMotionDependencies[id].orEmpty().containsAll(scrollPath)) {
                    return "component '$id' motionDependencies must include its $name scrollPath"
                }
            }
        }
        return null
    }

    fun applyLayout(
        components: JSONArray,
        order: JSONArray,
        exclusions: JSONObject,
        cutouts: JSONObject,
        scrollContainers: JSONArray,
        documentRange: Float = 0f,
        failure: (code: String, message: String) -> Unit = { _, _ -> },
        complete: () -> Unit = {},
    ) {
        val parsedComponents = ArrayList<IslandComponent>()
        for (index in 0 until components.length()) {
            val value = components.getJSONObject(index)
            parsedComponents.add(
                IslandComponent(
                    id = value.getString("id"),
                    type = value.getString("type"),
                    rect = rectFrom(value.optJSONObject("rect")),
                    interactive = value.optBoolean("interactive"),
                    active = value.optBoolean("active"),
                    scrollPath = stringList(value.getJSONArray("scrollPath")),
                    motionDependencies =
                        stringList(value.getJSONArray("motionDependencies")).toSet(),
                    plane =
                        if (value.getString("plane") == "overlay") {
                            NIHostPlane.OVERLAY
                        } else {
                            NIHostPlane.UNDERLAY
                        },
                    coordinateSpace =
                        if (value.getString("coordinateSpace") == "viewport") {
                            NICoordinateSpace.VIEWPORT
                        } else {
                            NICoordinateSpace.DOCUMENT
                        },
                ),
            )
        }
        val parsedOrder = ArrayList<String>()
        for (index in 0 until order.length()) parsedOrder.add(order.getString(index))
        val parsedExclusions = parseRegions(exclusions)
        val parsedCutouts = parseRegions(cutouts)
        val parsedScrollContainers = ArrayList<NIScrollContainer>()
        for (index in 0 until scrollContainers.length()) {
            val value = scrollContainers.getJSONObject(index)
            parsedScrollContainers.add(
                NIScrollContainer(
                    id = value.getString("id"),
                    rect = requireNotNull(rectFrom(value.optJSONObject("rect"))),
                    contentWidth = value.getDouble("contentWidth").toFloat(),
                    contentHeight = value.getDouble("contentHeight").toFloat(),
                    offsetX = value.getDouble("offsetX").toFloat(),
                    offsetY = value.getDouble("offsetY").toFloat(),
                    scrollPath = stringList(value.getJSONArray("scrollPath")),
                    viewportFixed = value.optBoolean("viewportFixed", false),
                ),
            )
        }

        mainHandler.post {
            ensureContainer()
            if (
                parsedComponents.any { it.active && it.rect != null } &&
                !hasUsableContainer()
            ) {
                failure(
                    "internal_error",
                    "Native Islands could not install its native host because the WebView is not attached.",
                )
                return@post
            }
            lifecycle.retain(parsedComponents.mapTo(HashSet()) { it.id })
            val accepted = ArrayList<IslandComponent>()
            for (component in parsedComponents) {
                when (lifecycle.registerType(component.id, component.type)) {
                    NITypeRegistration.REGISTERED,
                    NITypeRegistration.MATCHED,
                    -> Unit
                    NITypeRegistration.TYPE_MISMATCH -> {
                        reportError(
                            component.id,
                            "invalid_request: component type does not match its registered layout type",
                        )
                        continue
                    }
                    NITypeRegistration.CAPACITY_EXCEEDED -> {
                        reportError(
                            component.id,
                            "invalid_request: too many tracked component types",
                        )
                        continue
                    }
                }
                val registration = NativeIslandsRegistry.entry(component.type)
                if (
                    component.active &&
                    registration?.requiresUnobscuredSurface == true &&
                    (
                        component.plane != NIHostPlane.OVERLAY ||
                            parsedExclusions[component.id].orEmpty().isNotEmpty() ||
                            parsedCutouts[component.id].orEmpty().isNotEmpty()
                    )
                ) {
                    reportError(
                        component.id,
                        "unsupported_surface: protected native surface must remain unobscured",
                    )
                    accepted.add(component.copy(rect = null, active = false))
                    continue
                }
                if (component.active) {
                    if (!ensureIsland(component.id, component.type)) {
                        accepted.add(component.copy(rect = null, active = false))
                        continue
                    }
                }
                accepted.add(component)
            }
            val liveIds = accepted.mapTo(HashSet()) { it.id }
            val iterator = islands.entries.iterator()
            while (iterator.hasNext()) {
                val (id, island) = iterator.next()
                if (id in liveIds) continue
                // Detach first so an active native gesture receives ACTION_CANCEL
                // while its component is still alive.
                container?.removeIsland(id)
                island.onDestroy()
                iterator.remove()
                initializedIslands.remove(id)
                lifecycle.removeType(id)
            }
            lifecycle.retain(liveIds)
            container?.applyLedger(
                accepted,
                parsedOrder,
                parsedExclusions,
                parsedCutouts,
                parsedScrollContainers,
                documentRange,
            )
            container?.setCompositingActive(accepted.any { it.active })
            complete()
        }
    }

    fun applyScrollOffsets(
        sequence: Long,
        offsets: JSONArray,
        settled: Boolean,
        failure: (code: String, message: String) -> Unit = { _, _ -> },
        complete: () -> Unit = {},
    ) {
        val parsedOffsets = ArrayList<NIScrollOffset>()
        for (index in 0 until offsets.length()) {
            val value = offsets.getJSONObject(index)
            parsedOffsets.add(
                NIScrollOffset(
                    id = value.getString("id"),
                    x = value.getDouble("x").toFloat(),
                    y = value.getDouble("y").toFloat(),
                ),
            )
        }
        mainHandler.post {
            when (
                val result = container?.applyScrollOffsets(
                    sequence,
                    parsedOffsets,
                    settled,
                )
            ) {
                null,
                NIScrollOffsetResult.Applied,
                NIScrollOffsetResult.Stale,
                -> complete()
                is NIScrollOffsetResult.Invalid ->
                    failure("invalid_request", result.message)
            }
        }
    }

    private fun parseRegions(values: JSONObject): Map<String, List<NIRegion>> {
        val parsed = HashMap<String, List<NIRegion>>()
        val keys = values.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entries = values.getJSONArray(id)
            val regions = ArrayList<NIRegion>()
            for (index in 0 until entries.length()) {
                val value = entries.getJSONObject(index)
                val rect = rectFrom(value.optJSONObject("rect")) ?: continue
                regions.add(
                    NIRegion(
                        rect = rect,
                        scrollPath = stringList(value.getJSONArray("scrollPath")),
                        coordinateSpace =
                            if (value.getString("coordinateSpace") == "viewport") {
                                NICoordinateSpace.VIEWPORT
                            } else {
                                NICoordinateSpace.DOCUMENT
                            },
                    ),
                )
            }
            parsed[id] = regions
        }
        return parsed
    }

    fun reset() {
        mainHandler.post {
            // Preserve pointer ownership through reset: cancel the live native
            // target before destroying it, then swallow the orphaned stream until
            // the original gesture ends.
            container?.removeAllIslands()
            islands.values.forEach(NativeIsland::onDestroy)
            islands.clear()
            initializedIslands.clear()
            lifecycle.reset()
            container?.setCompositingActive(false)
        }
    }

    fun dispatchCommand(
        version: Int,
        island: String,
        requestedType: String,
        method: String,
        params: Map<String, Any?>,
        complete: (JSONObject) -> Unit,
    ) {
        mainHandler.post {
            val registeredType = lifecycle.type(island)
            if (registeredType != null && registeredType != requestedType) {
                complete(
                    error(
                        "invalid_request",
                        "component type does not match its registered layout type",
                    ),
                )
                return@post
            }
            try {
                security.validateCommand(
                    version,
                    island,
                    requestedType,
                    method,
                    params,
                )
            } catch (exception: NIBridgeSecurityError) {
                complete(error(exception.code, exception.message))
                return@post
            } catch (_: Exception) {
                complete(error("internal_error", "command validation failed"))
                return@post
            }
            val typeRegistration = lifecycle.registerType(island, requestedType)
            when (typeRegistration) {
                NITypeRegistration.REGISTERED,
                NITypeRegistration.MATCHED,
                -> Unit
                NITypeRegistration.TYPE_MISMATCH -> {
                    complete(
                        error(
                            "invalid_request",
                            "component type does not match its registered layout type",
                        ),
                    )
                    return@post
                }
                NITypeRegistration.CAPACITY_EXCEEDED -> {
                    complete(error("invalid_request", "too many tracked component types"))
                    return@post
                }
            }
            val target = islands[island]
            if (target != null) {
                try {
                    deliver(island, target, method, params)
                } catch (throwable: Throwable) {
                    failIsland(island, target, throwable)
                    complete(
                        error(
                            "handler_failed",
                            throwable.message ?: "native command handler failed",
                        ),
                    )
                    return@post
                }
            } else if (lifecycle.isErrored(island)) {
                complete(error("handler_failed", "native component failed to mount"))
                return@post
            } else {
                val bufferResult = lifecycle.buffer(island, method, params)
                if (bufferResult != NIBufferResult.BUFFERED) {
                    if (typeRegistration == NITypeRegistration.REGISTERED) {
                        lifecycle.removeType(island)
                    }
                    val message = when (bufferResult) {
                        NIBufferResult.PENDING_ID_LIMIT_EXCEEDED ->
                            "too many components have pending commands"
                        NIBufferResult.PENDING_COMMAND_LIMIT_EXCEEDED ->
                            "too many pending commands for component"
                        NIBufferResult.BUFFERED -> error("unreachable")
                    }
                    complete(error("invalid_request", message))
                    return@post
                }
            }
            complete(JSONObject().put("value", JSONObject.NULL))
        }
    }

    fun onHostResume() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::onHostResume)
            return
        }
        hostResumed = true
        islands.values.forEach(NativeIsland::onResume)
    }

    fun onHostPause() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::onHostPause)
            return
        }
        hostResumed = false
        islands.values.forEach(NativeIsland::onPause)
    }

    fun dispose() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::dispose)
            return
        }
        // The container must synthesize ACTION_CANCEL before component teardown.
        // Terminal disposal may clear the orphan latch immediately afterward.
        container?.removeAllIslands()
        islands.values.forEach(NativeIsland::onDestroy)
        islands.clear()
        initializedIslands.clear()
        lifecycle.clear()
        container?.let { current ->
            val parent = current.parent as? ViewGroup
            val webView = webViewRef.get()
            val index = parent?.indexOfChild(current) ?: -1
            val layoutParams = current.layoutParams
            if (webView != null) NativeIslandsScenes.unregister(webView)
            current.dispose()
            if (parent != null && webView != null && webView.parent === current) {
                current.removeView(webView)
                parent.removeView(current)
                parent.addView(
                    webView,
                    index.coerceAtLeast(0).coerceAtMost(parent.childCount),
                    layoutParams,
                )
            }
        }
        container = null
    }

    private fun ensureIsland(
        id: String,
        type: String,
    ): Boolean {
        if (lifecycle.isErrored(id)) return false
        islands[id]?.let { existing ->
            return deliverPending(id, existing)
        }
        val registration = NativeIslandsRegistry.entry(type)
        val webView = webViewRef.get()
        val activity = activityRef.get()
        val factory: (() -> NativeIsland)? =
            if (registration != null && webView != null && activity != null) {
                { registration.factory(webView.context, activity) }
            } else {
                null
            }
        val component = when (val construction = NIFactoryConstruction.run(factory)) {
            is NIFactoryConstruction.Created -> construction.value
            NIFactoryConstruction.Missing -> {
                reportError(id, "unknown_type:$type")
                return false
            }
            is NIFactoryConstruction.Failed -> {
                reportError(
                    id,
                    "handler_failed: factory_failed:$type:${construction.errorType}",
                )
                return false
            }
        }
        islands[id] = component
        if (component is NativeIslandEventEmitting) {
            component.eventSink = { event, payload ->
                events(event, nativeIslandEventPayload(id, payload))
            }
        }
        ensureContainer()
        container?.registerIsland(
            id,
            component.view,
            registration?.accessibility ?: NativeIslandAccessibility.WEB,
        )
        if (hostResumed) component.onResume() else component.onPause()
        return deliverPending(id, component)
    }

    private fun hasUsableContainer(): Boolean {
        val current = container ?: return false
        return current.parent != null && webViewRef.get()?.parent === current
    }

    private fun deliverPending(
        id: String,
        island: NativeIsland,
    ): Boolean {
        for (command in lifecycle.drain(id)) {
            try {
                deliver(id, island, command.method, command.payload)
            } catch (throwable: Throwable) {
                failIsland(id, island, throwable)
                return false
            }
        }
        return true
    }

    private fun failIsland(
        id: String,
        island: NativeIsland,
        throwable: Throwable,
    ) {
        initializedIslands.remove(id)
        NIFailedIslandRemoval.remove(
            islands,
            id,
            island,
            beforeDestroy = { failed ->
                if (failed is NativeIslandEventEmitting) failed.eventSink = null
                container?.removeIsland(id)
            },
            destroy = NativeIsland::onDestroy,
        )
        reportError(
            id,
            "handler_failed:${throwable.message ?: "native command handler failed"}",
        )
    }

    private fun deliver(
        id: String,
        island: NativeIsland,
        method: String,
        properties: Map<String, Any?>,
    ) {
        when (method) {
            "create" -> {
                if (id in initializedIslands) {
                    island.update(properties)
                } else {
                    island.create(properties)
                    initializedIslands.add(id)
                }
            }
            "update" -> island.update(properties)
            else -> throw IllegalArgumentException(
                "unsupported native component command '$method'",
            )
        }
    }

    private fun reportError(id: String, reason: String) {
        if (lifecycle.markErrored(id)) {
            events(
                "islandError",
                JSONObject().put("island", id).put("reason", reason),
            )
        }
    }

    private fun error(code: String, message: String): JSONObject =
        JSONObject().put("code", code).put("error", message)

    private fun validIdentifier(value: String): Boolean =
        value.toByteArray(Charsets.UTF_8).size in 1..NIBridgeSecurity.MAX_IDENTIFIER_BYTES &&
            value.matches(Regex("^[A-Za-z_][A-Za-z0-9._:-]*$"))

    private data class ScrollContainerValidation(
        val paths: Map<String, List<String>> = emptyMap(),
        val error: String? = null,
    )

    private fun validateScrollContainers(values: JSONArray): ScrollContainerValidation {
        if (values.length() > 256) {
            return ScrollContainerValidation(error = "too many scroll containers")
        }
        val paths = LinkedHashMap<String, List<String>>()
        for (index in 0 until values.length()) {
            val value = values.optJSONObject(index)
                ?: return ScrollContainerValidation(
                    error = "scroll container $index must be an object",
                )
            val id = value.opt("id") as? String
                ?: return ScrollContainerValidation(
                    error = "scroll container $index has an invalid id",
                )
            if (!validIdentifier(id)) {
                return ScrollContainerValidation(
                    error = "scroll container $index has an invalid id",
                )
            }
            if (id in paths) {
                return ScrollContainerValidation(
                    error = "duplicate scroll container id '$id'",
                )
            }
            val scrollPath =
                validatePath(
                    value.opt("scrollPath"),
                    "scroll container '$id' scrollPath",
                ).let { result ->
                    if (result.error != null) {
                        return ScrollContainerValidation(error = result.error)
                    }
                    result.ids
                }
            paths[id] = scrollPath
            val rect = value.optJSONObject("rect")
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' rect must be an object",
                )
            if (!NIGeometryValidation.validRect(rect)) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid rect",
                )
            }
            val contentWidth = strictNumber(value.opt("contentWidth"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid contentWidth",
                )
            val contentHeight = strictNumber(value.opt("contentHeight"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid contentHeight",
                )
            val offsetX = strictNumber(value.opt("offsetX"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid offsetX",
                )
            val offsetY = strictNumber(value.opt("offsetY"))
                ?: return ScrollContainerValidation(
                    error = "scroll container '$id' has an invalid offsetY",
                )
            val width = rect.getDouble("w")
            val height = rect.getDouble("h")
            if (
                contentWidth < width ||
                !NIGeometryValidation.validContentExtent(contentWidth) ||
                contentHeight < height ||
                !NIGeometryValidation.validContentExtent(contentHeight)
            ) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' has invalid content dimensions",
                )
            }
            if (
                !NIGeometryValidation.validCoordinate(offsetX) ||
                !NIGeometryValidation.validCoordinate(offsetY)
            ) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' has offsets outside the safe coordinate range",
                )
            }
        }
        for ((id, path) in paths) {
            validateTopologyPath(path, paths, "scroll container '$id' scrollPath")
                ?.let { return ScrollContainerValidation(error = it) }
            if (id in path) {
                return ScrollContainerValidation(
                    error = "scroll container '$id' scrollPath cannot contain itself",
                )
            }
        }
        return ScrollContainerValidation(paths = paths)
    }

    private data class PathValidation(
        val ids: List<String> = emptyList(),
        val error: String? = null,
    )

    private fun validatePath(
        value: Any?,
        label: String,
        maxEntries: Int = MAX_SCROLL_PATH_DEPTH,
    ): PathValidation {
        val array = value as? JSONArray
            ?: return PathValidation(error = "$label must be an array")
        if (array.length() > maxEntries) {
            return PathValidation(error = "$label has too many entries")
        }
        val ids = ArrayList<String>(array.length())
        val seen = HashSet<String>()
        for (index in 0 until array.length()) {
            val id = array.opt(index) as? String
                ?: return PathValidation(error = "$label entry $index has an invalid id")
            if (!validIdentifier(id)) {
                return PathValidation(error = "$label entry $index has an invalid id")
            }
            if (!seen.add(id)) {
                return PathValidation(error = "$label contains duplicate scroll container '$id'")
            }
            ids.add(id)
        }
        return PathValidation(ids = ids)
    }

    private fun validateTopologyPath(
        path: List<String>,
        topology: Map<String, List<String>>,
        label: String,
    ): String? {
        for ((index, id) in path.withIndex()) {
            val ancestors =
                topology[id] ?: return "$label references unknown scroll container '$id'"
            if (ancestors != path.take(index)) {
                return "$label is inconsistent with scroll container '$id'"
            }
        }
        return null
    }

    private fun stringList(values: JSONArray): List<String> =
        List(values.length()) { index -> values.getString(index) }

    private fun strictNumber(value: Any?): Double? =
        (value as? Number)?.toDouble()?.takeIf(Double::isFinite)

    private companion object {
        const val MAX_SCROLL_PATH_DEPTH = 16
        const val MAX_MOTION_DEPENDENCIES = 256
    }

    private fun rectFrom(value: JSONObject?): IslandRect? {
        if (value == null) return null
        return IslandRect(
            x = value.getDouble("x").toFloat(),
            y = value.getDouble("y").toFloat(),
            width = value.getDouble("w").toFloat(),
            height = value.getDouble("h").toFloat(),
            cornerRadius = value.optDouble("r", 0.0).toFloat(),
        )
    }
}
