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
            webViewOrigin = 0f to 24.5f,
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

    @Test
    fun `an island its scroller and clips leave whole is kept without them, and one they cut is left out`() {
        val radii = NICornerRadii(0f)
        val screen = NIScrollContainer("screen", IslandRect(0f, 56f, 400f, 800f, radii), 400f, 2000f, 0f, 120f)
        val stage = NIRegion(IslandRect(0f, 56f, 400f, 800f, radii), emptyList(), NICoordinateSpace.DOCUMENT)
        fun island(id: String, y: Float) = IslandComponent(
            id = id,
            type = "location-button",
            rect = IslandRect(24f, y, 200f, 40f, radii),
            interactive = true,
            active = true,
            scrollPath = listOf("screen"),
            clips = listOf(stage),
        )
        val layout = NILayout(
            components = listOf(island("top", 80f), island("edge", 830f), island("below", 1400f)),
            order = listOf("top", "edge", "below"),
            scrollContainers = listOf(screen),
        )
        val entries = NativeIslandsLaunchCache.entries(layout) { emptyMap() }
        // Saved while scrolled: a launch starts at the top, where the rect already puts it.
        assertEquals(listOf("top"), entries.map { it.component.id })
        assertEquals(emptyList<String>(), entries.single().component.scrollPath)
        assertEquals(emptyList<NIRegion>(), entries.single().component.clips)
        assertEquals(80f, entries.single().component.rect?.y)

        val stuck = layout.copy(scrollContainers = listOf(screen.copy(sticky = NISticky(null, screen.rect, screen.rect, top = 0f))))
        assertTrue(NativeIslandsLaunchCache.entries(stuck) { emptyMap() }.isEmpty())
    }
}
