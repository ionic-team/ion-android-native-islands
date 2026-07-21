package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Test

class NIBridgeContractFreezeTest {
    @Test
    fun `bridge constants stay synchronized`() {
        assertEquals(6, NIBridgeContract.PROTOCOL_VERSION)
        assertEquals(16_384, NIBridgeContract.MAX_REQUEST_BYTES)
        assertEquals(1_048_576, NIBridgeContract.MAX_LAYOUT_BYTES)
        assertEquals(64, NIBridgeContract.MAX_IDENTIFIER_BYTES)
        assertEquals(128, NIBridgeContract.MAX_COMMAND_BYTES)
        assertEquals(
            16_777_216.0,
            NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX,
            0.0,
        )
        assertEquals(65_536.0, NIBridgeContract.MAX_SIZE_CSS_PX, 0.0)
        assertEquals(65_536.0, NIBridgeContract.MAX_RADIUS_CSS_PX, 0.0)
    }
}
