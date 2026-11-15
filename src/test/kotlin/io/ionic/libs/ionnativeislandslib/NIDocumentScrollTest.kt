package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIDocumentScrollTest {
    @Test
    fun `a document that cannot scroll is at rest while a promoted scroller moves the WebView`() {
        val scroll = NIDocumentScroll()
        scroll.update(NIDocumentScrollRange(0f, 0f))

        // A fullscreen feed scrolled 784 CSS px at 2.55 screen px each.
        assertEquals(Pair(0f, 0f), scroll.shown(webScrollX = 0, webScrollY = 1998, zoomed = false))
    }

    @Test
    fun `a document that scrolls is read from the WebView`() {
        val scroll = NIDocumentScroll()
        scroll.update(NIDocumentScrollRange(0f, 1200f))

        assertEquals(Pair(0f, 500f), scroll.shown(webScrollX = 300, webScrollY = 500, zoomed = false))
    }

    @Test
    fun `without a range from the page the WebView's scroll is the document's`() {
        val scroll = NIDocumentScroll()
        assertEquals(Pair(10f, 1998f), scroll.shown(webScrollX = 10, webScrollY = 1998, zoomed = false))

        scroll.update(NIDocumentScrollRange(0f, 0f))
        scroll.update(null)
        assertEquals(Pair(10f, 1998f), scroll.shown(webScrollX = 10, webScrollY = 1998, zoomed = false))
    }

    @Test
    fun `pinch zoom pans a document that cannot scroll`() {
        val scroll = NIDocumentScroll()
        scroll.update(NIDocumentScrollRange(0f, 0f))

        assertEquals(Pair(120f, 340f), scroll.shown(webScrollX = 120, webScrollY = 340, zoomed = true))
    }
}
