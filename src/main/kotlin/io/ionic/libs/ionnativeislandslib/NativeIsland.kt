package io.ionic.libs.ionnativeislandslib

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View

/**
 * A native island: a platform view the container hosts + positions. Islands are created
 * lazily by `type` as the ledger first references them, and receive scoped `command`s
 * from the web side through the islands controller.
 */
interface NativeIsland {
    val view: View

    /** OVERLAY island (§6.1): composites ABOVE the WebView (glass sheet). Type-level. */
    val overlay: Boolean get() = false

    fun command(method: String, params: Map<String, Any?>)
    fun onResume()
    fun onPause()
    fun onDestroy()

    /** BATTERY: the container reports viewport entry/exit — sensor islands pause offscreen. */
    fun setViewportVisible(visible: Boolean) {}

    /** Capture THIS island's own view (never the window — feedback-immune by construction).
     *  Default = software draw at HALF resolution: this is a debug preview — quarter the
     *  pixels, quarter the cost (draw, encode, bridge payload, decode) with no visible loss.
     *  Islands whose content only exists on a GPU surface (camera preview, map, hardware-only
     *  render pipelines) override with their surface's own snapshot API. */
    fun captureView(cb: (Bitmap?) -> Unit) {
        val v = view
        if (v.width < 2 || v.height < 2) { cb(null); return }
        try {
            val bmp = Bitmap.createBitmap(v.width / 2, v.height / 2, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.scale(0.5f, 0.5f)
            v.draw(c)
            cb(bmp)
        } catch (e: Exception) { cb(null) }
    }
}

/**
 * Commands that answer with a value (a captured photo, a measurement). The controller
 * tries this first; returning `false` falls through to plain `command(...)`. The
 * completion's JSON object is response-validated before it reaches the web.
 */
interface NativeIslandResponding {
    fun command(
        method: String,
        params: Map<String, Any?>,
        completion: (Map<String, Any?>?) -> Unit,
    ): Boolean
}

/**
 * Native→web events. The controller installs the sink when the island is created and
 * adds `island: <id>` to every payload, so emitted events always satisfy the
 * `{island, ...payload}` envelope — islands cannot forge or omit their identity.
 */
interface NativeIslandEventEmitting {
    var eventSink: ((event: String, payload: Map<String, Any?>) -> Unit)?
}

/**
 * OBSERVE-TEE (Sentinel corollary): ownership routes a gesture to ONE layer; OBSERVATION may
 * tee to any island view implementing this — the container forwards coordinates at native
 * event rate, zero bridge. Observation is not transfer: the touch-ownership rule is untouched,
 * so a page scroll stays a page scroll while the island reacts under the finger crossing it.
 */
interface TouchObserver { fun observeTouch(x: Float, y: Float, down: Boolean) }
