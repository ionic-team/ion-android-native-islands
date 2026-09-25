package io.ionic.libs.ionnativeislandslib

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Injects `window.nativeIslandsScroll_<carrier>`, which delivers scroll samples on
 * the main thread instead of through a plugin call. Install on the main thread
 * before the page loads. Where the WebView cannot, samples keep using the plugin call.
 */
object NativeIslandsScrollChannel {
    @JvmStatic
    fun install(
        webView: WebView,
        carrier: String,
        allowedOrigins: Set<String>,
        receive: (String) -> Unit,
    ) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        // Capacitor's rules can include the server URL's path, which the listener rejects.
        val origins = allowedOrigins.mapNotNullTo(HashSet()) { rule ->
            val uri = Uri.parse(rule)
            if (uri.scheme != null && uri.authority != null) "${uri.scheme}://${uri.authority}" else null
        }
        try {
            WebViewCompat.addWebMessageListener(webView, "nativeIslandsScroll_$carrier", origins) { _, message, _, isMainFrame, _ ->
                val data = message.data
                if (isMainFrame && data != null) receive(data)
            }
        } catch (_: IllegalArgumentException) {
            // Invalid origin rules or a name in use: samples keep using the plugin call.
        }
    }
}
