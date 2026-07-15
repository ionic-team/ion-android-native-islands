package io.ionic.libs.ionnativeislandslib

/** Stable bridge-error to virtual-HTTP status mapping shared by dispatch and tests. */
internal object NIHttpStatus {
    fun forCode(code: String?): Int = when (code) {
        null, "" -> 200
        "invalid_request" -> 400
        "permission_denied" -> 403
        "unknown_command" -> 404
        "payload_too_large" -> 413
        "unsupported_version" -> 426
        else -> 500
    }
}
