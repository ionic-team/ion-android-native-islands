package io.ionic.libs.ionnativeislandslib

import android.view.View
import android.webkit.WebView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Finds the native scene that contains a WebView and all of its island planes. */
object NativeIslandsScenes {
    private val scenes = WeakHashMap<WebView, WeakReference<View>>()

    @JvmStatic
    @Synchronized
    fun find(webView: WebView): View? = scenes[webView]?.get()

    @Synchronized
    internal fun register(webView: WebView, scene: View) {
        scenes[webView] = WeakReference(scene)
    }

    @Synchronized
    internal fun unregister(webView: WebView) {
        scenes.remove(webView)
    }
}
