package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiProgramFormatterTest {

    @Test
    fun `formatter expands nested calls and long arrays while preserving inline strings comments and malformed input`() {
        val nested = "root = Card([Text(\"相册总览\", \"HEADLINE\"), StatRow([{value: \"7,886\", label: \"照片\"}]), BarChart(\"每月照片数\", buckets, \$selected)])"
        val expectedNested = """
root = Card([
    Text("相册总览", "HEADLINE"),
    StatRow([{value: "7,886", label: "照片"}]),
    BarChart("每月照片数", buckets, ${'$'}selected)
])
        """.trimIndent()
        assertEquals(expectedNested, OpenUiProgramFormatter.format(nested))

        val inline = "a = Text(\"标题\", \"HEADLINE\")\nb = Callout(\"说明\", \"标题\", \"INFO\")"
        assertEquals(inline, OpenUiProgramFormatter.format(inline))

        val withStrings = "a = Markdown(\"列表 [1,2] (x) // 不是注释，包含 \\\"引号\\\"\")"
        assertEquals(withStrings, OpenUiProgramFormatter.format(withStrings))

        val commented = "// summary: 月度分布卡\n\$selected = \"\"\n\nbuckets = Query(\"local_handle\", { handle: \"local://scan/abc#histogram\" }, [])"
        val commentedOut = OpenUiProgramFormatter.format(commented)
        assertTrue(commentedOut.startsWith("// summary: 月度分布卡\n\$selected = \"\"\n\n"))
        assertTrue(commentedOut.contains("Query(\n"))
        assertTrue(commentedOut.contains("{ handle: \"local://scan/abc#histogram\" }"))

        val inner = (0..5).joinToString(", ") { "photos[$it].id" }
        val longArrOut = OpenUiProgramFormatter.format("root = PhotoGrid(photos = [$inner], columns = 3)")
        assertTrue(longArrOut.contains("[\n"))
        assertTrue(longArrOut.contains("photos[0].id,\n"))
        assertTrue(longArrOut.contains("],\n"))
        assertTrue(longArrOut.trimEnd().endsWith(")"))

        val malformedOut = OpenUiProgramFormatter.format("root = Card([Text(\"未闭合")
        assertTrue(malformedOut.startsWith("root = Card(["))
        assertTrue(malformedOut.contains("\"未闭合"))
    }
}
