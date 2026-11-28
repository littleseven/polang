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
    fun `pathological assignment-like literal is repaired linearly within budget`() {
        // 24 段赋值样片段：每个错误候选的下一字符（`v` / `k` / `。`）即在非原子位失败、立刻换下一个
        // 候选，回溯是线性的（实测约 350 步、200 段约 3200 步，远低于 MAX_STEPS）——不会指数爆炸、
        // 不会触发预算放行，恰一次修对（48 个内引号全部转义为单个字面量）
        val body = (1..24).joinToString(" ") { i -> "k$i = \"v$i\"" }
        val program = "root = Text(\"写法是 $body。\")"
        val repaired = OpenUiStringRepair.repair(program)
        assertEquals("root = Text(\"写法是 " + body.replace("\"", "\\\"") + "。\")", repaired)
        val literals = OpenUiStringScan.literals(repaired)
        assertEquals(1, literals.size)
        assertEquals(48, literals[0].content.count { ch -> ch == '"' })
    }

    // ── 近似边界钉值（2026-11-29 独立 fuzz 评审）：以下都是文法级歧义 / 安全无操作的现状行为，
    //    断言的是「今天实际输出什么」，任何改动都必须是有意为之 ──

    @Test
    fun `inner quote directly followed by a separator is repaired as two literals`() {
        // 歧义边界 ①（就近优先）：`"hi"` 之后的 `,` 是合法后继，就近候选被接受——修成两个字面量，
        // 无法恢复为一个字符串（端上 Text 只读首实参 `He said "hi`）。fuzz 评审残余集中于此形态
        val repaired = OpenUiStringRepair.repair("""root = Text("He said "hi", "bye" now")""")
        assertEquals("""root = Text("He said \"hi", "bye\" now")""", repaired)
        assertEquals(
            listOf("""He said \"hi""", """bye\" now"""),
            OpenUiStringScan.literals(repaired).map { literal -> literal.content },
        )
    }

    @Test
    fun `inner quotes around an equals sign are rewritten into a binding shape`() {
        // 歧义边界 ②：`=` 是合法后继，两侧就近候选都成立——并非原文放行，而是被当成 `X = Y` 绑定形态
        // 改写（端上解析为 3 个位置实参 `写法 "a` / Null / `b" 这样`，Text 只读首实参）。钉住现状
        assertEquals(
            """root = Text("写法 \"a"="b\" 这样")""",
            OpenUiStringRepair.repair("""root = Text("写法 "a"="b" 这样")"""),
        )
    }

    @Test
    fun `inner quote followed by a comment start is left for stripComments`() {
        // 歧义边界 ③：注释起首（`//` / `#`）也算合法后继 → 就近候选被接受、原文同一引用放行；
        // 其后整行被 OpenUiParser 注释剥离当注释吃掉（prepareSource 只剩 `Text("a "`），字面量不修
        val slashes = """root = Text("a "//b" c")"""
        val hash = """root = Text("tag "#"hot" 这里")"""
        assertSame(slashes, OpenUiStringRepair.repair(slashes))
        assertSame(hash, OpenUiStringRepair.repair(hash))
        assertEquals("root = Text(\"a \"", OpenUiParser.prepareSource(slashes))
        assertEquals("root = Text(\"tag \"", OpenUiParser.prepareSource(hash))
    }

    @Test
    fun `adjacent trailing quotes are resolved towards the syntactic closer`() {
        // 歧义边界 ④（相邻 `""` 固有歧义）：候选 `明"` 之后是 `"`（不合法）→ 回溯到尾 `"`（其后是 `)`），
        // 此形态恰好读作「词尾引号 + 闭合引号」修成单字面量 `叫"小明"`；与空串 / 已转义引号的读法无法区分
        val repaired = OpenUiStringRepair.repair("""root = Text("叫"小明"")""")
        assertEquals("""root = Text("叫\"小明\"")""", repaired)
        assertEquals(
            listOf("""叫\"小明\""""),
            OpenUiStringScan.literals(repaired).map { literal -> literal.content },
        )
    }

    @Test
    fun `bom-prefixed line is skipped as a whole without repair`() {
        // 安全无操作：BOM 既非 `$` 也非标识符起首 → depth-0 行首判定不成立、整行跳过（单步），
        // 该行字面量不修、原文同一引用返回；BOM 落在注释行时后续语句照常修
        val bom = "\uFEFFroot = Text(\"a \"b\" c\")"
        assertSame(bom, OpenUiStringRepair.repair(bom))
        assertEquals(
            "\uFEFF// summary: x\nroot = Text(\"a \\\"b\\\" c\")",
            OpenUiStringRepair.repair("\uFEFF// summary: x\nroot = Text(\"a \"b\" c\")"),
        )
    }

    @Test
    fun `literals on depth-0 continuation lines are left untouched`() {
        // 安全无操作：括号栈为空时换行置 lineHead，续行以 `?` / `:` / 标识符起首但不是 `名 =` 形态
        // → 整行跳过，续行上的字面量不扫不修
        val ternary = "root = \$flag\n    ? Text(\"x \"y\" z\")\n    : Text(\"p\")"
        val plus = "root = Text(\"a\") +\n    Text(\"b \"c\" d\")"
        assertSame(ternary, OpenUiStringRepair.repair(ternary))
        assertSame(plus, OpenUiStringRepair.repair(plus))
    }

    @Test
    fun `stray token after a statement aborts the whole program`() {
        // 安全无操作（all-or-nothing）：语句之后同一行出现近似文法不认识的 token → 回溯耗尽、整程序
        // 扫描返回 null、原文同一引用放行——前面本可修复的字面量也一并不修
        val stray = """root = Text("a "b" c") junk"""
        assertSame(stray, OpenUiStringRepair.repair(stray))
        val twoStatements = "a = Text(\"a \"b\" c\")\nb = Text(\"d \"e\" f\") junk"
        assertSame(twoStatements, OpenUiStringRepair.repair(twoStatements))
        // 对照：去掉游离 token 后两条语句都修
        assertEquals(
            "a = Text(\"a \\\"b\\\" c\")\nb = Text(\"d \\\"e\\\" f\")",
            OpenUiStringRepair.repair("a = Text(\"a \"b\" c\")\nb = Text(\"d \"e\" f\")"),
        )
    }

    @Test
    fun `prose without a program is returned unchanged`() {
        val prose = "He said \"hello\" to me, and then \"goodbye\"."
        assertSame(prose, OpenUiStringRepair.repair(prose))
    }
}
