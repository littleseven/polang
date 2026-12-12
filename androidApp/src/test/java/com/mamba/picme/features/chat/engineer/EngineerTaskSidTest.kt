package com.mamba.picme.features.chat.engineer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineerTaskSidTest {

    private val gatewaySid = "aaaa1111bbbb"
    private val uuidSid = "550e8400-e29b-41d4-a716-446655440000"

    @Test
    fun `chooseActionSid enforces card priority session ownership and 12-hex gateway pattern`() {
        assertEquals(gatewaySid, EngineerTaskSid.chooseActionSid(gatewaySid, "cccc2222dddd", "session-A", "session-B"))
        assertEquals(gatewaySid, EngineerTaskSid.chooseActionSid(uuidSid, gatewaySid, "session-A", "session-A"))
        assertNull(EngineerTaskSid.chooseActionSid(uuidSid, gatewaySid, "session-A", "session-B"))
        assertNull(EngineerTaskSid.chooseActionSid(null, null, null, "session-A"))

        assertTrue(EngineerTaskSid.isGatewaySid("0123456789ab"))
        assertFalse(EngineerTaskSid.isGatewaySid(uuidSid))
        assertFalse(EngineerTaskSid.isGatewaySid("0123456789abc"))
        assertFalse(EngineerTaskSid.isGatewaySid("ZZZZ456789ab"))
    }
}
