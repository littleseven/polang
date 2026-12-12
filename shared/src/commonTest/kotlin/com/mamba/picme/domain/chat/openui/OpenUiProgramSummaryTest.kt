package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [OpenUiProgramSummary] 契约测试：程序嗅探、摘要提取、大字面量防爆栈、流式前缀嗅探。
 */
class OpenUiProgramSummaryTest {

    private fun hugeHtmlProgram(htmlChars: Int): String {
        val body = buildString {
            append("<html><body>")
            var i = 0
            while (length < htmlChars) {
                append("<div class=\\\"r\\\" data-i=\\\"").append(i % 10).append("\\\">x</div>")
                i++
            }
            append("</body></html>")
        }
        return "// summary: 勾股定理演示\nroot = Html(\"$body\")"
    }

    @Test
    fun looksLikeProgramDetectsRootOrCardEntryAndSurvivesHugeOrTruncatedHtml() {
        assertTrue(OpenUiProgramSummary.looksLikeProgram("// summary: x\nroot = Card([Text(\"hi\")])"))
        assertTrue(OpenUiProgramSummary.looksLikeProgram("card = Card([Text(\"hi\")])"))
        assertFalse(OpenUiProgramSummary.looksLikeProgram("今天天气不错"))
        assertFalse(OpenUiProgramSummary.looksLikeProgram("root 这个词出现在句子里但不是声明"))
        assertTrue(OpenUiProgramSummary.looksLikeProgram(hugeHtmlProgram(60_000)))
        assertTrue(OpenUiProgramSummary.looksLikeProgram("// summary: t\nroot = Html(\"" + "x".repeat(60_000)))
    }

    @Test
    fun extractFallbackSummaryPrioritizesCommentFallsBackToTextTruncatesAndSurvivesHugeHtml() {
        assertEquals("上周共 327 张照片", OpenUiProgramSummary.extractFallbackSummary("// summary: 上周共 327 张照片\nroot = Card([Text(\"其它\")])"))
        assertEquals("# 相册报告 正文内容", OpenUiProgramSummary.extractFallbackSummary("root = Card([Markdown(\"# 相册报告\n正文内容\")])"))
        assertEquals("", OpenUiProgramSummary.extractFallbackSummary("root = Card([Divider()])"))
        assertEquals("", OpenUiProgramSummary.extractFallbackSummary("root = Markdown(\"未闭合正文"))
        assertEquals(80, OpenUiProgramSummary.extractFallbackSummary("// summary: ${"长".repeat(100)}\nroot = Card([Text(\"x\")])").length)
        assertEquals("勾股定理演示", OpenUiProgramSummary.extractFallbackSummary(hugeHtmlProgram(60_000)))
    }

    @Test
    fun looksLikeProgramPrefixHandlesCommentsRootLinesNoiseBudgetAndRejectsPlainText() {
        val positives = listOf(
            "// summary: x",
            "// summary: 周报\nroot = Card([Mark",
            "root = Markdown(",
            "root=Markdown(1)",
            "  // summary: x",
            "\uFEFF\uFEFFroot = Card([Mark",
            " \uFEFF\nroot=Markdown(1)",
            "// summary: x\n\nroot = Card([Mark",
            "card = Card([Text(1)])",
        )
        for (input in positives) {
            assertTrue(OpenUiProgramSummary.looksLikeProgramPrefix(input), "expected true for: $input")
        }

        val negatives = listOf(
            "今天天气不错",
            "",
            "   // summary: 只有注释",
            " ",
            "\uFEFF",
        )
        for (input in negatives) {
            assertFalse(OpenUiProgramSummary.looksLikeProgramPrefix(input), "expected false for: $input")
        }
    }
}
