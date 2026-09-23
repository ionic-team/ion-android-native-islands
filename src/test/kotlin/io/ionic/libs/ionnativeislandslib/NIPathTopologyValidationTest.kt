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
        // Origin and inner-scroll ancestry are independent: a pane pinned to
        // the viewport still scrolls what is inside it. The path is accepted on
        // the same terms as any other, so it must be a real topology and a
        // motion dependency of its owner.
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
        // The exact payload the web planner emits for an island inside a pane
        // pinned to the viewport, captured from it rather than described here.
        // An earlier rule rejected this combination outright, so the producer
        // could not reach native at all; only reading both sides found it.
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
            .put("r", 0.0)
}
