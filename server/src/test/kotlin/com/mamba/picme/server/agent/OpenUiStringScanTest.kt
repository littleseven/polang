package com.mamba.picme.server.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * OpenUiStringScan 字符级字符串字面量扫描测试：语义对齐与 256KB 小栈防 SOE 回归。
 */
class OpenUiStringScanTest {

    @Test
    fun `stripLiterals, literalAt, and literals scan escaped and unterminated strings accurately`() {
        val cases = listOf(
            "\"abc\"" to "\"\"",
            "x\"a\"y\"b\"z" to "x\"\"y\"\"z",
            "\"a\\\"b\"c" to "\"\"c",
            "\"a" to "\"a",
            "a\"" to "a\"",
            "\"\\\\\"" to "\"\"",
            "\"a\\nb\"" to "\"\"",
            "\"\"\"\"" to "\"\"\"\"",
            "no quotes" to "no quotes",
            "\"a\\\"b" to "\"a\\\"b",
        )
        cases.forEach { (input, expected) ->
            assertEquals("input=$input", expected, OpenUiStringScan.stripLiterals(input))
        }
        assertEquals("Image(<>, <>)", OpenUiStringScan.stripLiterals("Image(\"photo_1\", \"\")", "<>"))

        val literal = OpenUiStringScan.literalAt("pre\"a\\\"b\"post", 3)!!
        assertEquals("a\\\"b", literal.content)
        assertEquals(9, literal.endExclusive)
        assertNull(OpenUiStringScan.literalAt("\"unterminated", 0))
        assertNull(OpenUiStringScan.literalAt("x", 0))

        assertEquals(listOf("one", "two"), OpenUiStringScan.literals("a\"one\"b\"two\"c").map { it.content })
    }

    @Test
    fun `huge escape-dense and unterminated literals survive on small stack`() {
        val literal = buildString {
            append('"')
            var i = 0
            while (length < 100_000) {
                if (i % 3 == 0) append("\\\"") else append('x')
                i++
            }
            append('"')
        }
        val terminated = "root = Html($literal)"
        val unterminated = "root = Html(\"" + "x".repeat(100_000)
        runOnSmallStack {
            assertEquals("root = Html(\"\")", OpenUiStringScan.stripLiterals(terminated))
            assertEquals(unterminated, OpenUiStringScan.stripLiterals(unterminated))
        }
    }

    private fun runOnSmallStack(block: () -> Unit) {
        var failure: Throwable? = null
        val thread = Thread(
            null,
            {
                try {
                    block()
                } catch (e: Throwable) {
                    failure = e
                }
            },
            "openui-scan-soe-test",
            256L * 1024,
        )
        thread.start()
        thread.join()
        failure?.let { throw it }
    }
}
