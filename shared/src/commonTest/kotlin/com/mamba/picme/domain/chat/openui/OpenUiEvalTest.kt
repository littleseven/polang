package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [OpenUiRuntime] 求值语义测试（OpenUI Lang 1.0 §3）：
 * 算术/强转/真值/宽松相等、成员访问与 pluck、内置函数全项、引用提升/环/未解析/store。
 */
class OpenUiEvalTest {

    private class EvalOutcome(
        val value: OpenUiValue?,
        val errors: List<OpenUiError>,
        val unresolved: Set<String>,
    )

    private fun evaluate(
        program: String,
        name: String = "x",
        store: Map<String, OpenUiValue> = emptyMap(),
    ): EvalOutcome {
        val parsed = OpenUiParser.parse(program)
        val runtime = OpenUiRuntime(
            statements = linkedMapOf<String, OpenUiStatement>()
                .also { map -> parsed.statements.forEach { stmt -> map[stmt.name] = stmt } },
            store = store.toMutableMap(),
            queryResults = mutableMapOf(),
            mutationResults = emptyMap(),
        )
        val value = runtime.evalStatement(name)
        return EvalOutcome(value, runtime.errors.toList(), runtime.unresolved.toSet())
    }

    private fun eval(program: String, name: String = "x"): OpenUiValue? = evaluate(program, name).value

    @Test
    fun `arithmetic coercion equality truthiness and logical operators follow spec`() {
        val cases: List<Pair<String, OpenUiValue>> = listOf(
            """x = "5" * 2""" to OpenUiValue.Num(10.0),
            """x = "abc" - 1""" to OpenUiValue.Num(-1.0),
            "x = true + 1" to OpenUiValue.Num(2.0),
            "x = null + 5" to OpenUiValue.Num(5.0),
            """x = "10" + 1""" to OpenUiValue.Str("101"),
            """x = "a" + null""" to OpenUiValue.Str("a"),
            "x = 1 + 2" to OpenUiValue.Num(3.0),
            "x = 1 / 0" to OpenUiValue.Num(0.0),
            "x = 1 % 0" to OpenUiValue.Num(0.0),
            "x = 5 / 2" to OpenUiValue.Num(2.5),
            """x = 5 == "5" """ to OpenUiValue.Bool(true),
            "x = 0 == false" to OpenUiValue.Bool(true),
            "x = null == 0" to OpenUiValue.Bool(false),
            "x = null == null" to OpenUiValue.Bool(true),
            """x = 1 != "2" """ to OpenUiValue.Bool(true),
            """x = "a" == "b" """ to OpenUiValue.Bool(false),
            "x = [] ? 1 : 2" to OpenUiValue.Num(1.0),
            "x = {} ? 1 : 2" to OpenUiValue.Num(1.0),
            """x = "" ? 1 : 2""" to OpenUiValue.Num(2.0),
            "x = 0 ? 1 : 2" to OpenUiValue.Num(2.0),
            "x = false ? 1 : 2" to OpenUiValue.Num(2.0),
            "x = null ? 1 : 2" to OpenUiValue.Num(2.0),
            """x = 0 || "d" """ to OpenUiValue.Str("d"),
            "x = 1 && 2" to OpenUiValue.Num(2.0),
            """x = "" && 2""" to OpenUiValue.Str(""),
            "x = !1" to OpenUiValue.Bool(false),
            "x = !!0 || false" to OpenUiValue.Bool(false),
        )
        for ((program, expected) in cases) {
            assertEquals(expected, eval(program), program)
        }
    }

