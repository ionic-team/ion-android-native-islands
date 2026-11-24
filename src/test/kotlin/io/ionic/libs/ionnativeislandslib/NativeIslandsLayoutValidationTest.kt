package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NativeIslandsLayoutValidationTest {
    @Test
    fun `layouts the page sends are accepted`() {
        val accepted = mapOf(
            "nested scroll path" to layout(),
            "opacity 0.5" to layout(component().put("opacity", 0.5)),
            "opacity 0" to layout(component().put("opacity", 0)),
            "tint color" to layout(tints = tint(JSONArray(listOf(20, 16, 12, 0.22)))),
            "tint gradient" to layout(tints = tint(alphaStops = JSONArray("[[0,1],[0.8,1],[1,0]]"))),
            "viewport overlay with independently scrolling regions" to layout(
                component()
                    .put("plane", "overlay")
                    .put("coordinateSpace", "viewport")
                    .put("scrollPath", JSONArray()),
                cutouts = JSONObject().put(
                    "map",
                    JSONArray()
                        .put(region("document", JSONArray().put("outer").put("inner")))
                        .put(region("viewport", JSONArray().put("outer"))),
                ),
            ),
            "motion with scale origins" to layout(
                moving(JSONArray("[[180,70]]")),
                motions = motions { it.put("channel", "scale").keyframeValues(listOf(1, 1), listOf(0.97, 0.97)) },
            ),
            "infinite iterations" to layout(motions = motions { it.put("iterations", JSONObject.NULL) }),
            "transform, sticky and clips" to layout(
                component()
                    .put("transform", transform(JSONArray(listOf(160, 90)), JSONArray(listOf(0.98, 0.21, -0.21, 0.98, 18.7, 0))))
                    .put("sticky", sticky("inner"))
                    .put("clips", JSONArray().put(region("document", JSONArray().put("outer")))),
                containers = containers().also { it.getJSONObject(1).put("linear", JSONArray(listOf(0.85, 0, 0, 0.85))) },
            ),
            // A sticky box with no height of its own still carries what overflows it as it sticks.
            "an empty sticky box" to layout(
                component().put("sticky", sticky("inner").put("natural", rect(40.0, 500.0, 180.0, 0.0))),
            ),
            "a sticky box inside another" to layout(
                component().put("sticky", sticky("inner").put("within", sticky("inner"))),
            ),
            "a scroller in a sticky box" to layout(
                containers = containers().also { it.getJSONObject(1).put("sticky", sticky("outer")) },
            ),
            "transitionTag string" to layout(component().put("transitionTag", "hero:card")),
            "transitionTag null" to layout(component().put("transitionTag", JSONObject.NULL)),
        )
        for ((name, envelope) in accepted) assertNull(name, refusal(envelope))

        val shaped = read(accepted.getValue("transform, sticky and clips"))
        val component = shaped.components.single()
        assertEquals(NITransform(160f, 90f, NIPlaneMap(0.98f, 0.21f, -0.21f, 0.98f, 18.7f, 0f)), component.transform)
        assertEquals("inner", component.sticky?.scroller)
        assertEquals(listOf("outer"), component.clips.single().scrollPath)
        assertEquals(NIPlaneMap(0.85f, 0f, 0f, 0.85f), shaped.scrollContainers[1].linear)
        assertEquals(listOf(180f to 70f), read(accepted.getValue("motion with scale origins")).components.single().motionOrigins)
        assertEquals("outer", read(accepted.getValue("a scroller in a sticky box")).scrollContainers[1].sticky?.scroller)
        assertEquals("inner", read(accepted.getValue("a sticky box inside another")).components.single().sticky?.within?.scroller)
        assertEquals("hero:card", read(accepted.getValue("transitionTag string")).components.single().transitionTag)
        assertNull(read(accepted.getValue("transitionTag null")).components.single().transitionTag)
    }

    @Test
    fun `native refuses a layout it cannot draw and says why`() {
        val badStops = listOf(
            "[]", "[[0,1]]", "[[0,1],[0.9,0],[0.8,0],[1,0]]",
            "[[0,1],[1,2]]", "[[0,1],[1,\"0\"]]", "[[0.1,1],[1,0]]",
            "[[0,1],[0.9,0]]", "[[0,1,2],[1,0]]",
            "[[0,1],[0.1,1],[0.2,1],[0.3,1],[0.4,1],[0.5,1],[0.6,1],[0.7,1],[1,0]]",
        ).map(::JSONArray) + "bad"
        val skippingContainers = containers().also { it.getJSONObject(1).put("scrollPath", JSONArray()) }
        val refused = listOf(
            layout(component().put("opacity", 1.5)) to "component 'map' has an invalid opacity",
            layout(component().put("opacity", "0.5")) to "component 'map' has an invalid opacity",
            layout(tints = tint(JSONArray(listOf(20, 16, 12, 1.5)))) to "tint 0 for 'map' has an invalid color",
            layout(tints = tint(JSONArray(listOf(20, 16, 12)))) to "tint 0 for 'map' has an invalid color",
            layout(tints = tint(JSONArray(listOf(256, 16, 12, 0.2)))) to "tint 0 for 'map' has an invalid color",
            layout(component().put("scrollPath", JSONArray().put("inner"))) to
                "component 'map' scrollPath is inconsistent with scroll container 'inner'",
            layout(containers = skippingContainers) to
                "component 'map' scrollPath is inconsistent with scroll container 'inner'",
            layout(component().put("motionDependencies", JSONArray().put("inner"))) to
                "component 'map' motionDependencies must include its scrollPath",
            layout(cutouts = JSONObject().put("map", JSONArray().put(region("viewport", JSONArray().put("inner"))))) to
                "cutout 0 for 'map' scrollPath is inconsistent with scroll container 'inner'",
            layout(
                component().put("motionDependencies", JSONArray().put("outer")).put("scrollPath", JSONArray().put("outer")),
                cutouts = JSONObject().put("map", JSONArray().put(region("document", JSONArray().put("outer").put("inner")))),
            ) to "component 'map' motionDependencies must include its cutout scrollPath",
            layout(component().put("motionPath", JSONArray().put("motion-2")), motions = motions()) to
                "component 'map' motionPath references unknown motion 'motion-2'",
            layout(motions = motions { it.keyframeEasing(JSONObject().put("bezier", JSONArray(listOf(2, 0, 0, 1)))) }) to
                "motion 'motion-1' animation 0 keyframe 0 has an invalid cubic Bézier",
            layout(motions = motions { it.keyframeEasing(JSONObject().put("steps", 0).put("jump", "end")) }) to
                "motion 'motion-1' animation 0 keyframe 0 has invalid steps",
            layout(motions = motions { it.put("channel", "rotate") }) to
                "motion 'motion-1' animation 0 has an invalid channel",
            layout(motions = motions { it.put("channel", "scale").keyframeValues(listOf(-1, 1), listOf(1, 1)) }) to
                "motion 'motion-1' animation 0 keyframe 0 has an invalid value",
            layout(moving(JSONArray()), motions = motions()) to "component 'map' motionOrigins must match its motionPath",
            layout(moving(JSONArray("[[1]]")), motions = motions()) to "component 'map' motionOrigins entry 0 is invalid",
            layout(component().put("transform", transform(JSONArray(listOf(0, 90)), JSONArray(listOf(1, 0, 0, 1, 0, 0))))) to
                "component 'map' transform has an invalid size",
            layout(component().put("transform", transform(JSONArray(listOf(160, 90)), JSONArray(listOf(1, 0, 0, 1))))) to
                "component 'map' transform has an invalid matrix",
            layout(component().put("sticky", sticky("outer"))) to
                "component 'map' sticky scroller must be the region's innermost scroller",
            layout(component().put("clips", JSONArray().put(region("document", JSONArray().put("inner"))))) to
                "clip 0 for 'map' scrollPath is inconsistent with scroll container 'inner'",
            layout(containers = containers().also { it.getJSONObject(1).put("linear", JSONArray(listOf(1, 0, 0))) }) to
                "scroll container 'inner' has an invalid linear",
            layout(component().put("transitionTag", "")) to "component 'map' has an invalid transitionTag",
            layout(component().put("transitionTag", 42)) to "component 'map' has an invalid transitionTag",
        ) + badStops.map { layout(tints = tint(alphaStops = it)) to "tint 0 for 'map' has invalid alphaStops" }
        for ((envelope, reason) in refused) assertEquals(reason, refusal(envelope))
    }

    @Test
    fun `the planner's fixed-pane layout survives production validation`() {
        val payload = JSONObject(
            requireNotNull(javaClass.getResourceAsStream("/fixed-pane-layout.json"))
                .bufferedReader()
                .use { it.readText() },
        )
        val component = payload.getJSONArray("components").getJSONObject(0)

        assertEquals("viewport", component.getString("coordinateSpace"))
        assertEquals(1, component.getJSONArray("scrollPath").length())
        assertNull(refusal(payload))
    }

    private fun refusal(envelope: JSONObject): String? {
        var reason: String? = null
        val layout = NILayoutPayload.read(envelope) { _, message -> reason = message }
        if (reason == null) assertNotNull(layout)
        return reason
    }

    private fun read(envelope: JSONObject): NILayout = requireNotNull(NILayoutPayload.read(envelope) { _, _ -> })

    @Test
    fun `a blur region is read with its radius, and one without a radius is refused`() {
        fun blurred(radius: Any?): JSONObject {
            val region = region("document", JSONArray()).apply { if (radius != null) put("radius", radius) }
            return layout().put("blurs", JSONObject().put("map", JSONArray().put(region)))
        }
        val layout = requireNotNull(NILayoutPayload.read(blurred(16)) { _, _ -> })
        assertEquals(16f, layout.blurs.getValue("map").single().blurRadius)
        assertNull(NILayoutPayload.read(blurred(null)) { _, _ -> })
        assertNull(NILayoutPayload.read(blurred(0)) { _, _ -> })
    }

    private fun layout(
        component: JSONObject = component(),
        containers: JSONArray = containers(),
        cutouts: JSONObject = JSONObject(),
        tints: JSONObject? = null,
        motions: JSONArray? = null,
    ): JSONObject =
        JSONObject()
            .put("components", JSONArray().put(component))
            .put("order", JSONArray().put("map"))
            .put("exclusions", JSONObject())
            .put("cutouts", cutouts)
            .put("scrollContainers", containers)
            .apply {
                if (tints != null) put("tints", tints)
                if (motions != null) put("motions", motions).put("sentAt", 1000.0)
            }

    private fun component(): JSONObject =
        JSONObject()
            .put("id", "map")
            .put("type", "acme.map")
            .put("rect", rect(40.0, 500.0, 180.0, 120.0))
            .put("interactive", true)
            .put("active", true)
            .put("plane", "underlay")
            .put("coordinateSpace", "document")
            .put("scrollPath", JSONArray().put("outer").put("inner"))
            .put("motionDependencies", JSONArray().put("outer").put("inner"))

    /** The component following `motion-1`, scaling about `origins`. */
    private fun moving(origins: JSONArray): JSONObject =
        component().put("motionPath", JSONArray().put("motion-1")).put("motionOrigins", origins)

    private fun containers(): JSONArray =
        JSONArray()
            .put(container("outer", JSONArray(), rect(0.0, 0.0, 400.0, 700.0), contentHeight = 1400.0))
            .put(container("inner", JSONArray().put("outer"), rect(20.0, 400.0, 320.0, 240.0), contentHeight = 900.0))

    private fun container(id: String, path: JSONArray, rect: JSONObject, contentHeight: Double): JSONObject =
        JSONObject()
            .put("id", id)
            .put("scrollPath", path)
            .put("rect", rect)
            .put("contentWidth", 400.0)
            .put("contentHeight", contentHeight)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)

    private fun region(coordinateSpace: String, scrollPath: JSONArray): JSONObject =
        JSONObject()
            .put("rect", rect(20.0, 40.0, 80.0, 60.0))
            .put("scrollPath", scrollPath)
            .put("coordinateSpace", coordinateSpace)

    private fun transform(size: JSONArray, matrix: JSONArray): JSONObject =
        JSONObject().put("size", size).put("matrix", matrix)

    private fun sticky(scroller: String): JSONObject =
        JSONObject()
            .put("scroller", scroller)
            .put("natural", rect(40.0, 500.0, 180.0, 120.0))
            .put("bounds", rect(20.0, 400.0, 320.0, 900.0))
            .put("top", 0)

    private fun tint(color: Any = JSONArray(listOf(251, 250, 249, 1)), alphaStops: Any? = null): JSONObject =
        JSONObject().put(
            "map",
            JSONArray().put(
                JSONObject()
                    .put("rect", JSONObject().put("x", 0).put("y", 0).put("w", 10).put("h", 10))
                    .put("coordinateSpace", "document")
                    .put("scrollPath", JSONArray())
                    .put("color", color)
                    .apply { if (alphaStops != null) put("alphaStops", alphaStops) },
            ),
        )

    private fun rect(x: Double, y: Double, width: Double, height: Double): JSONObject =
        JSONObject()
            .put("x", x)
            .put("y", y)
            .put("w", width)
            .put("h", height)
            .put("r", JSONArray(listOf(0.0, 0.0, 0.0, 0.0)))

    private fun JSONObject.keyframeValues(first: List<Number>, last: List<Number>): JSONObject = apply {
        getJSONArray("keyframes").getJSONObject(0).put("value", JSONArray(first))
        getJSONArray("keyframes").getJSONObject(1).put("value", JSONArray(last))
    }

    private fun JSONObject.keyframeEasing(easing: JSONObject): JSONObject = apply {
        getJSONArray("keyframes").getJSONObject(0).put("easing", easing)
    }

    companion object {
        /** One page-push motion, `motion-1`, with its single translate animation changed by `change`. */
        fun motions(change: (JSONObject) -> Unit = {}): JSONArray {
            val animation = JSONObject()
                .put("channel", "translate")
                .put(
                    "keyframes",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("offset", 0)
                                .put("value", JSONArray(listOf(128, 0)))
                                .put("easing", JSONObject().put("bezier", JSONArray(listOf(0, 0.8, 0.3, 1)))),
                        )
                        .put(JSONObject().put("offset", 1).put("value", JSONArray(listOf(0, 0)))),
                )
                .put("delay", 0)
                .put("endDelay", 0)
                .put("duration", 400)
                .put("iterations", 1)
                .put("iterationStart", 0)
                .put("direction", "normal")
                .put("fill", "forwards")
                .put("startTime", 1000.5)
                .put("playbackRate", 1)
                .put("sampledTime", 0)
            change(animation)
            return JSONArray().put(JSONObject().put("id", "motion-1").put("animations", JSONArray().put(animation)))
        }
    }
}
