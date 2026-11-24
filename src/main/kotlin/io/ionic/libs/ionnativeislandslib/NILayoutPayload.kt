package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject

/** Checks and reads the `applyLayout` payload. */
internal object NILayoutPayload {
    /** The layout in `envelope`; null, after `failure`, when it is not a valid one. */
    fun read(envelope: JSONObject, failure: (code: String, message: String) -> Unit): NILayout? {
        NativeIslandsBridgeValidator.validateLayoutOperation(envelope)?.let {
            failure(it.code, it.message)
            return null
        }
        val components = envelope.opt("components") as JSONArray
        val order = envelope.opt("order") as JSONArray
        val exclusions = envelope.opt("exclusions") as JSONObject
        val cutouts = envelope.opt("cutouts") as JSONObject
        val scrollContainers = envelope.opt("scrollContainers") as JSONArray
        val motions = envelope.optJSONArray("motions")
        val tints = envelope.optJSONObject("tints")
        val blurs = envelope.optJSONObject("blurs")
        val generations = NativeIslandsBridgeValidator.readGenerations(envelope, "layoutSeq", "offsetSeq")
        if (generations == null) {
            failure("invalid_request", "layout generations must be non-negative integers sent together")
            return null
        }
        validate(components, order, exclusions, cutouts, scrollContainers, motions, tints, blurs)?.let {
            failure("invalid_request", it)
            return null
        }
        return NILayout(
            components = List(components.length()) { component(components.getJSONObject(it)) },
            order = stringList(order),
            exclusions = regions(exclusions),
            cutouts = regions(cutouts),
            tints = tints?.let(::regions).orEmpty(),
            blurs = blurs?.let(::regions).orEmpty(),
            scrollContainers = List(scrollContainers.length()) { scrollContainer(scrollContainers.getJSONObject(it)) },
            motions = NIMotionPayload.parse(motions),
            canvasColor = envelope.optString("canvasColor").takeIf(String::isNotEmpty),
            layoutSeq = generations[0],
            offsetSeq = generations[1],
            sentAt = (envelope.opt("sentAt") as? Number)?.toDouble(),
            documentScrollRange = documentScrollRange(envelope),
        )
    }

    /** Why the layout cannot be applied; null when it can. */
    private fun validate(
        components: JSONArray,
        order: JSONArray,
        exclusions: JSONObject,
        cutouts: JSONObject,
        scrollContainers: JSONArray,
        motions: JSONArray?,
        tints: JSONObject?,
        blurs: JSONObject?,
    ): String? {
        val (motionIds, motionsError) = NIMotionPayload.validate(motions)
        if (motionsError != null) return motionsError
        for (index in 0 until scrollContainers.length()) {
            val container = scrollContainers.optJSONObject(index) ?: continue
            motionError(container, motionIds, "scroll container $index")?.let { return it }
        }
        val scrollContainerPaths = LinkedHashMap<String, List<String>>()
        scrollContainersError(scrollContainers, scrollContainerPaths)?.let { return it }
        val declared = Declared()
        for (index in 0 until components.length()) {
            componentError(index, components.opt(index), motionIds, scrollContainerPaths, declared)?.let { return it }
        }
        val ordered = HashSet<String>()
        for (index in 0 until order.length()) {
            val id =
                order.opt(index) as? String
                    ?: return "paint order entry $index must be a component id"
            if (id !in declared.ids) return "paint order references unknown component '$id'"
            if (!ordered.add(id)) return "duplicate paint-order component '$id'"
        }
        if (ordered != declared.activeIds) {
            return "paint order must contain every active component and no inactive components"
        }
        val regionKinds =
            listOfNotNull("exclusion" to exclusions, "cutout" to cutouts, tints?.let { "tint" to it }, blurs?.let { "blur" to it })
        for ((name, regions) in regionKinds) {
            regionsError(name, regions, declared.ids, scrollContainerPaths, declared.motionDependencies, motionIds)
                ?.let { return it }
        }
        return null
    }

    /** What the components declare, for the paint order and regions to be checked against. */
    private class Declared {
        val ids = HashSet<String>()
        val activeIds = HashSet<String>()
        val motionDependencies = HashMap<String, Set<String>>()
    }

