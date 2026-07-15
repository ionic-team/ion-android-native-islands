package io.ionic.libs.ionnativeislandslib

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * T1 — virtual HTTP (docs/ARCHITECTURE.md §5.5), Android backend. The web calls standard `fetch()` against the
 * virtual origin `https://ni.internal/…`; `shouldInterceptRequest` (wired in the app's MainActivity —
 * interception is a WebViewClient concern, which only the host app owns) routes it here, in-process,
 * no socket. Every call shows in the chrome://inspect Network panel with status/timing/body.
 *
 * Protocol (one shape, two backends — iOS is the `ni://bridge` scheme handler):
 *   POST /v1/command   headers: x-ni-island, x-ni-method, x-ni-params (base64 UTF-8 JSON) → {"value": …}
 *   GET  /v1/ping      → echo diagnostics (headers delivered? body? — body is ALWAYS invisible here:
 *                        WebResourceRequest exposes no body API, the asymmetry that made the protocol
 *                        header-carried in the first place; ping reports bodyBytes:-1 to say "unknowable")
 *   OPTIONS *          → 204 + CORS (the page origin https://localhost is foreign to ni.internal)
 *
 * Threading: shouldInterceptRequest runs on a WebView worker thread and needs a SYNCHRONOUS response;
 * command dispatch hops to main. A short latch bridges the two — blocking a WebView network thread is
 * exactly what interceptors are for (capped: commands 3s, everything else instant).
 */
object NIVirtualHttp {
    const val HOST = "ni.internal"
    @Volatile var allowedOrigins: Set<String> = emptySet()

    /** Installed by NativeIslandsPlugin.load(); all command paths share the native security gate. */
    @Volatile
    var commandRouter: ((Int, String, String, String, String, Map<String, Any?>, String?, (String) -> Unit) -> Unit)? = null

    fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url ?: return null
        if (url.host != HOST) return null
        val headers = HashMap<String, String>()
        for ((k, v) in request.requestHeaders ?: emptyMap()) headers[k.lowercase()] = v
        val origin = headers["origin"]
        if (origin != null && origin !in allowedOrigins) {
            return response(403, "Forbidden", """{"code":"permission_denied","error":"origin not allowed"}""", null)
        }
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return response(204, "No Content", "", origin)
        }

        return when (url.path) {
            "/v1/ping" -> response(
                200, "OK",
                """{"ok":true,"transport":"t1-intercept","headersDelivered":${headers.size},""" +
                    """"echo":"${headers["x-ni-echo"] ?: ""}","bodyBytes":-1}""", origin
            )
            "/v1/command" -> {
                val island = headers["x-ni-island"]
                val type = headers["x-ni-type"]
                val method = headers["x-ni-method"]
                val version = headers["x-ni-version"]?.toIntOrNull()
                val contractDigest = headers["x-ni-contract"]
                val router = commandRouter
                if (version == null || contractDigest == null || island == null || type == null || method == null) {
                    return response(400, "Bad Request", """{"code":"invalid_request","error":"x-ni-version, x-ni-contract, x-ni-island, x-ni-type and x-ni-method headers required"}""", origin)
                }
                if (router == null) {
                    return response(503, "Service Unavailable", """{"code":"internal_error","error":"bridge not ready"}""", origin)
                }
                val params: Map<String, Any?>
                try {
                    params = headers["x-ni-params"]?.let {
                        val json = String(android.util.Base64.decode(it, android.util.Base64.DEFAULT), Charsets.UTF_8)
                        val o = org.json.JSONObject(json)
                        val m = HashMap<String, Any?>()
                        for (k in o.keys()) m[k] = o.get(k)
                        m
                    } ?: emptyMap()
                } catch (_: Exception) {
                    return response(400, "Bad Request", """{"code":"invalid_request","error":"x-ni-params must be base64 JSON object"}""", origin)
                }
                val latch = CountDownLatch(1)
                var body = """{"error":"command timed out"}"""
                var status = 504
                router(version, contractDigest, island, type, method, params, origin) { json ->
                    body = json
                    status = try { NIHttpStatus.forCode(JSONObject(json).optString("code")) }
                    catch (_: Exception) { 500 }
                    latch.countDown()
                }
                latch.await(3, TimeUnit.SECONDS)
                response(status, if (status == 200) "OK" else "Command Rejected", body, origin)
            }
            else -> response(404, "Not Found", """{"code":"unknown_command","error":"no route for ${url.path}"}""", origin)
        }
    }

    private fun response(status: Int, reason: String, body: String, origin: String? = null): WebResourceResponse {
        val headers = mutableMapOf(
            "Access-Control-Allow-Headers" to "*",
            "Access-Control-Allow-Methods" to "GET,POST,OPTIONS",
            "Access-Control-Max-Age" to "600",
        )
        if (origin != null && origin in allowedOrigins) {
            headers["Access-Control-Allow-Origin"] = origin
            headers["Vary"] = "Origin"
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        return WebResourceResponse(
            "application/json", "utf-8", status, reason, headers, ByteArrayInputStream(bytes)
        )
    }
}
