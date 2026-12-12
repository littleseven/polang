package com.mamba.picme.server.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelConfigTest {

    @Test
    fun `model map json and line codecs parse, round-trip, and handle invalid input`() {
        val parsed = parseModelMap("""{"deepseek-chat":"glm-5.2","kimi-k2.6":"glm-5.2"}""")
        assertEquals(mapOf("deepseek-chat" to "glm-5.2", "kimi-k2.6" to "glm-5.2"), parsed)
        assertTrue(parseModelMap("").isEmpty())
        assertTrue(parseModelMap("not json").isEmpty())

        val original = mapOf("a" to "b", "c" to "d")
        assertEquals(original, parseModelMap(serializeModelMap(original)))

        val lines = parseModelMapLines("# 注释行\ndeepseek-chat=glm-5.2\n\nkimi-k2.6=glm-5.2")
        assertEquals(mapOf("deepseek-chat" to "glm-5.2", "kimi-k2.6" to "glm-5.2"), lines)
        assertEquals("a=b", renderModelMapLines(mapOf("a" to "b")))
    }
}