    /** Why component `index` cannot be placed; null, after recording it in `declared`, when it can. */
    private fun componentError(
        index: Int,
        value: Any?,
        motionIds: Set<String>,
        scrollContainerPaths: Map<String, List<String>>,
        declared: Declared,
    ): String? {
        val component = value as? JSONObject ?: return "component $index must be an object"
        val id = component.opt("id") as? String
        if (id == null || !validIdentifier(id)) return "component $index has an invalid id"
        val type = component.opt("type") as? String
        if (type == null || !validIdentifier(type)) return "component $index has an invalid type"
        if (!declared.ids.add(id)) return "duplicate component id '$id'"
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
        if (component.has("opacity")) {
            val opacity = finiteNumber(component.opt("opacity"))
            if (opacity == null || opacity < 0.0 || opacity > 1.0) {
                return "component '$id' has an invalid opacity"
            }
        }
        if (component.has("portal") && !component.isNull("portal")) {
            val portal = component.opt("portal") as? String
            if (portal == null || !validIdentifier(portal) || portal.length > 128) {
                return "component '$id' has an invalid portal"
            }
        }
        if (component.has("transitionTag") && !component.isNull("transitionTag")) {
            val transitionTag = component.opt("transitionTag") as? String
            if (transitionTag == null || !validIdentifier(transitionTag)) {
                return "component '$id' has an invalid transitionTag"
            }
        }
        motionError(component, motionIds, "component '$id'")?.let { return it }
        if (component.has("transform")) {
            NIGeometryValidation.transformError(component.opt("transform"))?.let { return "component '$id' $it" }
        }
        val scrollPath = ArrayList<String>()
        pathError(component.opt("scrollPath"), "component '$id' scrollPath", scrollPath)?.let { return it }
        topologyError(scrollPath, scrollContainerPaths, "component '$id' scrollPath")?.let { return it }
        val motionDependencies = ArrayList<String>()
        pathError(
            component.opt("motionDependencies"),
            "component '$id' motionDependencies",
            motionDependencies,
        )?.let { return it }
        motionDependencies.firstOrNull { it !in scrollContainerPaths }?.let {
            return "component '$id' motionDependencies references unknown scroll container '$it'"
        }
        if (!motionDependencies.containsAll(scrollPath)) {
            return "component '$id' motionDependencies must include its scrollPath"
        }
        declared.motionDependencies[id] = motionDependencies.toSet()
        if (component.has("sticky")) {
            NIGeometryValidation.stickyError(component.opt("sticky"), scrollPath, coordinateSpace)
                ?.let { return "component '$id' $it" }
        }
        if (component.has("clips")) {
            val clips = component.opt("clips") as? JSONArray ?: return "component '$id' clips must be an array"
            for (index in 0 until clips.length()) {
                regionError("clip", "clip $index for '$id'", clips.opt(index), id, declared.motionDependencies, scrollContainerPaths, motionIds)
                    ?.let { return it }
            }
        }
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
        if (active) declared.activeIds.add(id)
        return null
    }

    private fun motionError(value: JSONObject, motionIds: Set<String>, label: String): String? =
        NIMotionPayload.pathError(value.opt("motionPath"), motionIds, label)
            ?: NIMotionPayload.originsError(
                value.opt("motionOrigins"),
                (value.opt("motionPath") as? JSONArray)?.length() ?: 0,
                label,
            )

    private fun regionsError(
        name: String,
        values: JSONObject,
        componentIds: Set<String>,
        scrollContainerPaths: Map<String, List<String>>,
        componentMotionDependencies: Map<String, Set<String>>,
        motionIds: Set<String>,
    ): String? {
        for (id in values.keys()) {
            if (id !in componentIds) return "${name}s reference unknown component '$id'"
            val regions =
                values.optJSONArray(id) ?: return "${name}s for '$id' must be an array"
            for (index in 0 until regions.length()) {
                regionError(name, "$name $index for '$id'", regions.opt(index), id, componentMotionDependencies, scrollContainerPaths, motionIds)
                    ?.let { return it }
            }
        }
        return null
    }

