package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [OpenUiStringRepair] 测试：字符串字面量内未转义半角双引号的边界矫正。
 */
class OpenUiStringRepairTest {

    private val realProgram = OpenUiBareQuoteFixtures.realDefectiveProgram

    @Test
    fun `well-formed and safe no-op inputs are returned as the same instance`() {
        val wellFormed = """
            // summary: 相册按月分布
            ${'$'}selected = ""
            buckets = Query("local_handle", { handle: "local://scan/f9d33db29ed6#histogram" }, [])
            title = "当前选中: " + ${'$'}selected
            flag = ${'$'}count > 0 && !${'$'}hide
            root = Card([Text(" escaped \"quote\" and “curly” and it's ", "HEADLINE"),
              BarChart("每月照片数", buckets, ${'$'}selected), // 行尾注释
              StatRow([{value: "7,120", label: "照片"}, {value: 771, label: 'single'}]),
              Button("查看", Action([@Run(fav), @Navigate("gallery", "相册")]))],)
        """.trimIndent()
        val sameInstanceCases = listOf(
            wellFormed,
            "// summary: 把\"模糊\"挑出来\nroot = Text(\"x\")",
            """root = Text("a "b" c") ;""",
            "\uFEFFroot = Text(\"a \"b\" c\")",
            "root = \$flag\n    ? Text(\"x \"y\" z\")\n    : Text(\"p\")",
            "root = Text(\"a\") +\n    Text(\"b \"c\" d\")",
            """root = Text("a "b" c") junk""",
            "a = Text(\"a \"b\" c\")\nb = Text(\"d \"e\" f\") junk",
            "He said \"hello\" to me, and then \"goodbye\".",
        )
        for (input in sameInstanceCases) {
            assertSame(input, OpenUiStringRepair.repair(input), "expected same instance for: $input")
        }
    }

    @Test
    fun `real device program keeps the whole markdown literal and repair is idempotent`() {
        val repaired = OpenUiStringRepair.repair(realProgram)
        assertSame(repaired, OpenUiStringRepair.repair(repaired))

        val literals = OpenUiStringScan.literals(repaired)
        assertEquals(7, literals.size)
        val markdown = literals[0].content
        assertTrue(markdown.startsWith("""先说结论：**现在还挑不出\"模糊\"或\"重复\"的照片**"""), markdown.take(40))
        assertTrue(markdown.endsWith("甚至成组对比让你自己挑。"), markdown.takeLast(30))
        assertEquals(10, markdown.count { ch -> ch == '"' })
        assertEquals(
            listOf(
                "怎么启动扫描",
                "怎么启动相册扫描，第一遍建档要多久",
                "先找截图",
                "帮我找出相册里的截图，截图通常可以清理",
                "看扫描进度",
                "看看相册扫描现在进行到哪一步了",
            ),
            literals.drop(1).map { literal -> literal.content },
        )
        assertEquals(realProgram.length + 10, repaired.length)
    }

    @Test
    fun `bare inner quotes are escaped across syntax contexts`() {
        val cases = listOf(
            """root = Text("把"模糊"或"重复"的照片挑出来")""" to
                """root = Text("把\"模糊\"或\"重复\"的照片挑出来")""",
            """root = Callout("He said "hi", then left", "Title", "INFO")""" to
                """root = Callout("He said \"hi\", then left", "Title", "INFO")""",
            """root = Text("a "b" (c) [d] + e")""" to
                """root = Text("a \"b\" (c) [d] + e")""",
            """root = Text("say \"x\" and "y"")""" to
                """root = Text("say \"x\" and \"y\"")""",
            """root = Markdown("a "b" c""" to
                """root = Markdown("a \"b\" c""",
            """root = Card([StatRow([{value: "9,474", label: "全部 "项目""}]), Button("开始 "扫描"", action = @Navigate("organize", "scan"))])""" to
                """root = Card([StatRow([{value: "9,474", label: "全部 \"项目\""}]), Button("开始 \"扫描\"", action = @Navigate("organize", "scan"))])""",
            """root = Text('it"s fine', "it's "fine" too")""" to
                """root = Text('it"s fine', "it's \"fine\" too")""",
            """root = Text("a "b")""" to
                """root = Text("a \"b")""",
            """root = Column([Markdown("挑不出"模糊"的照片"), FollowupBar([Button("看进度", @ToAssistant("看看进度")])])])""" to
                """root = Column([Markdown("挑不出\"模糊\"的照片"), FollowupBar([Button("看进度", @ToAssistant("看看进度")])])])""",
            "\uFEFF// summary: x\nroot = Text(\"a \"b\" c\")" to
                "\uFEFF// summary: x\nroot = Text(\"a \\\"b\\\" c\")",
            "a = Text(\"a \"b\" c\")\nb = Text(\"d \"e\" f\")" to
                "a = Text(\"a \\\"b\\\" c\")\nb = Text(\"d \\\"e\\\" f\")",
        )
        for ((input, expected) in cases) {
            assertEquals(expected, OpenUiStringRepair.repair(input), input)
        }
    }

    @Test
    fun `assignment-like prose inside literals is repaired linearly within budget`() {
        for (count in listOf(6, 24)) {
            val body = (1..count).joinToString(" ") { i -> "k$i = \"v$i\"" }
            val repaired = OpenUiStringRepair.repair("root = Text(\"写法是 $body。\")")
            assertEquals("root = Text(\"写法是 " + body.replace("\"", "\\\"") + "。\")", repaired)
            val literals = OpenUiStringScan.literals(repaired)
            assertEquals(1, literals.size)
            assertEquals(count * 2, literals[0].content.count { ch -> ch == '"' })
        }
    }

    @Test
    fun `grammar-level ambiguity boundaries follow documented behavior`() {
        val twoLiterals = OpenUiStringRepair.repair("""root = Text("He said "hi", "bye" now")""")
        assertEquals("""root = Text("He said \"hi", "bye\" now")""", twoLiterals)
        assertEquals(
            listOf("""He said \"hi""", """bye\" now"""),
            OpenUiStringScan.literals(twoLiterals).map { literal -> literal.content },
        )

        assertEquals(
            """root = Text("写法 \"a"="b\" 这样")""",
            OpenUiStringRepair.repair("""root = Text("写法 "a"="b" 这样")"""),
        )

        val slashes = """root = Text("a "//b" c")"""
        val hash = """root = Text("tag "#"hot" 这里")"""
        assertSame(slashes, OpenUiStringRepair.repair(slashes))
        assertSame(hash, OpenUiStringRepair.repair(hash))
        assertEquals("root = Text(\"a \"", OpenUiParser.prepareSource(slashes))
        assertEquals("root = Text(\"tag \"", OpenUiParser.prepareSource(hash))

        val trailing = OpenUiStringRepair.repair("""root = Text("叫"小明"")""")
        assertEquals("""root = Text("叫\"小明\"")""", trailing)
        assertEquals(listOf("""叫\"小明\""""), OpenUiStringScan.literals(trailing).map { literal -> literal.content })
    }
}
