package com.mamba.picme.data.remote.picme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeSseParserTest {

    @Test
    fun `parses session, assistant_text, tool_use, file_change, tool_result, cost, error, and done`() {
        val sse = "event: session\ndata: {\"sid\":\"s1\"}\n\n" +
            "event: assistant_text\ndata: {\"delta\":\"hi\"}\n\n" +
            "event: tool_use\ndata: {\"tool\":\"Bash\",\"input\":{\"command\":\"ls\"}}\n\n" +
            "event: file_change\ndata: {\"path\":\"a.kt\",\"action\":\"modified\"}\n\n" +
            "event: tool_result\ndata: {\"ok\":true,\"summary\":\"ok\"}\n\n" +
            "event: cost\ndata: {\"turns\":3,\"cents\":12}\n\n" +
            "event: error\ndata: {\"message\":\"boom\"}\n\n" +
            "event: done\ndata: {}\n\n"
        val ev = ClaudeSseParser.parse(sse)
        assertEquals(8, ev.size)
        assertEquals("s1", (ev[0] as ClaudeEvent.Session).sid)
        assertEquals("hi", (ev[1] as ClaudeEvent.AssistantText).delta)
        assertEquals("Bash", (ev[2] as ClaudeEvent.ToolUse).tool)
        assertEquals("a.kt", (ev[3] as ClaudeEvent.FileChange).path)
        assertTrue((ev[4] as ClaudeEvent.ToolResult).ok)
        assertEquals(3, (ev[5] as ClaudeEvent.Cost).turns)
        assertEquals(12, (ev[5] as ClaudeEvent.Cost).cents)
        assertEquals("boom", (ev[6] as ClaudeEvent.Error).message)
        assertTrue(ev[7] is ClaudeEvent.Done)
    }

    @Test
    fun `parses app_tool_request with args, defaults missing args, and drops blank requestId`() {
        val full = "event: app_tool_request\ndata: {\"requestId\":\"abc123\",\"tool\":\"app_get_logs\",\"args\":{\"filter\":\"Tag\",\"lines\":100}}\n\n"
        val ev = ClaudeSseParser.parse(full).single() as ClaudeEvent.AppToolRequest
        assertEquals("abc123", ev.requestId)
        assertEquals("app_get_logs", ev.tool)
        assertEquals("Tag", ev.args.optString("filter"))
        assertEquals(100, ev.args.optInt("lines"))

        val noArgs = "event: app_tool_request\ndata: {\"requestId\":\"r1\",\"tool\":\"app_get_crash_trace\"}\n\n"
        assertEquals(0, (ClaudeSseParser.parse(noArgs).single() as ClaudeEvent.AppToolRequest).args.length())

        assertTrue(ClaudeSseParser.parse("event: app_tool_request\ndata: {\"requestId\":\"\",\"tool\":\"app_get_logs\"}\n\n").isEmpty())
        assertTrue(ClaudeSseParser.parse("event: app_tool_request\ndata: {\"tool\":\"app_get_logs\"}\n\n").isEmpty())
    }

    @Test
    fun `ignores malformed lines and parses truncation metadata on done and error`() {
        val malformed = ClaudeSseParser.parse("garbage\n\nevent: done\ndata: {\"turns\":3}\n\n")
        val normalDone = malformed.single() as ClaudeEvent.Done
        assertEquals(3, normalDone.turns)
        assertFalse(normalDone.truncated)
        assertNull(normalDone.reason)

        val truncDone = ClaudeSseParser.parse("event: done\ndata: {\"turns\":20,\"truncated\":true,\"reason\":\"max_turns\"}\n\n")
            .single() as ClaudeEvent.Done
        assertEquals(20, truncDone.turns)
        assertTrue(truncDone.truncated)
        assertEquals("max_turns", truncDone.reason)

        val truncErr = ClaudeSseParser.parse("event: error\ndata: {\"message\":\"phase timeout 300s\",\"truncated\":true,\"reason\":\"phase_timeout\"}\n\n")
            .single() as ClaudeEvent.Error
        assertEquals("phase timeout 300s", truncErr.message)
        assertTrue(truncErr.truncated)
        assertEquals("phase_timeout", truncErr.reason)
    }
}
