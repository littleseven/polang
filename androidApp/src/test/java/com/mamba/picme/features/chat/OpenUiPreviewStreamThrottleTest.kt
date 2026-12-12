package com.mamba.picme.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OpenUiPreviewStreamThrottleTest {

    private var fakeNow = 0L

    private fun newThrottle() = OpenUiPreviewStreamThrottle(now = { fakeNow })

    @Test
    fun `throttle gates on both char growth and interval compresses rapid frames and flushes tail`() {
        val rapid = newThrottle()
        val program = "// summary: 已为你整理好照片\nroot = Markdown(\"正文" + "x".repeat(200)
        var emittedCount = 0
        var latest = program
        repeat(100) { index ->
            latest = program.substring(0, 40 + (index + 1) * 2)
            if (rapid.onTextSnapshot(latest) != null) emittedCount++
        }
        assertEquals(1, emittedCount)
        assertEquals(latest, rapid.flushTail())
        assertNull(rapid.flushTail())

        val gated = newThrottle()
        val first = "// summary: " + "a".repeat(48)
        assertEquals(first, gated.onTextSnapshot(first))
        // interval alone insufficient
        fakeNow += 100
        assertNull(gated.onTextSnapshot(first + "b".repeat(10)))
        // char growth alone insufficient
        val gated2 = newThrottle()
        assertEquals(first, gated2.onTextSnapshot(first))
        fakeNow += 10
        assertNull(gated2.onTextSnapshot(first + "b".repeat(50)))
        // both passing emits
        fakeNow += 100
        val grown = first + "b".repeat(50)
        val retry = grown + "c"
        assertEquals(retry, gated2.onTextSnapshot(retry))
    }

    @Test
    fun `non-continuous snapshots reset baseline identical is no-op reset clears and defaults match server`() {
        val throttle = newThrottle()
        assertNull(throttle.flushTail())

        val first = "// summary: 旧一轮文本"
        assertEquals(first, throttle.onTextSnapshot(first))
        assertNull(throttle.onTextSnapshot(first))
        assertNull(throttle.flushTail())

        val replacement = "// summary: 新一轮"
        assertEquals(replacement, throttle.onTextSnapshot(replacement))

        throttle.reset()
        assertNull(throttle.flushTail())
        val next = "root = Markdown(\"新一轮\")"
        assertEquals(next, throttle.onTextSnapshot(next))

        assertEquals(48, OpenUiPreviewStreamThrottle.MIN_EMIT_CHARS)
        assertEquals(80L, OpenUiPreviewStreamThrottle.MIN_EMIT_INTERVAL_MS)
        assertNotNull(OpenUiPreviewStreamThrottle().onTextSnapshot("// summary: 默认时钟"))
    }
}
