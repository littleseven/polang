package com.mamba.picme.domain.chat.markdown

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownSegmenterTest {

    @Test
    fun `segmentMarkdown splits prose fenced code unterminated fence and tables`() {
        val mixed = segmentMarkdown("intro\n```kotlin\nval x = 1\nval y = 2\n```\noutro")
        assertEquals(listOf(SegmentType.MARKDOWN, SegmentType.CODE, SegmentType.MARKDOWN), mixed.map { it.type })
        assertEquals("intro", mixed[0].text)
        assertTrue(mixed[1].text.contains("```kotlin"))
        assertEquals("outro", mixed[2].text)

        val unterminated = segmentMarkdown("text\n```python\nprint(1)")
        assertEquals(listOf(SegmentType.MARKDOWN, SegmentType.CODE), unterminated.map { it.type })
        assertEquals("print(1)", extractCodeBody(unterminated[1].text))

        val pipeInCode = segmentMarkdown("```\na|b\nc|d\n```")
        assertEquals(listOf(SegmentType.CODE), pipeInCode.map { it.type })

        val table = segmentMarkdown("| h1 | h2 |\n| --- | --- |\n| a | b |")
        assertEquals(listOf(SegmentType.TABLE), table.map { it.type })
    }

    @Test
    fun `parseMarkdownTable handles standard edge-less escaped-pipe padded and malformed tables`() {
        val standard = parseMarkdownTable("| h1 | h2 |\n| --- | ---: |\n| a | b |\n| c | d |")
        assertEquals(listOf("h1", "h2"), standard.header)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), standard.rows)

        val edgeLess = parseMarkdownTable("h1 | h2\n--- | ---\na | b")
        assertEquals(listOf("h1", "h2"), edgeLess.header)
        assertEquals(listOf(listOf("a", "b")), edgeLess.rows)

        assertEquals(listOf(listOf("a | b", "c")), parseMarkdownTable("| h1 | h2 |\n| --- | --- |\n| a \\| b | c |").rows)
        assertEquals(listOf(listOf("a", "b", "")), parseMarkdownTable("| h1 | h2 | h3 |\n| --- | --- | --- |\n| **a** | `b` |").rows)

        val malformed = parseMarkdownTable("only one line")
        assertTrue(malformed.header.isEmpty() && malformed.rows.isEmpty())
    }

    @Test
    fun `code helpers extract body count lines and preview`() {
        val fenced = segmentMarkdown("```\nfoo\nbar\n```").single()
        assertEquals("foo\nbar", extractCodeBody(fenced.text))
        assertEquals(2, codeLineCount(extractCodeBody(fenced.text)))
        assertEquals("plain", extractCodeBody("plain"))
        assertEquals("1\n2\n3", previewCode("1\n2\n3\n4\n5", 3))
    }
}
