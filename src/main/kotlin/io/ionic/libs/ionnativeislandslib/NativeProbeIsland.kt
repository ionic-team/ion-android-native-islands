package io.ionic.libs.ionnativeislandslib

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.TextView

/**
 * `<native-probe>` — the one island the runtime ships: a solid-color native view with a
 * text label. It exists so an integration can be proven end to end before any real
 * island is written: mount (`create`), attribute → command flow (`setColor`), native →
 * web events (`tap`), and the theme broadcast (`setTheme`) all cross the real bridge,
 * with zero native dependencies beyond the platform.
 */
class NativeProbeIsland(context: Context) : NativeIsland, NativeIslandEventEmitting {

    override var eventSink: ((String, Map<String, Any?>) -> Unit)? = null

    private val label = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 14f
        setBackgroundColor(Color.parseColor("#3d7eff"))
        setOnClickListener { eventSink?.invoke("tap", emptyMap()) }
    }
    override val view: View get() = label

    override fun command(method: String, params: Map<String, Any?>) {
        when (method) {
            "create", "setColor" -> {
                (params["color"] as? String)?.let {
                    try { label.setBackgroundColor(Color.parseColor(it)) } catch (_: IllegalArgumentException) {}
                }
                (params["label"] as? String)?.let { label.text = it }
            }
            // The probe's color is author-driven; the broadcast is accepted, not styled.
            "setTheme" -> Unit
        }
    }

    override fun onResume() {}
    override fun onPause() {}
    override fun onDestroy() {}
}
