package io.ionic.libs.ionnativeislandslib

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

internal class NIWeakReferenceRegistry<K : Any, V : Any> {
    private val values = WeakHashMap<K, WeakReference<V>>()

    @Synchronized
    fun put(key: K, value: V) {
        values[key] = WeakReference(value)
    }

    @Synchronized
    fun get(key: K): V? = values[key]?.get()

    @Synchronized
    fun remove(key: K) {
        values.remove(key)
    }
}

/** Finds the native scene that contains a WebView and all of its island planes. */
object NativeIslandsScenes {
    private val scenes = NIWeakReferenceRegistry<WebView, View>()

    @JvmStatic
    fun find(webView: WebView): View? = scenes.get(webView)

    internal fun register(webView: WebView, scene: ViewGroup) {
        scenes.put(webView, scene)
    }

    internal fun unregister(webView: WebView) {
        scenes.remove(webView)
    }
}
