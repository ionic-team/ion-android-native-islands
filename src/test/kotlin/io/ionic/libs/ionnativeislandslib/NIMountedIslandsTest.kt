package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NIMountedIslandsTest {
    private class Island(override val view: View) : NativeIsland {
        val calls = ArrayList<String>()

        override fun create(properties: Map<String, Any?>) {
            calls.add("create ${properties["title"]}")
            check(properties["title"] != "boom") { "boom" }
        }

        override fun update(properties: Map<String, Any?>) {
            calls.add("update ${properties["title"]}")
        }

        override fun onDestroy() {
            calls.add("destroy")
        }
    }

    private class Stage(override val viewContext: Context) : NIIslandStage {
        val calls = ArrayList<String>()

        override fun setIslandView(
            id: String,
            view: View,
            accessibility: NativeIslandAccessibility,
            protectedSurface: Boolean,
        ) {
            calls.add("show $id")
        }

        override fun removeIsland(id: String) {
            calls.add("remove $id")
        }

        override fun transferIsland(oldId: String, newId: String) {
            calls.add("transfer $oldId $newId")
        }

        override fun removeAllIslands() {
            calls.add("remove all")
        }
    }

    private val activity = Activity()
    private val stage = Stage(activity)
    private val errors = ArrayList<String>()
    private val islands = NIMountedIslands(
        events = { event, payload ->
            if (event == "islandError") errors.add(payload.getString("island") + (payload.opt("instance")?.let { "#$it" } ?: ""))
        },
        mainHandler = Handler(Looper.getMainLooper()),
        stage = { stage },
        activity = { activity },
        propertiesChanged = {},
    )

    init {
        made.clear()
        NativeIslandsRegistry.register(MAP) { context, _ -> Island(View(context)).also(made::add) }
        NativeIslandsRegistry.register(CAMERA) { context, _ -> Island(View(context)).also(made::add) }
        NativeIslandsRegistry.register(BROKEN) { _, _ -> throw IllegalStateException("no view") }
    }

    private fun component(id: String, type: String = MAP, active: Boolean = true, portal: String? = null) =
        IslandComponent(id, type, IslandRect(0f, 0f, 40f, 40f, NICornerRadii.SQUARE), false, active, portal = portal)

    private fun layout(vararg components: IslandComponent) = NILayout(components.toList(), components.map { it.id })

    private fun send(id: String, type: String = MAP, method: String = "update", title: String = "", instance: Int? = null): String? {
        var failed: String? = null
        islands.command(
            NIIslandCommand(id, type, method, mapOf("title" to title), instance),
            failure = { code, _ -> failed = code },
            complete = {},
        )
        return failed
    }

    @Test
    fun `an island keeps the type the page first used its id with`() {
        assertNull(send("one", MAP, "create", "first", 1))
        assertEquals("invalid_request", send("one", CAMERA))
        assertNull(send("one", MAP))
        islands.accept(layout(component("one", CAMERA)), adoptSnapshot = false)
        // The failure names the view instance the held create was for.
        assertEquals(listOf("one#1"), errors)
    }

    @Test
    fun `an id the layout leaves forgets its type, held commands and failure`() {
        islands.accept(layout(component("gone", "unregistered.type")), adoptSnapshot = false)
        assertNull(send("held", MAP, "create", "stale", 1))
        assertEquals(listOf("gone"), errors)

        islands.accept(layout(component("other", active = false)), adoptSnapshot = false)
        islands.accept(layout(component("gone"), component("held", CAMERA)), adoptSnapshot = false)

        assertEquals(listOf("gone"), errors)
        assertEquals(2, made.size)
        assertEquals(listOf<String>(), made.flatMap { it.calls })
    }

    @Test
    fun `a create for the instance native keeps updates it and another instance recreates it`() {
        islands.accept(layout(component("one")), adoptSnapshot = false)
        send("one", method = "create", title = "a", instance = 1)
        send("one", method = "create", title = "b", instance = 1)
        send("one", method = "create", title = "c", instance = 2)

        assertEquals(2, made.size)
        assertEquals(listOf("create a", "update b", "destroy"), made[0].calls)
        assertEquals(listOf("create c"), made[1].calls)
        assertEquals(listOf("show one", "show one"), stage.calls)
    }

    @Test
    fun `an island continuing another through a portal keeps its type and instance`() {
        islands.accept(layout(component("card", portal = "preview")), adoptSnapshot = false)
        send("card", method = "create", title = "card", instance = 7)
        islands.accept(layout(component("studio", portal = "preview")), adoptSnapshot = false)
        send("studio", method = "create", title = "studio", instance = 7)

        assertEquals(1, made.size)
        assertEquals(listOf("create card", "update studio"), made[0].calls)
        assertEquals(listOf("show card", "transfer card studio"), stage.calls)
        assertEquals("invalid_request", send("studio", CAMERA))
        assertEquals(mapOf("title" to "studio"), islands.properties("studio"))
    }

    @Test
    fun `a replacement that throws on create is taken down`() {
        islands.accept(layout(component("one")), adoptSnapshot = false)
        send("one", method = "create", title = "a", instance = 1)

        assertEquals("handler_failed", send("one", method = "create", title = "boom", instance = 2))

        assertEquals(listOf("create boom", "destroy"), made[1].calls)
        assertEquals(listOf("show one", "show one", "remove one"), stage.calls)
        assertEquals(listOf("one#2"), errors)
        assertEquals("handler_failed", send("one", title = "later"))
    }

    @Test
    fun `a failed mount names the latest instance the page created`() {
        send("one", BROKEN, "create", "first", 1)
        send("one", BROKEN, "create", "second", 2)
        islands.accept(layout(component("one", BROKEN)), adoptSnapshot = false)

        assertEquals(listOf("one#2"), errors)
    }

    @Test
    fun `a snapshot island made for the first frame is shown as it is and the page's create updates it`() {
        val first = Island(View(activity))
        val snapshot = NativeIslandsLaunchCache.Snapshot(
            canvasColor = null,
            order = listOf("one", "two"),
            entries = listOf(
                NativeIslandsLaunchCache.Entry(component("one"), mapOf("title" to "saved")),
                NativeIslandsLaunchCache.Entry(component("two"), mapOf("title" to "saved")),
            ),
        )

        val shown = islands.mountSnapshot(snapshot, made = mapOf("one" to first)) {}
        islands.accept(layout(component("one")), adoptSnapshot = true)
        send("one", method = "create", title = "live", instance = 1)

        assertEquals(listOf("one", "two"), shown.map { it.id })
        // Only the island the first frame did not make is made here.
        assertEquals(1, made.size)
        assertEquals(listOf("update live"), first.calls)
        assertEquals(listOf("show one", "show two", "remove two"), stage.calls)
    }

    @Test
    fun `first frame islands are destroyed when the snapshot cannot mount`() {
        val first = Island(View(activity))
        val snapshot = NativeIslandsLaunchCache.Snapshot(
            canvasColor = null,
            order = listOf("one"),
            entries = listOf(NativeIslandsLaunchCache.Entry(component("one", "unregistered.type"), emptyMap())),
        )

        assertEquals(emptyList<IslandComponent>(), islands.mountSnapshot(snapshot, made = mapOf("one" to first)) {})
        assertEquals(listOf("destroy"), first.calls)
    }

    private companion object {
        const val MAP = "test.mounted.map"
        const val CAMERA = "test.mounted.camera"
        const val BROKEN = "test.mounted.broken"
        val made = ArrayList<Island>()
    }
}
