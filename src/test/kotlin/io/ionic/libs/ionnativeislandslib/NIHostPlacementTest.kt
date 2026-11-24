package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NIHostPlacementTest {
    private class RecordingHost : NIPlacementHost {
        override var isStowed: Boolean = true
        override var isCulled: Boolean = false
        override var hostTransitionName: String? = null
        override var islandAlpha: Float = 1f
        var placeCalls = 0
        var clipCalls = 0
        var cullCalls = 0
        var placedLeft = 0f
        var placedTop = 0f
        var placedWidth = 0
        var placedHeight = 0

        override fun stow() {
            isStowed = true
            hostTransitionName = null
            islandAlpha = 1f
        }

        override fun cull() {
            cullCalls++
            isCulled = true
        }

        override fun layOutBody(width: Int, height: Int, radii: NICornerRadii) {
            isStowed = false
        }

        override fun place(left: Float, top: Float, width: Int, height: Int, matrix: NIPlaneMap) {
            placeCalls++
            isCulled = false
            placedLeft = left
            placedTop = top
            placedWidth = width
            placedHeight = height
        }

        override fun clip(
            cutouts: List<NIVisualCutout>,
            tints: List<NITint>,
            scrollports: List<NIVisualCutout>,
            viewport: NIVisualCutout,
            blurs: List<NIBlur>,
        ) {
            clipCalls++
        }
    }

    private fun component(
        id: String,
        y: Float,
        transitionTag: String? = null,
        scrollPath: List<String> = emptyList(),
        opacity: Float = 1f,
    ) = IslandComponent(
        id = id,
        type = "test.island",
        rect = IslandRect(10f, y, 100f, 80f, NICornerRadii.SQUARE),
        interactive = true,
        active = true,
        scrollPath = scrollPath,
        transitionTag = transitionTag,
        opacity = opacity,
    )

    private fun reposition(host: RecordingHost, component: IslandComponent, documentY: Float, density: Float = 1f) =
        NIHostPlacement.repositionHosts(
            ids = listOf(component.id),
            hosts = mapOf(component.id to host),
            components = mapOf(component.id to component),
            layout = NILayout(listOf(component), listOf(component.id)),
            projection = NIScreenProjection(1f, 0f, documentY, 400f, 800f, NIInnerScrollState(), emptyMap(), null),
            density = density,
            visibleIds = HashSet(),
            onIslandVisibility = null,
        )

    @Test
    fun `layOut applies and clears transitionTag on host`() {
        val host = RecordingHost()
        val rect = IslandRect(0f, 0f, 100f, 80f, NICornerRadii.SQUARE)

        NIHostPlacement.layOut(host, component("card", 0f, transitionTag = "hero-card"), rect, density = 2f)
        assertFalse(host.isStowed)
        assertEquals("hero-card", host.hostTransitionName)

        NIHostPlacement.layOut(host, component("card", 0f, transitionTag = null), rect, density = 2f)
        assertNull(host.hostTransitionName)
    }

    @Test
    fun `placement sets the page's opacity on the island, never the host alpha a transition animates`() {
        val host = RecordingHost()
        val card = component("card", y = 100f, transitionTag = "hero-card", opacity = 0.4f)
        NIHostPlacement.layOut(host, card, card.rect!!, density = 1f)

        reposition(host, card, documentY = 0f)
        assertEquals(0.4f, host.islandAlpha)
        assertEquals("hero-card", host.hostTransitionName)

        // Culled, the island keeps its opacity for when it comes back.
        reposition(host, card, documentY = 2000f)
        assertTrue(host.isCulled)
        assertEquals(0.4f, host.islandAlpha)

        host.stow()
        assertEquals(1f, host.islandAlpha)
        assertNull(host.hostTransitionName)
    }

    @Test
    fun `offscreen host is culled without place or clip and placed again when scrolled into view`() {
        val host = RecordingHost()
        // 800px viewport at density 2: cull margin 120px, visibility margin 400px.
        val card = component("card", y = 1400f, transitionTag = "hero-card")
        val hosts = mapOf("card" to host)
        val components = mapOf("card" to card)
        val visibleIds = HashSet<String>()
        val visibilityEvents = ArrayList<Pair<String, Boolean>>()

        NIHostPlacement.layOut(host, card, card.rect!!, density = 2f)

        fun reposition(documentY: Float) {
            val projection = NIScreenProjection(
                scale = 1f,
                rootScrollX = 0f,
                documentY = documentY,
                viewportWidth = 400f,
                viewportHeight = 800f,
                scrollers = NIInnerScrollState(),
                motions = emptyMap(),
                pageTime = null,
            )
            NIHostPlacement.repositionHosts(
                ids = listOf("card"),
                hosts = hosts,
                components = components,
                layout = NILayout(listOf(card), listOf("card")),
                projection = projection,
                density = 2f,
                visibleIds = visibleIds,
                onIslandVisibility = { id, visible -> visibilityEvents.add(id to visible) },
            )
        }

        // Top 1400: past both margins.
        reposition(documentY = 0f)
        assertTrue(host.isCulled)
        assertEquals(0, host.placeCalls)
        assertEquals(0, host.clipCalls)
        assertTrue(visibilityEvents.isEmpty())

        // Top 1050: inside the visibility margin, outside the cull margin.
        reposition(documentY = 350f)
        assertTrue(host.isCulled)
        assertEquals(0, host.placeCalls)
        assertEquals(0, host.clipCalls)
        assertEquals(listOf("card" to true), visibilityEvents)

        // Top 880: inside the cull margin, placed where the page draws it.
        reposition(documentY = 520f)
        assertFalse(host.isCulled)
        assertEquals(1, host.placeCalls)
        assertEquals(1, host.clipCalls)
        assertEquals(880f, host.placedTop)

        // Bottom -220: above the cull margin, inside the visibility margin.
        reposition(documentY = 1700f)
        assertTrue(host.isCulled)
        assertEquals(1, host.placeCalls)
        assertEquals(1, host.clipCalls)
        assertEquals(listOf("card" to true), visibilityEvents)

        // Bottom -420: past the visibility margin.
        reposition(documentY = 1900f)
        assertTrue(host.isCulled)
        assertEquals(listOf("card" to true, "card" to false), visibilityEvents)

        // A stowed host is neither placed nor culled.
        host.stow()
        val culls = host.cullCalls
        reposition(documentY = 1000f)
        assertTrue(host.isStowed)
        assertEquals(culls, host.cullCalls)
        assertEquals(1, host.placeCalls)
        assertEquals(1, host.clipCalls)
    }

    @Test
    fun `host completely outside its scrollport is culled even inside viewport bounds`() {
        val scrollers = NIInnerScrollState()
        val pane = NIScrollContainer(
            id = "pane",
            rect = IslandRect(0f, 100f, 400f, 200f, NICornerRadii.SQUARE),
            contentWidth = 400f,
            contentHeight = 2000f,
            offsetX = 0f,
            offsetY = 0f,
        )
        scrollers.replaceTopology(listOf(pane))
        val card = component("card", y = 400f, scrollPath = listOf("pane"))
        val host = RecordingHost()
        NIHostPlacement.layOut(host, card, card.rect!!, density = 1f)

        NIHostPlacement.repositionHosts(
            ids = listOf("card"),
            hosts = mapOf("card" to host),
            components = mapOf("card" to card),
            layout = NILayout(listOf(card), listOf("card")),
            projection = NIScreenProjection(1f, 0f, 0f, 400f, 800f, scrollers, emptyMap(), null),
            density = 1f,
            visibleIds = HashSet(),
            onIslandVisibility = null,
        )
        assertTrue(host.isCulled)
        assertEquals(0, host.clipCalls)

        // Scrolled into the pane.
        scrollers.replaceTopology(listOf(pane.copy(offsetY = 200f)))
        NIHostPlacement.repositionHosts(
            ids = listOf("card"),
            hosts = mapOf("card" to host),
            components = mapOf("card" to card),
            layout = NILayout(listOf(card), listOf("card")),
            projection = NIScreenProjection(1f, 0f, 0f, 400f, 800f, scrollers, emptyMap(), null),
            density = 1f,
            visibleIds = HashSet(),
            onIslandVisibility = null,
        )
        assertFalse(host.isCulled)
        assertEquals(1, host.placeCalls)
        assertEquals(1, host.clipCalls)
    }

    @Test
    fun `snapped overlay bounds stay under half dp at fractional 2_625x while underlay adds 2px bleed`() {
        val density = 2.625f
        val samples = listOf(
            // Whole size at an origin near a half pixel.
            IslandRect(117.71f, 154.19f, 176f, 176f, NICornerRadii.SQUARE),
            // Size off by 0.01 CSS px.
            IslandRect(117.71f, 154.10f, 176.01f, 176.01f, NICornerRadii.SQUARE),
            // Origin just past a half pixel.
            IslandRect(117.90f, 154.09f, 176.00f, 176.00f, NICornerRadii.SQUARE),
        )
        for (rect in samples) {
            val overlay = IslandComponent(
                id = "overlay",
                type = "test.island",
                rect = rect,
                interactive = true,
                active = true,
                plane = NIHostPlane.OVERLAY,
            )
            val overlayHost = RecordingHost()
            NIHostPlacement.layOut(overlayHost, overlay, rect, density = density)
            NIHostPlacement.repositionHosts(
                ids = listOf("overlay"),
                hosts = mapOf("overlay" to overlayHost),
                components = mapOf("overlay" to overlay),
                layout = NILayout(listOf(overlay), listOf("overlay")),
                projection = NIScreenProjection(density, 0f, 0f, 1080f, 2400f, NIInnerScrollState(), emptyMap(), null),
                density = density,
                visibleIds = HashSet(),
                onIslandVisibility = null,
            )
            val dxDp = abs(overlayHost.placedLeft / density - rect.x)
            val dyDp = abs(overlayHost.placedTop / density - rect.y)
            val dwDp = abs(overlayHost.placedWidth / density - rect.width)
            val dhDp = abs(overlayHost.placedHeight / density - rect.height)
            assertTrue("overlay drift exceeded 0.5dp: dx=$dxDp dy=$dyDp dw=$dwDp dh=$dhDp", maxOf(dxDp, dyDp, dwDp, dhDp) < 0.5f)
        }

        val underlayRect = IslandRect(117.71f, 154.19f, 176f, 176f, NICornerRadii.SQUARE)
        val underlay = IslandComponent(
            id = "underlay",
            type = "test.island",
            rect = underlayRect,
            interactive = true,
            active = true,
            plane = NIHostPlane.UNDERLAY,
        )
        val underlayHost = RecordingHost()
        NIHostPlacement.layOut(underlayHost, underlay, underlayRect, density = density)
        NIHostPlacement.repositionHosts(
            ids = listOf("underlay"),
            hosts = mapOf("underlay" to underlayHost),
            components = mapOf("underlay" to underlay),
            layout = NILayout(listOf(underlay), listOf("underlay")),
            projection = NIScreenProjection(density, 0f, 0f, 1080f, 2400f, NIInnerScrollState(), emptyMap(), null),
            density = density,
            visibleIds = HashSet(),
            onIslandVisibility = null,
        )
        // 176 * 2.625 = 462px plus the 2px bleed.
        assertEquals(464, underlayHost.placedWidth)
        assertEquals(464, underlayHost.placedHeight)
        assertEquals(0.7619f, underlayHost.placedWidth / density - underlayRect.width, 0.0002f)
    }
}