    /** Why `value`, a `name` region of component `id`, cannot be placed; null when it can. */
    private fun regionError(
        name: String,
        label: String,
        value: Any?,
        id: String,
        componentMotionDependencies: Map<String, Set<String>>,
        scrollContainerPaths: Map<String, List<String>>,
        motionIds: Set<String>,
    ): String? {
        val region = value as? JSONObject ?: return "$label must be an object"
        val rect = region.optJSONObject("rect") ?: return "$label rect must be an object"
        if (!NIGeometryValidation.validRect(rect)) return "$label has an invalid rect"
        val coordinateSpace =
            region.opt("coordinateSpace") as? String
                ?: return "$label coordinateSpace must be a string"
        if (coordinateSpace != "document" && coordinateSpace != "viewport") {
            return "$label has an invalid coordinateSpace"
        }
        val scrollPath = ArrayList<String>()
        pathError(region.opt("scrollPath"), "$label scrollPath", scrollPath)?.let { return it }
        topologyError(scrollPath, scrollContainerPaths, "$label scrollPath")?.let { return it }
        if (!componentMotionDependencies[id].orEmpty().containsAll(scrollPath)) {
            return "component '$id' motionDependencies must include its $name scrollPath"
        }
        motionError(region, motionIds, label)?.let { return it }
        if (name == "tint" && colorFrom(region.opt("color")) == null) {
            return "$label has an invalid color"
        }
        if (name == "tint" && region.has("alphaStops") && alphaStopsFrom(region.opt("alphaStops")) == null) {
            return "$label has invalid alphaStops"
        }
        if (name == "blur" && (finiteNumber(region.opt("radius")) ?: 0.0) <= 0.0) {
            return "$label has an invalid radius"
        }
        if (region.has("sticky")) {
            NIGeometryValidation.stickyError(region.opt("sticky"), scrollPath, coordinateSpace)
                ?.let { return "$label $it" }
        }
        return null
    }

    private fun scrollContainersError(values: JSONArray, paths: MutableMap<String, List<String>>): String? {
        for (index in 0 until values.length()) {
            val value = values.optJSONObject(index) ?: return "scroll container $index must be an object"
            val id = value.opt("id") as? String
            if (id == null || !validIdentifier(id)) return "scroll container $index has an invalid id"
            if (id in paths) return "duplicate scroll container id '$id'"
            val scrollPath = ArrayList<String>()
            pathError(value.opt("scrollPath"), "scroll container '$id' scrollPath", scrollPath)?.let { return it }
            paths[id] = scrollPath
            if (value.has("coordinateSpace")) {
                val space = value.opt("coordinateSpace") as? String
                    ?: return "scroll container '$id' coordinateSpace must be a string"
                if (space != "document" && space != "viewport") {
                    return "scroll container '$id' has an invalid coordinateSpace"
                }
            }
            val rect = value.optJSONObject("rect") ?: return "scroll container '$id' rect must be an object"
            if (!NIGeometryValidation.validRect(rect)) return "scroll container '$id' has an invalid rect"
            if (value.has("sticky")) {
                NIGeometryValidation.stickyError(value.opt("sticky"), scrollPath, value.optString("coordinateSpace", "document"))
                    ?.let { return "scroll container '$id' $it" }
            }
            val contentWidth = finiteNumber(value.opt("contentWidth"))
                ?: return "scroll container '$id' has an invalid contentWidth"
            val contentHeight = finiteNumber(value.opt("contentHeight"))
                ?: return "scroll container '$id' has an invalid contentHeight"
            finiteNumber(value.opt("offsetX")) ?: return "scroll container '$id' has an invalid offsetX"
            finiteNumber(value.opt("offsetY")) ?: return "scroll container '$id' has an invalid offsetY"
            if (value.has("linear")) {
                val linear = value.opt("linear") as? JSONArray
                if (linear == null || linear.length() != 4 || (0 until 4).any { finiteNumber(linear.opt(it)) == null }) {
                    return "scroll container '$id' has an invalid linear"
                }
            } else if (contentWidth < rect.getDouble("w") || contentHeight < rect.getDouble("h")) {
                // A transformed scroller's rect is the box it covers, not its own size.
                return "scroll container '$id' has invalid content dimensions"
            }
        }
        for ((id, path) in paths) {
            topologyError(path, paths, "scroll container '$id' scrollPath")?.let { return it }
            if (id in path) return "scroll container '$id' scrollPath cannot contain itself"
        }
        return null
    }

