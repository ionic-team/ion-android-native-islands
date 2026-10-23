package io.ionic.libs.ionnativeislandslib

import android.graphics.Rect
import android.view.View

/**
 * A native component hosted in a web document.
 *
 * The runtime owns positioning and input routing. Implementations own their view,
 * properties, and resources.
 */
interface NativeIsland {
    val view: View

    fun create(properties: Map<String, Any?>) {}
    fun update(properties: Map<String, Any?>) {}
    fun onResume() {}
    fun onPause() {}
    fun onDestroy() {}
    fun setViewportVisible(visible: Boolean) {}
}

interface NativeIslandEventEmitting {
    var eventSink: ((event: String, payload: Map<String, Any?>) -> Unit)?
}

interface NativeIslandSurfaceClip {
    fun setVisibleRect(rect: Rect?)
}
