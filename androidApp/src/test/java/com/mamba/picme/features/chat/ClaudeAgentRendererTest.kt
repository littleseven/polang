package com.mamba.picme.features.chat

import com.mamba.picme.data.remote.picme.ClaudeEvent
import com.mamba.picme.domain.chat.ClaudeAgentState
import com.mamba.picme.domain.chat.ClaudeStepStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeAgentRendererTest {

    @Test
    fun `renderer folds text tool steps file changes no-op events and reset`() {
        val r = ClaudeAgentRenderer()
        r.apply(ClaudeEvent.ToolResult(ok = true, summary = "late"))
        assertTrue(r.state.steps.isEmpty())

        r.apply(ClaudeEvent.AssistantText("hi"))
        r.apply(ClaudeEvent.AssistantText(" there"))
        r.apply(ClaudeEvent.Session(sid = "s1"))
        r.apply(ClaudeEvent.Cost(turns = 3, cents = 12))
        r.apply(ClaudeEvent.Done())
        assertEquals("hi there", r.state.text)
        assertTrue(r.state.steps.isEmpty())
        assertFalse(r.state.hasFileChange)

        r.apply(ClaudeEvent.ToolUse("Bash", JSONObject("""{"command":"./gradlew test"}""")))
        assertEquals(ClaudeStepStatus.RUNNING, r.state.steps[0].status)
        assertEquals("./gradlew test", r.state.steps[0].detail)
        r.apply(ClaudeEvent.ToolResult(ok = true, summary = "BUILD SUCCESSFUL"))
        assertEquals(ClaudeStepStatus.SUCCESS, r.state.steps[0].status)
        assertEquals("BUILD SUCCESSFUL", r.state.steps[0].detail)

        r.apply(ClaudeEvent.ToolUse("Edit", JSONObject("""{"file_path":"Bar.kt"}""")))
        assertTrue(r.state.steps[1].detail.contains("Bar.kt"))
        r.apply(ClaudeEvent.ToolResult(ok = false, summary = "exit 1"))
        assertEquals(ClaudeStepStatus.FAILED, r.state.steps[1].status)

        r.apply(ClaudeEvent.FileChange(path = "Foo.kt", action = "modified"))
        assertEquals("file_change", r.state.steps[2].tool)
        assertTrue(r.state.steps[2].detail.contains("Foo.kt"))
        assertTrue(r.state.hasFileChange)

        r.reset()
        assertEquals("", r.state.text)
        assertTrue(r.state.steps.isEmpty())
        assertFalse(r.state.hasFileChange)
    }

    @Test
    fun `truncation is sticky and distinguishes truncated error from plain error warning`() {
        val r1 = ClaudeAgentRenderer()
        r1.apply(ClaudeEvent.AssistantText("partial…"))
        r1.apply(ClaudeEvent.Done(turns = 20, truncated = true, reason = "max_turns"))
        assertEquals("max_turns", r1.state.truncatedReason)
        r1.apply(ClaudeEvent.Done(turns = 20, truncated = false, reason = null))
        assertEquals("max_turns", r1.state.truncatedReason)

        val r2 = ClaudeAgentRenderer()
        r2.apply(ClaudeEvent.AssistantText("partial…"))
        r2.apply(ClaudeEvent.Error(message = "phase timeout 300s", truncated = true, reason = "phase_timeout"))
        assertEquals("phase_timeout", r2.state.truncatedReason)
        assertFalse(r2.state.text.contains("phase timeout"))

        val r3 = ClaudeAgentRenderer()
        r3.apply(ClaudeEvent.AssistantText("working"))
        r3.apply(ClaudeEvent.Error(message = "boom"))
        assertTrue(r3.state.text.contains("working") && r3.state.text.contains("boom"))
        assertNull(r3.state.truncatedReason)
    }

    @Test
    fun `state including truncatedReason round-trips through json`() {
        val r = ClaudeAgentRenderer()
        r.apply(ClaudeEvent.AssistantText("done text"))
        r.apply(ClaudeEvent.ToolUse("Bash", JSONObject("""{"command":"ls"}""")))
        r.apply(ClaudeEvent.ToolResult(ok = true, summary = "ok"))
        r.apply(ClaudeEvent.FileChange("Foo.kt", "modified"))
        r.apply(ClaudeEvent.Done(turns = 20, truncated = true, reason = "max_turns"))

        val restored = ClaudeAgentState.fromJson(r.state.toJson())
        assertEquals(r.state.text, restored.text)
        assertEquals(r.state.hasFileChange, restored.hasFileChange)
        assertEquals("max_turns", restored.truncatedReason)
        assertEquals(r.state.steps.size, restored.steps.size)
        assertEquals(r.state.steps[0].tool, restored.steps[0].tool)
        assertEquals(r.state.steps[0].status, restored.steps[0].status)
        assertEquals(r.state.steps[0].detail, restored.steps[0].detail)
    }
}
