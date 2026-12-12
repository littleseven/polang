package com.mamba.picme.features.common.chat

import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownStreamRobustnessTest {

    private val parser = MarkdownParser(GFMFlavourDescriptor())

    private val representativeMarkdown = """
        # 标题一

        这是**粗体**与*斜体*的混合，还有 `inline code` 和一个[链接](https://example.com)。

        ## 列表演示

        - 无序项 A
        - 无序项 B 带 **加粗尾巴
        1. 有序项 1

        > 引用块：多行
        > 第二行引用

        | 列一 | 列二 | 列三 |
        |:-----|:----:|-----:|
        | 短 | 中等长度的单元格 | 带`代码`格 |
        | 1 | 2 | 3 |

        ```kotlin
        fun main() {
            val x = listOf(1, 2, 3)
            println("hello ${'$'}x")
        }
        ```

        内联 HTML：<u>下划线</u>、<mark>高亮</mark>、H<sub>2</sub>O、x<sup>2</sup>。

        ~~删除线~~ 与 **嵌套 *斜体* 粗体**，收尾于未闭合围栏：

        ```python
        def unfinished():
            return "stream cut here
    """.trimIndent()

    @Test
    fun `char-step prefixes line prefixes and unclosed edge cases parse without exception`() {
        val failures = mutableListOf<String>()

        var i = 1
        while (i <= representativeMarkdown.length) {
            runCatching { parser.buildMarkdownTreeFromString(representativeMarkdown.substring(0, i)) }
                .onFailure { t -> failures += "prefix len=$i: ${t::class.simpleName}: ${t.message}" }
            i += 5
        }

        val lines = representativeMarkdown.split("\n")
        for (n in 1..lines.size) {
            runCatching { parser.buildMarkdownTreeFromString(lines.subList(0, n).joinToString("\n")) }
                .onFailure { t -> failures += "line $n: ${t::class.simpleName}: ${t.message}" }
        }

        val edgeCases = mapOf(
            "未闭合代码围栏" to "前文\n```kotlin\nfun a() = 1\n更多代码行",
            "半个围栏" to "前文\n``\n文本",
            "表格只有表头" to "| 列一 | 列二 |",
            "表格分隔行残缺" to "| 列一 | 列二 |\n|:--|",
            "半截行内代码" to "前文 `半截代码",
            "半截链接" to "前文 [链接文本](https://incomplete",
            "半截内联 HTML" to "前文 <u>未闭合下划线",
        )
        edgeCases.forEach { (name, text) ->
            runCatching { parser.buildMarkdownTreeFromString(text) }
                .onFailure { t -> failures += "$name: ${t::class.simpleName}: ${t.message}" }
        }

        assertTrue("解析失败：\n" + failures.take(10).joinToString("\n"), failures.isEmpty())
    }
}
