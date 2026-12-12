package com.mamba.picme.server.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenUiContentStreamTrackerTest {

    @Test
    fun `accumulates deltas, throttles by chars and interval, ignores unchanged prefix, and resets on round start`() {
        var now = 0L
        val t = OpenUiContentStreamTracker(minEmitChars = 10, minEmitIntervalMs = 100, now = { now })

        assertNull(t.onTextDelta("root = "))
        assertEquals("root = Card([Text(\"hi\")])", t.onTextDelta("Card([Text(\"hi\")])"))

        now = 50
        assertNull(t.onTextDelta("abcdefghij"))
        now = 200
        assertEquals("root = Card([Text(\"hi\")])abcdefghij", t.onTextDelta(""))
        now = 400
        assertNull(t.onTextDelta(""))

        t.onRoundStart()
        assertNull(t.onTextDelta("short"))
        assertEquals("short_long_enough", t.onTextDelta("_long_enough"))
    }
}
