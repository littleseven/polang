package com.mamba.picme.features.chat

import com.mamba.picme.domain.chat.EngineerTaskResolution
import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.chat.EngineerTaskStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EngineerTaskStateSerdeTest {

    private fun fullState() = EngineerTaskState(
        taskId = "task_abc",
        sourceText = "帮我修复登录崩溃",
        sid = "a1b2c3d4e5f6",
        status = EngineerTaskStatus.AWAITING_DELIVER,
        stage = "Bash",
        recentStages = listOf("Read", "Edit", "Bash"),
        turns = 7,
        costCents = 42,
        startedAtMs = 1000L,
        updatedAtMs = 2000L,
        fileChangeCount = 3,
        truncatedReason = null,
        errorSummary = null,
        resultSummary = "已修复登录崩溃",
        resolution = null,
        deliverBranch = null,
    )

    @Test
    fun `roundtrip preserves full terminal truncated and null costCents states`() {
        val states = listOf(
            fullState(),
            fullState().copy(status = EngineerTaskStatus.COMPLETED, resolution = EngineerTaskResolution.DELIVERED, deliverBranch = "fix/login"),
            fullState().copy(status = EngineerTaskStatus.FAILED, truncatedReason = "max_turns", errorSummary = "boom"),
            fullState().copy(costCents = null),
        )
        states.forEach { state ->
            val metadata = JSONObject().put("engineer_task", state.toJson()).toString()
            assertEquals(state, parseEngineerTaskState(metadata))
        }
    }

    @Test
    fun `invalid metadata returns null and unknown status or resolution fall back safely`() {
        listOf(null, "", "not json", """{"other":1}""").forEach { raw ->
            assertNull("raw=$raw", parseEngineerTaskState(raw))
        }

        val json = fullState().toJson()
            .put("status", "NOT_A_STATUS")
            .put("resolution", "NOT_A_RESOLUTION")
        val parsed = parseEngineerTaskState(JSONObject().put("engineer_task", json).toString())
        assertEquals(EngineerTaskStatus.FAILED, parsed?.status)
        assertNull(parsed?.resolution)
    }
}
