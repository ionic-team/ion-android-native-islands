package io.ionic.libs.ionnativeislandslib

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Installs the WebView listeners the page posts scroll offsets and direct operations to. Pass
 * [NativeIslandsController.receiveScrollOffsets] and [NativeIslandsController.receiveDirect].
 */
object NativeIslandsScrollChannel {
    @JvmStatic
    fun install(
        webView: WebView,
        carrier: String,
        allowedOrigins: Set<String>,
        receiveScrollOffsets: (String) -> Unit,
        receiveDirect: (message: String, reply: (String) -> Unit) -> Unit,
    ) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val origins = allowedOrigins.mapNotNullTo(HashSet()) { rule ->
            val uri = Uri.parse(rule)
            if (uri.scheme != null && uri.authority != null) "${uri.scheme}://${uri.authority}" else null
        }
        // An origin rule WebView rejects leaves that channel out; the page falls back to plugin calls.
        try {
            WebViewCompat.addWebMessageListener(webView, "nativeIslandsScroll_$carrier", origins) { _, message, _, isMainFrame, _ ->
                val data = message.data
                if (isMainFrame && data != null) receiveScrollOffsets(data)
            }
        } catch (_: IllegalArgumentException) {
        }
        try {
            WebViewCompat.addWebMessageListener(webView, "nativeIslandsDirect_$carrier", origins) { _, message, _, isMainFrame, replyProxy ->
                val data = message.data
                if (isMainFrame && data != null) receiveDirect(data, replyProxy::postMessage)
            }
        } catch (_: IllegalArgumentException) {
        }
    }
}