    @Test
    fun `member access pluck length and indexing handle arrays objects and scalars`() {
        val program = """
            users = [{name: "a", age: 1}, {name: "b"}]
            names = users.name
            ages = users.age
            n = users.length
            m = [[1, 2], [3, 4]]
            firsts = m.0
            first = users[0].name
            oob = users[9]
            o = {k: 7}
            byKey = o["k"]
            byNull = o[null]
            fromNull = nothing.field
            fromScalar = 5.field
        """.trimIndent()
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Str("a"), OpenUiValue.Str("b"))), eval(program, "names"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(1.0), OpenUiValue.Null)), eval(program, "ages"))
        assertEquals(OpenUiValue.Num(2.0), eval(program, "n"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(1.0), OpenUiValue.Num(3.0))), eval(program, "firsts"))
        assertEquals(OpenUiValue.Str("a"), eval(program, "first"))
        assertEquals(OpenUiValue.Null, eval(program, "oob"))
        assertEquals(OpenUiValue.Num(7.0), eval(program, "byKey"))
        assertEquals(OpenUiValue.Null, eval(program, "byNull"))
        assertEquals(OpenUiValue.Null, eval(program, "fromNull"))
        assertEquals(OpenUiValue.Null, eval(program, "fromScalar"))
    }

    @Test
    fun `collection builtins count first last sum avg min max`() {
        val cases: List<Pair<String, OpenUiValue>> = listOf(
            "x = @Count([1, 2, 3])" to OpenUiValue.Num(3.0),
            """x = @Count("nope")""" to OpenUiValue.Num(0.0),
            "x = @First([1, 2])" to OpenUiValue.Num(1.0),
            "x = @Last([1, 2])" to OpenUiValue.Num(2.0),
            "x = @First([])" to OpenUiValue.Null,
            """x = @Last("nope")""" to OpenUiValue.Null,
            """x = @Sum([1, "2", true])""" to OpenUiValue.Num(4.0),
            "x = @Avg([2, 4])" to OpenUiValue.Num(3.0),
            "x = @Avg([])" to OpenUiValue.Num(0.0),
            "x = @Min([3, 1, 2])" to OpenUiValue.Num(1.0),
            "x = @Max([3, 1, 2])" to OpenUiValue.Num(3.0),
            "x = @Min([])" to OpenUiValue.Num(0.0),
        )
        for ((program, expected) in cases) {
            assertEquals(expected, eval(program), program)
        }
    }

    @Test
    fun `filter and sort builtins handle ops dot paths stability and non-arrays`() {
        val program = """
            items = [{n: "a", v: 1}, {n: "b", v: 2}]
            big = @Filter(items, "v", ">", 1)
            eqN = @Filter(items, "n", "==", "a")
            neq = @Filter([1, 2], "", "!=", 1)
            words = @Filter(["apple", "banana"], "", "contains", "app")
            unknownOp = @Filter([1, 2], "", "~~", 1)
            notArray = @Filter("x", "", "==", 1)
            defaultOp = @Filter([1, null, 2], "")
        """.trimIndent()
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Obj(mapOf("n" to OpenUiValue.Str("b"), "v" to OpenUiValue.Num(2.0))))), eval(program, "big"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Obj(mapOf("n" to OpenUiValue.Str("a"), "v" to OpenUiValue.Num(1.0))))), eval(program, "eqN"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(2.0))), eval(program, "neq"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Str("apple"))), eval(program, "words"))
        assertEquals(OpenUiValue.Arr(emptyList()), eval(program, "unknownOp"))
        assertEquals(OpenUiValue.Arr(emptyList()), eval(program, "notArray"))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Null)), eval(program, "defaultOp"))

        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Str("1"), OpenUiValue.Str("9"), OpenUiValue.Str("10"))), eval("""x = @Sort(["10", "9", "1"], "")"""))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(3.0), OpenUiValue.Num(2.0), OpenUiValue.Num(1.0))), eval("""x = @Sort([1, 3, 2], "", "desc")"""))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Str("apple"), OpenUiValue.Str("banana"))), eval("""x = @Sort(["banana", "apple"], "")"""))
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Str("a"), OpenUiValue.Str("B"))), eval("""x = @Sort(["B", "a"], "")"""))
        assertEquals(OpenUiValue.Str("x"), eval("""x = @Sort("x", "")"""))
    }

    @Test
    fun `math builtins and unknown at-call`() {
        assertEquals(OpenUiValue.Num(3.0), eval("x = @Round(2.5)"))
        assertEquals(OpenUiValue.Num(-2.0), eval("x = @Round(-2.5)"))
        assertEquals(OpenUiValue.Num(3.14), eval("x = @Round(3.14159, 2)"))
        assertEquals(OpenUiValue.Num(2.0), eval("x = @Abs(-2)"))
        assertEquals(OpenUiValue.Num(2.0), eval("x = @Floor(2.9)"))
        assertEquals(OpenUiValue.Num(3.0), eval("x = @Ceil(2.1)"))

        val outcome = evaluate("x = @Foo(1)")
        assertEquals(OpenUiValue.Null, outcome.value)
        assertTrue(outcome.errors.any { error -> error.code == "unknown-function" })
    }

    @Test
    fun `references handle hoisting cycles unresolved duplicates and state store`() {
        assertEquals(OpenUiValue.Num(2.0), eval("a = b\nb = 2", "a"))
        assertEquals(OpenUiValue.Num(2.0), eval("a = 1\na = 2", "a"))

        val cycle = evaluate("a = b\nb = a", "a")
        assertNull(cycle.value)
        assertTrue(cycle.unresolved.isNotEmpty())

        val missing = evaluate("x = missing")
        assertNull(missing.value)
        assertTrue("missing" in missing.unresolved)
        assertEquals(OpenUiValue.Arr(listOf(OpenUiValue.Num(1.0), OpenUiValue.Num(3.0))), eval("x = [1, missing, 3]"))

        assertEquals(OpenUiValue.Num(5.0), evaluate("x = ${'$'}count + 1", store = mapOf("\$count" to OpenUiValue.Num(4.0))).value)
    }
}
