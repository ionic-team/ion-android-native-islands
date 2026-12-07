package io.ionic.libs.ionnativeislandslib

import android.annotation.SuppressLint
import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.graphics.toColorInt
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The launch snapshot's islands, made before the WebView, for a host that shows a view in its first
 * frame. A [NativeIslandsController] in the same window takes them over when it installs its
 * container, so they are made once.
 */
object NativeIslandsFirstFrame {
    /**
     * A view showing the launch snapshot's islands where the page last put them, on a window-sized
     * layer that takes no touches; null when there is no snapshot to show or one of its types is not
     * registered yet.
     */
    @JvmStatic
    fun make(activity: Activity): View? {
        val snapshot = NativeIslandsLaunchCache.load(activity.applicationContext) ?: return null
        if (!snapshot.entries.all { NativeIslandsRegistry.entry(it.component.type) != null }) return null
        val layer = Layer(activity, snapshot)
        val density = activity.resources.displayMetrics.density
        val entries = snapshot.entries.associateBy { it.component.id }
        // In the page's paint order, the underlay islands below the overlay ones.
        for (saved in snapshot.order.mapNotNull(entries::get).sortedBy { it.component.plane }) {
            val component = saved.component
            val rect = component.shownRect ?: continue
            val registration = NativeIslandsRegistry.entry(component.type) ?: continue
            val island = try {
                registration.factory(activity, activity).also { it.create(saved.properties) }
            } catch (_: Exception) {
                // The controller drops the snapshot if it fails there too.
                layer.destroyIslands()
                return null
            }
            layer.islands[component.id] = island
            val host = NativeIslandHost(activity, island.view, registration.accessibility, protectedSurface = false)
            layer.addView(host, FrameLayout.LayoutParams(1, 1))
            NIHostPlacement.layOut(host, component, rect, density)
            host.islandAlpha = component.opacity
            // Where the container puts an unturned island on an unscrolled page, to the pixel.
            val underlay = component.plane == NIHostPlane.UNDERLAY
            val bleed = if (underlay) UNDERLAY_BLEED_PX else 0
            host.place(
                if (underlay) floor(rect.x * density) else (rect.x * density).roundToInt().toFloat(),
                if (underlay) floor(rect.y * density) else (rect.y * density).roundToInt().toFloat(),
                ceil(rect.width * density).toInt() + bleed,
                ceil(rect.height * density).toInt() + bleed,
                NIPlaneMap.IDENTITY,
            )
        }
        if (layer.islands.isEmpty()) return null
        if (snapshot.entries.any { it.component.plane == NIHostPlane.UNDERLAY }) {
            // What the container fills under the page while islands show through it.
            snapshot.canvasColor?.let { runCatching { it.toColorInt() }.getOrNull() }?.let(layer::setBackgroundColor)
        }
        return layer
    }

    /**
     * Takes the islands of the first frame in `webView`'s window, with the snapshot they show, and
     * removes its layer; null when there is none.
     */
    internal fun take(webView: View?): Pair<NativeIslandsLaunchCache.Snapshot, Map<String, NativeIsland>>? {
        val layer = webView?.rootView?.findViewWithTag<Layer>(Layer.TAG) ?: return null
        if (layer.taken) return null
        layer.taken = true
        for (island in layer.islands.values) (island.view.parent as? ViewGroup)?.removeView(island.view)
        (layer.parent as? ViewGroup)?.removeView(layer)
        return layer.snapshot to layer.islands.toMap()
    }

    @SuppressLint("ViewConstructor")
    private class Layer(activity: Activity, val snapshot: NativeIslandsLaunchCache.Snapshot) : FrameLayout(activity) {
        val islands = LinkedHashMap<String, NativeIsland>()
        var taken = false

        init {
            tag = TAG
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        fun destroyIslands() {
            islands.values.forEach { runCatching { it.onDestroy() } }
            islands.clear()
        }

        // The islands are not interactive until the page lays them out; a touch passes to what is under.
        override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            // Removed before a controller took the islands over: nothing else will destroy them.
            if (!taken) destroyIslands()
        }

        companion object {
            val TAG = Any()
        }
    }
}
