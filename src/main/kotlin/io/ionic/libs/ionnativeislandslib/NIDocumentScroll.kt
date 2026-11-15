package io.ionic.libs.ionnativeislandslib

/** How far the page's document scrolls, CSS px. */
internal data class NIDocumentScrollRange(val x: Float, val y: Float)

/**
 * The document's part of the WebView's scroll. Chromium promotes a scroller that fills the viewport
 * to root scroller, and the WebView's scroll then follows it while the document stays put. Along an
 * axis the page says its document cannot scroll, the document's scroll is 0; until the page says,
 * it is the WebView's.
 */
internal class NIDocumentScroll {
    private var range: NIDocumentScrollRange? = null

    /** The range the page last sent; null forgets it. */
    fun update(next: NIDocumentScrollRange?) {
        range = next
    }

    /** The document's scroll, screen px, out of the WebView's; a pinch-zoomed page pans by the WebView's. */
    fun shown(webScrollX: Int, webScrollY: Int, zoomed: Boolean): Pair<Float, Float> {
        val known = range?.takeUnless { zoomed } ?: return Pair(webScrollX.toFloat(), webScrollY.toFloat())
        return Pair(
            if (known.x > 0f) webScrollX.toFloat() else 0f,
            if (known.y > 0f) webScrollY.toFloat() else 0f,
        )
    }
}