    /** Reads a path of unique scroll container ids into `into`; the reason it cannot, if any. */
    private fun pathError(value: Any?, label: String, into: MutableList<String>): String? {
        val array = value as? JSONArray ?: return "$label must be an array"
        for (index in 0 until array.length()) {
            val id = array.opt(index) as? String
            if (id == null || !validIdentifier(id)) return "$label entry $index has an invalid id"
            if (id in into) return "$label contains duplicate scroll container '$id'"
            into.add(id)
        }
        return null
    }

    /** Each scroller on a path must sit inside the scrollers before it, as its own path says. */
    private fun topologyError(
        path: List<String>,
        topology: Map<String, List<String>>,
        label: String,
    ): String? {
        for ((index, id) in path.withIndex()) {
            val ancestors = topology[id] ?: return "$label references unknown scroll container '$id'"
            if (ancestors != path.take(index)) return "$label is inconsistent with scroll container '$id'"
        }
        return null
    }

    private fun component(value: JSONObject) = IslandComponent(
        id = value.getString("id"),
        type = value.getString("type"),
        rect = value.optJSONObject("rect")?.let(::rectFrom),
        interactive = value.optBoolean("interactive"),
        active = value.optBoolean("active"),
        opacity = value.optDouble("opacity", 1.0).toFloat(),
        motionPath = NIMotionPayload.path(value.opt("motionPath")),
        motionOrigins = NIMotionPayload.origins(value.opt("motionOrigins")),
        transform = value.optJSONObject("transform")?.let { transform ->
            val size = transform.getJSONArray("size")
            val matrix = floats(transform.getJSONArray("matrix"))
            val perspective = transform.optJSONArray("perspective")?.let(::floats) ?: listOf(0f, 0f)
            NITransform(
                size.getDouble(0).toFloat(),
                size.getDouble(1).toFloat(),
                NIPlaneMap(matrix[0], matrix[1], matrix[2], matrix[3], matrix[4], matrix[5], perspective[0], perspective[1]),
            )
        },
        sticky = value.optJSONObject("sticky")?.let(::stickyFrom),
        clips = value.optJSONArray("clips")?.let { clips -> List(clips.length()) { region(clips.getJSONObject(it)) } }.orEmpty(),
        scrollPath = stringList(value.getJSONArray("scrollPath")),
        plane = NIHostPlane.of(value.getString("plane")),
        coordinateSpace = NICoordinateSpace.of(value.getString("coordinateSpace")),
        portal = portalFrom(value),
        transitionTag = transitionTagFrom(value),
    )

    private fun scrollContainer(value: JSONObject) = NIScrollContainer(
        id = value.getString("id"),
        rect = rectFrom(value.getJSONObject("rect")),
        contentWidth = value.getDouble("contentWidth").toFloat(),
        contentHeight = value.getDouble("contentHeight").toFloat(),
        offsetX = value.getDouble("offsetX").toFloat(),
        offsetY = value.getDouble("offsetY").toFloat(),
        scrollPath = stringList(value.getJSONArray("scrollPath")),
        motionPath = NIMotionPayload.path(value.opt("motionPath")),
        motionOrigins = NIMotionPayload.origins(value.opt("motionOrigins")),
        coordinateSpace = NICoordinateSpace.of(value.optString("coordinateSpace")),
        linear = value.optJSONArray("linear")?.let(::floats)?.let { NIPlaneMap(it[0], it[1], it[2], it[3]) } ?: NIPlaneMap.IDENTITY,
        sticky = value.optJSONObject("sticky")?.let(::stickyFrom),
    )

    private fun regions(values: JSONObject): Map<String, List<NIRegion>> {
        val parsed = HashMap<String, List<NIRegion>>()
        for (id in values.keys()) {
            val entries = values.getJSONArray(id)
            parsed[id] = List(entries.length()) { index -> region(entries.getJSONObject(index)) }
        }
        return parsed
    }

