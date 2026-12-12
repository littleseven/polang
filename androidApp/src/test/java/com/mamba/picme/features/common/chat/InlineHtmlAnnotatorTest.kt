package com.mamba.picme.features.common.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineHtmlAnnotatorTest {

    private val parser = MarkdownParser(GFMFlavourDescriptor())
    private val markColor = Color(0xFFFFB020).copy(alpha = 0.35f)

    private fun render(
        markdown: String,
        annotator: com.mikepenz.markdown.model.MarkdownAnnotator = createInlineHtmlAnnotator(markColor),
        builder: AnnotatedString.Builder = AnnotatedString.Builder(),
    ): AnnotatedString {
        val tree = parser.buildMarkdownTreeFromString(markdown)

        fun walk(node: ASTNode) {
            val consumed = annotator.annotate?.invoke(builder, markdown, node) == true
            if (consumed) return
            if (node.children.isEmpty()) {
                if (node.type != MarkdownTokenTypes.EOL) {
                    builder.append(node.getTextInNode(markdown).toString())
                }
            } else {
                node.children.forEach { child -> walk(child) }
            }
        }
        walk(tree)
        return builder.toAnnotatedString()
    }

    @Test
    fun `whitelist tags push expected span styles while non-whitelist and attribute variants are dropped`() {
        val result = render("A<u>下划线</u>B<mark>高亮</mark>C<sup>2</sup>D<sub>2</sub>E")
        assertEquals("A下划线B高亮C2D2E", result.text)

        fun rangeOn(sub: String): SpanStyle {
            val start = result.text.indexOf(sub)
            assertTrue("未找到片段 $sub", start >= 0)
            return result.spanStyles.single { range -> range.start == start && range.end == start + sub.length }.item
        }

        assertEquals(TextDecoration.Underline, rangeOn("下划线").textDecoration)
        assertEquals(markColor, rangeOn("高亮").background)
        val supStart = result.text.indexOf("2")
        val subStart = result.text.indexOf("2", supStart + 1)
        val supRange = result.spanStyles.single { range -> range.start == supStart }.item
        val subRange = result.spanStyles.single { range -> range.start == subStart }.item
        assertEquals(BaselineShift.Superscript, supRange.baselineShift)
        assertEquals(0.75.em, supRange.fontSize)
        assertEquals(BaselineShift.Subscript, subRange.baselineShift)
        assertEquals(0.75.em, subRange.fontSize)

        listOf(
            "A<b>粗</b>C<i>斜</i>D<br>E" to "A粗C斜DE",
            """A<u >甲</u>B<u class="c">乙</u>C""" to "A甲B乙C",
        ).forEach { (input, expectedText) ->
            val dropped = render(input)
            assertEquals(expectedText, dropped.text)
            assertTrue("非白名单/变体标签不应产生样式：${dropped.spanStyles}", dropped.spanStyles.isEmpty())
        }
    }

    @Test
    fun `unclosed tag leaks to end without crash and builder reset isolates next render`() {
        val annotator = createInlineHtmlAnnotator(markColor)
        val first = render("<u>泄漏到段尾", annotator = annotator)
        assertEquals("泄漏到段尾", first.text)
        assertEquals(1, first.spanStyles.size)
        assertEquals(0, first.spanStyles.single().start)
        assertEquals(first.text.length, first.spanStyles.single().end)

        val second = render("干净文本", annotator = annotator, builder = AnnotatedString.Builder())
        assertEquals("干净文本", second.text)
        assertTrue("新 Builder 不应残留样式：${second.spanStyles}", second.spanStyles.isEmpty())
    }
}
