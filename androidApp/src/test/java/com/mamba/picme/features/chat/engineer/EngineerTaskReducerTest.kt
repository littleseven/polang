package com.mamba.picme.features.chat.engineer

import com.mamba.picme.data.remote.picme.ClaudeEvent
import com.mamba.picme.domain.chat.EngineerTaskResolution
import com.mamba.picme.domain.chat.EngineerTaskStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineerTaskReducerTest {

    private fun running() = EngineerTaskReducer.initial("task_1", "修 bug", nowMs = 1000L)

    @Test
    fun `running state tracks session capped stages file changes cost and structural events`() {
        val init = running()
        assertEquals(EngineerTaskStatus.RUNNING, init.status)
        assertEquals(0, init.turns)
        assertNull(init.sid)

        assertEquals(init, EngineerTaskReducer.reduce(init, ClaudeEvent.AssistantText("hello"), canDeliver = false, nowMs = 1100L))
        assertEquals(init, EngineerTaskReducer.reduce(init, ClaudeEvent.ToolResult(true, "ok"), canDeliver = false, nowMs = 1100L))

        var state = EngineerTaskReducer.reduce(init, ClaudeEvent.Session("a1b2c3d4e5f6"), canDeliver = false, nowMs = 1100L)
        assertEquals("a1b2c3d4e5f6", state.sid)

        repeat(25) { idx ->
            state = EngineerTaskReducer.reduce(state, ClaudeEvent.ToolUse("Tool$idx", JSONObject()), canDeliver = false, nowMs = 1100L + idx)
        }
        assertEquals("Tool24", state.stage)
        assertEquals(20, state.recentStages.size)
        assertEquals("Tool5", state.recentStages.first())

        state = EngineerTaskReducer.reduce(state, ClaudeEvent.FileChange("A.kt", "edit"), canDeliver = false, nowMs = 1200L)
        assertEquals(1, state.fileChangeCount)

        state = EngineerTaskReducer.reduce(state, ClaudeEvent.Cost(turns = 5, cents = 37), canDeliver = false, nowMs = 1300L)
        assertEquals(5, state.turns)
        assertEquals(37, state.costCents)

        assertTrue(!EngineerTaskReducer.isStructural(ClaudeEvent.AssistantText("x")))
        assertTrue(EngineerTaskReducer.isStructural(ClaudeEvent.Done()))
        assertTrue(EngineerTaskReducer.isStructural(ClaudeEvent.Session("a1b2c3d4e5f6")))
    }

    @Test
    fun `terminal transitions handle truncation deliver permission error and idempotent resolution`() {
        val doneTruncated = EngineerTaskReducer.reduce(
            running(),
            ClaudeEvent.Done(turns = 9, truncated = true, reason = "max_turns"),
            canDeliver = true,
            nowMs = 1100L,
        )
        assertEquals(EngineerTaskStatus.AWAITING_CONTINUE, doneTruncated.status)
        assertEquals("max_turns", doneTruncated.truncatedReason)
        assertEquals(9, doneTruncated.turns)

        val errTruncated = EngineerTaskReducer.reduce(
            running(),
            ClaudeEvent.Error("timeout", truncated = true, reason = "phase_timeout"),
            canDeliver = false,
            nowMs = 1100L,
        )
        assertEquals(EngineerTaskStatus.AWAITING_CONTINUE, errTruncated.status)
        assertEquals("phase_timeout", errTruncated.truncatedReason)

        val errPlain = EngineerTaskReducer.reduce(running(), ClaudeEvent.Error("boom"), canDeliver = false, nowMs = 1100L)
        assertEquals(EngineerTaskStatus.FAILED, errPlain.status)
        assertEquals("boom", errPlain.errorSummary)

        val withFile = EngineerTaskReducer.reduce(running(), ClaudeEvent.FileChange("A.kt", "edit"), canDeliver = true, nowMs = 1050L)
        assertEquals(
            EngineerTaskStatus.AWAITING_DELIVER,
            EngineerTaskReducer.reduce(
                withFile,
                ClaudeEvent.Done(turns = 3),
                canDeliver = true,
                nowMs = 1100L,
            ).status,
        )
        assertEquals(EngineerTaskStatus.COMPLETED, EngineerTaskReducer.reduce(withFile, ClaudeEvent.Done(turns = 3), canDeliver = false, nowMs = 1100L).status)
        assertEquals(EngineerTaskStatus.COMPLETED, EngineerTaskReducer.reduce(running(), ClaudeEvent.Done(turns = 2), canDeliver = true, nowMs = 1100L).status)

        val resolved = EngineerTaskReducer.resolved(doneTruncated, EngineerTaskResolution.CONTINUED, nowMs = 1200L)
        assertEquals(EngineerTaskStatus.COMPLETED, resolved.status)
        assertEquals(EngineerTaskResolution.CONTINUED, resolved.resolution)
        assertEquals(EngineerTaskResolution.CONTINUED, EngineerTaskReducer.resolved(resolved, EngineerTaskResolution.ABANDONED, nowMs = 1300L).resolution)
    }

    @Test
    fun `stageLabel and summarize format tool arguments and last paragraph`() {
        assertEquals("Read  TagScanOrchestrator.kt", EngineerTaskReducer.stageLabel("Read", JSONObject("""{"file_path":"/repo/app/TagScanOrchestrator.kt"}""")))
        assertEquals(
            "Bash  ./gradlew :androidApp:compileDebugKotlin",
            EngineerTaskReducer.stageLabel(
                "Bash",
                JSONObject("""{"command":"./gradlew :androidApp:compileDebugKotlin"}"""),
            ),
        )
        assertEquals("Grep  detekt", EngineerTaskReducer.stageLabel("Grep", JSONObject("""{"pattern":"detekt"}""")))
        assertEquals("Tool", EngineerTaskReducer.stageLabel("Tool", JSONObject()))
        assertEquals("Bash  ./gradlew build", EngineerTaskReducer.stageLabel("Bash", JSONObject("""{"command":"./gradlew   build"}""")))

        assertEquals("结果", EngineerTaskReducer.summarize("\n\n结果\n第二行"))
        assertEquals("结果：已修复", EngineerTaskReducer.summarize("我先看看代码\n\n结果：已修复"))
        assertEquals(80, EngineerTaskReducer.summarize("x".repeat(200)).length)
        assertEquals("", EngineerTaskReducer.summarize(""))
    }
}
