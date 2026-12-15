package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeIslandsLaunchCacheTest {
    @Test
    fun `a snapshot keeps its portal and properties`() {
        val component = IslandComponent(
            id = "native-island-1",
            type = "app-preview",
            rect = IslandRect(24f, 64f, 180f, 180f, NICornerRadii(20f)),
            interactive = false,
            active = true,
            plane = NIHostPlane.OVERLAY,
            coordinateSpace = NICoordinateSpace.VIEWPORT,
            opacity = 0.9f,
            portal = "card:weather",
            transitionTag = "hero-weather",
        )
        val snapshot = NativeIslandsLaunchCache.Snapshot(
            canvasColor = "#10141c",
            order = listOf("native-island-1"),
            entries = listOf(
                NativeIslandsLaunchCache.Entry(component, mapOf("title" to "Weather", "tags" to listOf("a", "b"))),
            ),
        )
        val restored = requireNotNull(NativeIslandsLaunchCache.deserialize(NativeIslandsLaunchCache.serialize(snapshot)))
        assertEquals(snapshot, restored)
    }

    @Test
    fun `only a first layout soon after launch is cached, and only while the screen settles`() {
        val second = 1_000_000_000L
        assertTrue(NativeIslandsLaunchCache.inLaunchWindow(0L, 2 * second, 4 * second))
        assertFalse(NativeIslandsLaunchCache.inLaunchWindow(0L, 2 * second, 6 * second))
        // A page that loads the islands with a later screen sends its first layout only once there.
        assertFalse(NativeIslandsLaunchCache.inLaunchWindow(0L, 90 * second, 90 * second))
    }
}
