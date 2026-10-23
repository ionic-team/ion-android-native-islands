package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NIPathTopologyValidationTest {
    private val controller = NativeIslandsController { _, _ -> }

    @Test
    fun `nested component path and motion dependencies are accepted`() {
        assertNull(
            controller.validateLayout(
                components = JSONArray().put(component()),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = JSONObject(),
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `opacity is optional and must lie between zero and one`() {
        fun error(opacity: Any) = controller.validateLayout(
            components = JSONArray().put(component().put("opacity", opacity)),
            order = JSONArray().put("map"),
            exclusions = JSONObject(),
            cutouts = JSONObject(),
            scrollContainers = containers(),
        )

        assertNull(error(0.5))
        assertNull(error(0))
        assertEquals("component 'map' has an invalid opacity", error(1.5))
        assertEquals("component 'map' has an invalid opacity", error("0.5"))
    }

    @Test
    fun `a tint is a region with a css color`() {
        fun error(color: Any) = controller.validateLayout(
            components = JSONArray().put(component()),
            order = JSONArray().put("map"),
            exclusions = JSONObject(),
            cutouts = JSONObject(),
            scrollContainers = containers(),
            tints = JSONObject().put(
                "map",
                JSONArray().put(
                    JSONObject()
                        .put("rect", JSONObject().put("x", 0).put("y", 0).put("w", 10).put("h", 10))
                        .put("coordinateSpace", "document")
                        .put("scrollPath", JSONArray())
                        .put("color", color),
                ),
            ),
        )

        assertNull(error(JSONArray(listOf(20, 16, 12, 0.22))))
        assertEquals("tint 0 for 'map' has an invalid color", error(JSONArray(listOf(20, 16, 12, 1.5))))
        assertEquals("tint 0 for 'map' has an invalid color", error(JSONArray(listOf(20, 16, 12))))
        assertEquals("tint 0 for 'map' has an invalid color", error(JSONArray(listOf(256, 16, 12, 0.2))))
    }

    @Test
    fun `tint gradients reject invalid stops before they reach the shader`() {
        fun error(stops: Any) = controller.validateLayout(
            components = JSONArray().put(component()),
            order = JSONArray().put("map"),
            exclusions = JSONObject(),
            cutouts = JSONObject(),
            scrollContainers = containers(),
            tints = JSONObject().put("map", JSONArray().put(
                JSONObject()
                    .put("rect", JSONObject().put("x", 0).put("y", 0).put("w", 10).put("h", 10))
                    .put("coordinateSpace", "document")
                    .put("scrollPath", JSONArray())
                    .put("color", JSONArray(listOf(251, 250, 249, 1)))
                    .put("alphaStops", stops),
            )),
        )

        assertNull(error(JSONArray("[[0,1],[0.8,1],[1,0]]")))
        for (stops in listOf(
            "[]", "[[0,1]]", "[[0,1],[0.9,0],[0.8,0],[1,0]]",
            "[[0,1],[1,2]]", "[[0,1],[1,\"0\"]]", "[[0.1,1],[1,0]]",
            "[[0,1],[0.9,0]]", "[[0,1,2],[1,0]]",
            "[[0,1],[0.1,1],[0.2,1],[0.3,1],[0.4,1],[0.5,1],[0.6,1],[0.7,1],[1,0]]",
        )) assertEquals("tint 0 for 'map' has invalid alphaStops", error(JSONArray(stops)))
        assertEquals("tint 0 for 'map' has invalid alphaStops", error("bad"))
    }

    @Test
    fun `component path must follow the declared topology`() {
        val component = component().put(
            "scrollPath",
            JSONArray().put("inner"),
        )

        assertEquals(
            "component 'map' scrollPath is inconsistent with scroll container 'inner'",
            controller.validateLayout(
                components = JSONArray().put(component),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = JSONObject(),
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `motion dependencies must contain the component path`() {
        val component = component().put(
            "motionDependencies",
            JSONArray().put("inner"),
        )

        assertEquals(
            "component 'map' motionDependencies must include its scrollPath",
            controller.validateLayout(
                components = JSONArray().put(component),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = JSONObject(),
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `container paths cannot skip an ancestor`() {
        val values = containers()
        values.getJSONObject(1).put("scrollPath", JSONArray())

        assertEquals(
            "component 'map' scrollPath is inconsistent with scroll container 'inner'",
            controller.validateLayout(
                components = JSONArray().put(component()),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = JSONObject(),
                scrollContainers = values,
            ),
        )
    }

    @Test
    fun `viewport overlay and independently scrolling regions are accepted`() {
        val component = component()
            .put("plane", "overlay")
            .put("coordinateSpace", "viewport")
            .put("scrollPath", JSONArray())
        val cutouts = JSONObject().put(
            "map",
            JSONArray()
                .put(region("document", JSONArray().put("outer").put("inner")))
                .put(region("viewport", JSONArray())),
        )

        assertNull(
            controller.validateLayout(
                components = JSONArray().put(component),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = cutouts,
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `plane and coordinate space are independent`() {
        for ((plane, coordinateSpace) in listOf(
            "underlay" to "document",
            "underlay" to "viewport",
            "overlay" to "document",
            "overlay" to "viewport",
        )) {
            val component = component()
                .put("plane", plane)
                .put("coordinateSpace", coordinateSpace)
                .put("scrollPath", JSONArray())
                .put("motionDependencies", JSONArray())

            assertEquals(
                null,
                controller.validateLayout(
                    components = JSONArray().put(component),
                    order = JSONArray().put("map"),
                    exclusions = JSONObject(),
                    cutouts = JSONObject(),
                    scrollContainers = JSONArray(),
                ),
            )
        }
    }

    @Test
    fun `a viewport region may carry a scroll path it actually depends on`() {
        val cutouts = JSONObject().put(
            "map",
            JSONArray().put(region("viewport", JSONArray().put("outer"))),
        )

        assertNull(
            controller.validateLayout(
                components = JSONArray().put(component()),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = cutouts,
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `a viewport region path is still held to the topology`() {
        val cutouts = JSONObject().put(
            "map",
            JSONArray().put(region("viewport", JSONArray().put("inner"))),
        )

        assertEquals(
            "cutout 0 for 'map' scrollPath is inconsistent with scroll container 'inner'",
            controller.validateLayout(
                components = JSONArray().put(component()),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = cutouts,
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `region paths must be motion dependencies of their owner`() {
        val component = component().put(
            "motionDependencies",
            JSONArray().put("outer"),
        ).put(
            "scrollPath",
            JSONArray().put("outer"),
        )
        val cutouts = JSONObject().put(
            "map",
            JSONArray().put(region("document", JSONArray().put("outer").put("inner"))),
        )

        assertEquals(
            "component 'map' motionDependencies must include its cutout scrollPath",
            controller.validateLayout(
                components = JSONArray().put(component),
                order = JSONArray().put("map"),
                exclusions = JSONObject(),
                cutouts = cutouts,
                scrollContainers = containers(),
            ),
        )
    }

    @Test
    fun `the planner's fixed-pane layout survives production validation`() {
        val payload = JSONObject(
            requireNotNull(javaClass.classLoader.getResourceAsStream("fixed-pane-layout.json"))
                .bufferedReader()
                .use { it.readText() },
        )
        val components = payload.getJSONArray("components")
        val component = components.getJSONObject(0)

        assertEquals("viewport", component.getString("coordinateSpace"))
        assertEquals(1, component.getJSONArray("scrollPath").length())
        assertNull(
            controller.validateLayout(
                components = components,
                order = payload.getJSONArray("order"),
                exclusions = payload.getJSONObject("exclusions"),
                cutouts = payload.getJSONObject("cutouts"),
                scrollContainers = payload.getJSONArray("scrollContainers"),
                documentRange = payload.getDouble("documentRange").toFloat(),
            ),
        )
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

    private fun containers(): JSONArray =
        JSONArray()
            .put(
                container(
                    id = "outer",
                    path = JSONArray(),
                    rect = rect(0.0, 0.0, 400.0, 700.0),
                    contentHeight = 1400.0,
                ),
            )
            .put(
                container(
                    id = "inner",
                    path = JSONArray().put("outer"),
                    rect = rect(20.0, 400.0, 320.0, 240.0),
                    contentHeight = 900.0,
                ),
            )

    private fun container(
        id: String,
        path: JSONArray,
        rect: JSONObject,
        contentHeight: Double,
    ): JSONObject =
        JSONObject()
            .put("id", id)
            .put("scrollPath", path)
            .put("rect", rect)
            .put("contentWidth", 400.0)
            .put("contentHeight", contentHeight)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)

    private fun region(
        coordinateSpace: String,
        scrollPath: JSONArray,
    ): JSONObject =
        JSONObject()
            .put("rect", rect(20.0, 40.0, 80.0, 60.0))
            .put("scrollPath", scrollPath)
            .put("coordinateSpace", coordinateSpace)

    private fun rect(
        x: Double,
        y: Double,
        width: Double,
        height: Double,
    ): JSONObject =
        JSONObject()
            .put("x", x)
            .put("y", y)
            .put("w", width)
            .put("h", height)
            .put("r", JSONArray(listOf(0.0, 0.0, 0.0, 0.0)))
}
