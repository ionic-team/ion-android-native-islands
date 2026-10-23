package io.ionic.libs.ionnativeislandslib

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

object NativeIslandsScrollChannel {
    @JvmStatic
    fun install(
        webView: WebView,
        carrier: String,
        allowedOrigins: Set<String>,
        controller: NativeIslandsController,
    ) {
        install(webView, carrier, allowedOrigins, controller::receiveScrollOffsets)
    }

    @JvmStatic
    fun install(
        webView: WebView,
        carrier: String,
        allowedOrigins: Set<String>,
        receive: (String) -> Unit,
    ) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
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
        }
        try {
            WebViewCompat.addWebMessageListener(webView, "nativeIslandsDirect_$carrier", origins) { _, message, _, isMainFrame, replyProxy ->
                val data = message.data
                if (isMainFrame && data != null) {
                    NativeIslandsController.withDirectReply(
                        reply = { response ->
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                                replyProxy.postMessage(response)
                            }
                        },
                    ) {
                        receive(data)
                    }
                }
            }
        } catch (_: IllegalArgumentException) {
        }
    }
}
