package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [OpenUiStringRepair] 测试：字符串字面量内未转义半角双引号的边界矫正
 * （2026-11-28 真机回复截断事故——模型给词语加裸引号，严格词法在首个内引号处闭合字面量）。
 */
class OpenUiStringRepairTest {

    private val realProgram = OpenUiBareQuoteFixtures.realDefectiveProgram

    @Test
    fun `well-formed program is returned as the same instance`() {
        val program = """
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
        assertSame(program, OpenUiStringRepair.repair(program))
    }

    @Test
    fun `real device program keeps the whole markdown literal`() {
        val repaired = OpenUiStringRepair.repair(realProgram)
        val literals = OpenUiStringScan.literals(repaired)
        // 7 = Markdown 1 + 3 个 Button 标签 + 3 个 @ToAssistant 文案（原文 24 个引号 = 7 对 + 10 个内引号）
        assertEquals(7, literals.size)
        val markdown = literals[0].content
        // content = 去引号原文（不反转义），内引号以 \" 两字符形态在场
        assertTrue(markdown.startsWith("""先说结论：**现在还挑不出\"模糊\"或\"重复\"的照片**"""), markdown.take(40))
        assertTrue(markdown.endsWith("甚至成组对比让你自己挑。"), markdown.takeLast(30))
        assertEquals(10, markdown.count { ch -> ch == '"' })
        assertEquals(
            listOf("怎么启动扫描", "怎么启动相册扫描，第一遍建档要多久", "先找截图",
                "帮我找出相册里的截图，截图通常可以清理", "看扫描进度", "看看相册扫描现在进行到哪一步了"),
            literals.drop(1).map { literal -> literal.content },
        )
        assertEquals(realProgram.length + 10, repaired.length)
    }

    @Test
    fun `repair is idempotent`() {
        val once = OpenUiStringRepair.repair(realProgram)
        assertSame(once, OpenUiStringRepair.repair(once))
    }

    @Test
    fun `cjk adjacent inner quotes are escaped`() {
        assertEquals(
            """root = Text("把\"模糊\"或\"重复\"的照片挑出来")""",
            OpenUiStringRepair.repair("""root = Text("把"模糊"或"重复"的照片挑出来")"""),
        )
    }

    @Test
    fun `inner quote followed by ascii comma is still repaired`() {
        // 英文里逗号紧跟内引号（He said "hi", …）：就近闭合会让后续散文落进实参位——回溯到真闭合引号
        assertEquals(
            """root = Callout("He said \"hi\", then left", "Title", "INFO")""",
            OpenUiStringRepair.repair("""root = Callout("He said "hi", then left", "Title", "INFO")"""),
        )
    }

    @Test
    fun `brackets and operators inside the literal are not code`() {
        assertEquals(
            """root = Text("a \"b\" (c) [d] + e")""",
            OpenUiStringRepair.repair("""root = Text("a "b" (c) [d] + e")"""),
        )
    }

    @Test
    fun `already escaped inner quotes stay untouched`() {
        assertEquals(
            """root = Text("say \"x\" and \"y\"")""",
            OpenUiStringRepair.repair("""root = Text("say \"x\" and "y"")"""),
        )
    }

    @Test
    fun `unterminated tail literal is repaired for streaming`() {
        assertEquals(
            """root = Markdown("a \"b\" c""",
            OpenUiStringRepair.repair("""root = Markdown("a "b" c"""),
        )
    }

    @Test
    fun `object values and named args are repaired`() {
        assertEquals(
            """root = Card([StatRow([{value: "9,474", label: "全部 \"项目\""}]), Button("开始 \"扫描\"", action = @Navigate("organize", "scan"))])""",
            OpenUiStringRepair.repair(
                """root = Card([StatRow([{value: "9,474", label: "全部 "项目""}]), Button("开始 "扫描"", action = @Navigate("organize", "scan"))])""",
            ),
        )
    }

    @Test
    fun `single quoted strings and apostrophes are untouched`() {
        assertEquals(
            """root = Text('it"s fine', "it's \"fine\" too")""",
            OpenUiStringRepair.repair("""root = Text('it"s fine', "it's "fine" too")"""),
        )
    }

    @Test
    fun `odd inner quote count is repaired up to the structural closer`() {
        assertEquals(
            """root = Text("a \"b")""",
            OpenUiStringRepair.repair("""root = Text("a "b")"""),
        )
    }

    @Test
    fun `comment lines with bare quotes are left alone`() {
        val program = "// summary: 把\"模糊\"挑出来\nroot = Text(\"x\")"
        assertSame(program, OpenUiStringRepair.repair(program))
    }

    @Test
    fun `mismatched trailing closers do not block the repair`() {
        // 真机实录同款结构缺陷：第三个 Button 少一个右括号、尾部多两个闭括号——端侧 autoClose
        // 对不匹配的闭括号不动栈、照常渲染，矫正器的括号口径必须与之一致
        assertEquals(
            """root = Column([Markdown("挑不出\"模糊\"的照片"), FollowupBar([Button("看进度", @ToAssistant("看看进度")])])])""",
            OpenUiStringRepair.repair(
                """root = Column([Markdown("挑不出"模糊"的照片"), FollowupBar([Button("看进度", @ToAssistant("看看进度")])])])""",
            ),
        )
    }

    @Test
    fun `closed literal followed by unknown syntax is not swallowed as a tail`() {
        // 完整程序：字面量其实已闭合（其后紧跟 `)`），只是尾部有本扫描器不认识的语法——
        // 不得借「流式尾段」兜底把它吞到文末（那会把 `") ;` 一起渲染进文案），应原文放行
        val program = """root = Text("a "b" c") ;"""
        assertSame(program, OpenUiStringRepair.repair(program))
    }

    @Test
    fun `assignment-like prose inside the literal is outvoted by backtracking`() {
        // 技术回复里常在文案中写 `align = "center"` 这类片段：就近闭合后它们恰好像合法的命名实参，
        // 只有全文回溯能投票出真闭合引号
        val body = (1..6).joinToString(" ") { i -> "k$i = \"v$i\"" }
        assertEquals(
            "root = Text(\"写法是 " + body.replace("\"", "\\\"") + "。\")",
            OpenUiStringRepair.repair("root = Text(\"写法是 $body。\")"),
        )
    }

    @Test
    fun `pathological literal gives up within budget instead of hanging`() {
        // 24 段赋值样片段 → 错误假设的组合数远超步数预算：要么原文放行、要么一次修对，不许挂起
        val body = (1..24).joinToString(" ") { i -> "k$i = \"v$i\"" }
        val program = "root = Text(\"写法是 $body。\")"
        val repaired = OpenUiStringRepair.repair(program)
        val literals = OpenUiStringScan.literals(repaired)
        assertTrue(
            repaired === program ||
                (literals.size == 1 && literals[0].content.count { ch -> ch == '"' } == 48),
            "budget outcome: " + (if (repaired === program) "unchanged" else "literals=${literals.size}"),
        )
    }

    @Test
    fun `prose without a program is returned unchanged`() {
        val prose = "He said \"hello\" to me, and then \"goodbye\"."
        assertSame(prose, OpenUiStringRepair.repair(prose))
    }
}
