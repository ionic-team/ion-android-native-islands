package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIHttpStatusTest {
    @Test fun mapsEveryPublicBridgeErrorDeterministically() {
        assertEquals(200, NIHttpStatus.forCode(null))
        assertEquals(200, NIHttpStatus.forCode(""))
        assertEquals(400, NIHttpStatus.forCode("invalid_request"))
        assertEquals(403, NIHttpStatus.forCode("permission_denied"))
        assertEquals(404, NIHttpStatus.forCode("unknown_command"))
        assertEquals(413, NIHttpStatus.forCode("payload_too_large"))
        assertEquals(426, NIHttpStatus.forCode("unsupported_version"))
        assertEquals(500, NIHttpStatus.forCode("handler_failed"))
        assertEquals(500, NIHttpStatus.forCode("internal_error"))
    }
}