    private fun region(value: JSONObject) = NIRegion(
        rect = rectFrom(value.getJSONObject("rect")),
        scrollPath = stringList(value.getJSONArray("scrollPath")),
        coordinateSpace = NICoordinateSpace.of(value.getString("coordinateSpace")),
        motionPath = NIMotionPayload.path(value.opt("motionPath")),
        motionOrigins = NIMotionPayload.origins(value.opt("motionOrigins")),
        color = colorFrom(value.opt("color")),
        alphaStops = alphaStopsFrom(value.opt("alphaStops")),
        blurRadius = value.takeIf { it.has("radius") }?.getDouble("radius")?.toFloat(),
        sticky = value.optJSONObject("sticky")?.let(::stickyFrom),
    )

    private fun stickyFrom(sticky: JSONObject): NISticky {
        fun inset(name: String) = sticky.takeIf { it.has(name) }?.getDouble(name)?.toFloat()
        return NISticky(
            scroller = sticky.optString("scroller").takeIf(String::isNotEmpty),
            natural = rectFrom(sticky.getJSONObject("natural")),
            bounds = rectFrom(sticky.getJSONObject("bounds")),
            top = inset("top"),
            right = inset("right"),
            bottom = inset("bottom"),
            left = inset("left"),
            within = sticky.optJSONObject("within")?.let(::stickyFrom),
        )
    }

    private fun colorFrom(value: Any?): NIColor? {
        val channels = value as? JSONArray ?: return null
        if (channels.length() != 4) return null
        val numbers = (0 until 4).map { finiteNumber(channels.opt(it)) ?: return null }
        if (numbers.take(3).any { it < 0 || it > 255 || it % 1.0 != 0.0 } || numbers[3] < 0 || numbers[3] > 1) return null
        return NIColor(numbers[0].toInt(), numbers[1].toInt(), numbers[2].toInt(), numbers[3])
    }

    private fun alphaStopsFrom(value: Any?): List<Pair<Float, Double>>? {
        val values = value as? JSONArray ?: return null
        if (values.length() !in 2..8) return null
        var previous = 0.0
        return (0 until values.length()).map { index ->
            val stop = values.optJSONArray(index) ?: return null
            if (stop.length() != 2) return null
            val offset = finiteNumber(stop.opt(0)) ?: return null
            val alpha = finiteNumber(stop.opt(1)) ?: return null
            if (offset !in previous..1.0 || alpha !in 0.0..1.0) return null
            if (index == 0 && offset != 0.0 || index == values.length() - 1 && offset != 1.0) return null
            previous = offset
            offset.toFloat() to alpha
        }
    }

    /** A rect [NIGeometryValidation.validRect] accepts. */
    fun rectFrom(value: JSONObject): IslandRect =
        IslandRect(
            x = value.getDouble("x").toFloat(),
            y = value.getDouble("y").toFloat(),
            width = value.getDouble("w").toFloat(),
            height = value.getDouble("h").toFloat(),
            cornerRadii = value.optJSONArray("r")?.let {
                NICornerRadii(
                    it.getDouble(0).toFloat(),
                    it.getDouble(1).toFloat(),
                    it.getDouble(2).toFloat(),
                    it.getDouble(3).toFloat(),
                )
            } ?: NICornerRadii.SQUARE,
        )

    /** A component's portal; null when it has none. */
    fun portalFrom(value: JSONObject): String? = optionalString(value, "portal")

    /** A component's transition tag; null when it has none. */
    fun transitionTagFrom(value: JSONObject): String? = optionalString(value, "transitionTag")

    // Android's optString reads a JSON null as "null", which would name a value.
    private fun optionalString(value: JSONObject, key: String): String? =
        if (value.isNull(key)) null else value.optString(key).takeIf(String::isNotEmpty)

    private fun floats(values: JSONArray): List<Float> =
        List(values.length()) { index -> values.getDouble(index).toFloat() }

    private fun stringList(values: JSONArray): List<String> =
        List(values.length()) { index -> values.getString(index) }
}
