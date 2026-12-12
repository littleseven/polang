package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [OpenUiParser] 词法/文法测试（OpenUI Lang 1.0 §1）：
 * 语句边界、fence/注释剥离、数字边界、可选逗号与对象 key、裸双引号恢复。
 */
class OpenUiParserTest {

    private fun statementNames(program: String): List<String> =
        OpenUiParser.parse(program).statements.map { stmt -> stmt.name }

    private fun evaluate(program: String, name: String): OpenUiValue? {
        val parsed = OpenUiParser.parse(program)
        val runtime = OpenUiRuntime(
            statements = linkedMapOf<String, OpenUiStatement>()
                .also { map -> parsed.statements.forEach { stmt -> map[stmt.name] = stmt } },
            store = mutableMapOf(),
            queryResults = mutableMapOf(),
            mutationResults = emptyMap(),
        )
        return runtime.evalStatement(name)
    }

    @Test
    fun `statement boundaries handle brackets multiline strings and ternaries`() {
        assertEquals(listOf("root"), statementNames("root = Card([\n  Text(\"a\"),\n])"))

        val multilineStr = "t = Text(\"line1\nline2\")"
        assertEquals(listOf("t"), statementNames(multilineStr))
        assertEquals(OpenUiValue.Str("line1\nline2"), assertIs<OpenUiValue.ComponentVal>(evaluate(multilineStr, "t")).props["text"])

        val multilineTernary = """
            status = ${'$'}count > 0
              ? "Has items"
              : "Empty"
            next = 1
        """.trimIndent()
        assertEquals(listOf("status", "next"), statementNames(multilineTernary))

        val colonBreak = "status = 1 > 2 ? \"Has items\" :\n  \"Empty\"\nnext = 1"
        assertEquals(listOf("status", "next"), statementNames(colonBreak))
        assertEquals(OpenUiValue.Str("Empty"), evaluate(colonBreak, "status"))

        val operatorBreak = "total = false ? 10 : 1 +\n  2\nnext = 3"
        assertEquals(listOf("total", "next"), statementNames(operatorBreak))
        assertEquals(OpenUiValue.Num(3.0), evaluate(operatorBreak, "total"))
    }

    @Test
    fun `fence extraction comment stripping and shapeless lines`() {
        val fenced = """
            outside = 9
            ```openui
            a = 1
            ```
            中间散文
            ```
            b = 2
            ```
        """.trimIndent()
        assertEquals(listOf("a", "b"), statementNames(fenced))

        val commented = "// 整行注释\na = 1 # 行尾注释\nb = \"http://x#y\" // 注释"
        assertEquals(listOf("a", "b"), statementNames(commented))
        assertEquals(OpenUiValue.Str("http://x#y"), evaluate(commented, "b"))

        assertEquals(listOf("a"), statementNames("just some prose\na = 1"))
    }

    @Test
    fun `numeric lexing boundaries handle trailing dot dangling exponent and unary minus`() {
        assertEquals(listOf("a", "b"), statementNames("a = 1.\nb = 2"))
        assertEquals(OpenUiValue.Null, evaluate("a = 1.\nb = 2", "a"))

        val dangling = evaluate("a = 1e\nb = 2", "a")
        assertTrue(assertIs<OpenUiValue.Num>(dangling).v.isNaN())

        val minus = "a = [-2]\nb = [1 -2]"
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(-2.0))), evaluate(minus, "a"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(-1.0))), evaluate(minus, "b"))
    }

    @Test
    fun `optional commas object key forms single-char logical ops and bare builtin ref`() {
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(1.0), OpenUiValue.Num(2.0), OpenUiValue.Num(3.0))), evaluate("a = [1 2 3]", "a"))
        assertEquals(OpenUiValue.Obj(mapOf("x" to OpenUiValue.Num(1.0), "y" to OpenUiValue.Num(2.0))), evaluate("o = {x: 1, y: 2,}", "o"))
        assertEquals(OpenUiValue.Str("BODY"), assertIs<OpenUiValue.ComponentVal>(evaluate("c = Text(\"a\", \"BODY\",)", "c")).props["role"])

        val keys = assertIs<OpenUiValue.Obj>(evaluate("o = {name: 1, \"str\": 2, 3: 3, ${'$'}sel: 4, Comp: 5}", "o"))
        assertEquals(listOf("name", "str", "3", "sel", "Comp"), keys.v.keys.toList())

        assertEquals(OpenUiValue.Bool(false), evaluate("a = true & false", "a"))
        assertEquals(OpenUiValue.Bool(true), evaluate("b = true | false", "b"))

        val parsed = OpenUiParser.parse("a = Count([1,2])")
        val runtime = OpenUiRuntime(
            statements = parsed.statements.associateBy { stmt -> stmt.name },
            store = mutableMapOf(),
            queryResults = mutableMapOf(),
            mutationResults = emptyMap(),
        )
        assertNull(runtime.evalStatement("a"))
        assertTrue("Count" in runtime.unresolved)
    }

    @Test
    fun `unescaped inner double quotes and real truncated reply parse in full`() {
        val simple =
            "root = Column([Markdown(\"先说结论：**现在还挑不出\"模糊\"或\"重复\"的照片**，没有\"截图\"\"文档\"这类标签可筛。\"), " +
                "FollowupBar([Button(\"怎么启动扫描\", @ToAssistant(\"怎么启动相册扫描\"))])])"
        val simpleChildren = assertIs<OpenUiValue.Arr>(assertIs<OpenUiValue.ComponentVal>(evaluate(simple, "root")).props["children"]).v
        assertEquals(
            OpenUiValue.Str("先说结论：**现在还挑不出\"模糊\"或\"重复\"的照片**，没有\"截图\"\"文档\"这类标签可筛。"),
            assertIs<OpenUiValue.ComponentVal>(simpleChildren[0]).props["text"],
        )
        assertEquals("FollowupBar", assertIs<OpenUiValue.ComponentVal>(simpleChildren[1]).type)

        val realChildren = assertIs<OpenUiValue.Arr>(
            assertIs<OpenUiValue.ComponentVal>(evaluate(OpenUiBareQuoteFixtures.realDefectiveProgram, "root")).props["children"],
        ).v
        assertEquals(OpenUiValue.Str(OpenUiBareQuoteFixtures.realMarkdownText), assertIs<OpenUiValue.ComponentVal>(realChildren[0]).props["text"])
        assertEquals(3, assertIs<OpenUiValue.Arr>(assertIs<OpenUiValue.ComponentVal>(realChildren[1]).props["items"]).v.size)
    }
}
