package com.mamba.picme.domain.chat.cloud

import kotlin.test.Test
import kotlin.test.assertEquals

/** 云端 RUN_ERROR 原因码 → 端侧文案类别（与 server AgentLoopStuckException.message 同源）。 */
class CloudTurnErrorKindTest {

    @Test
    fun `guard and max iteration codes map to loop stuck`() {
        assertEquals(CloudTurnErrorKind.LOOP_STUCK, cloudTurnErrorKind("tool_loop_guard_tripped"))
        assertEquals(CloudTurnErrorKind.LOOP_STUCK, cloudTurnErrorKind("max_iterations_reached"))
        // 包裹/前缀容错
        assertEquals(CloudTurnErrorKind.LOOP_STUCK, cloudTurnErrorKind("error: tool_loop_guard_tripped"))
    }

    @Test
    fun `unknown or empty messages are other`() {
        assertEquals(CloudTurnErrorKind.OTHER, cloudTurnErrorKind(null))
        assertEquals(CloudTurnErrorKind.OTHER, cloudTurnErrorKind(""))
        assertEquals(CloudTurnErrorKind.OTHER, cloudTurnErrorKind("internal error"))
    }
}
