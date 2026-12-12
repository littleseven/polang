package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/**
 * [OpenUiSession] 引擎测试（OpenUI Lang 1.0 §2 entry/孤儿 + §6.1 Query + §6.3 动作
 * + §8.2/§8.4 组件校验恢复），含 spec §4.3 端到端示例。
 */
class OpenUiEngineTest {

    private class FakeTools(
        private val result: OpenUiValue = OpenUiValue.Null,
        private val error: Throwable? = null,
    ) {
        val calls = mutableListOf<Pair<String, Map<String, OpenUiValue>>>()
        val resolver = OpenUiToolResolver { name, args ->
            calls += name to args
            error?.let { e -> throw e }
            result
        }
    }

    private val noTools = OpenUiToolResolver { name, _ ->
        throw OpenUiToolNotFoundException(name)
    }

    private fun rendered(result: OpenUiResult): OpenUiResult.Rendered {
        assertIs<OpenUiResult.Rendered>(result)
        return result
    }

    private fun childrenOf(component: OpenUiValue.ComponentVal): List<OpenUiValue> =
        (component.props["children"] as OpenUiValue.Arr).v

    // ── entry 规则（§2.2） ──────────────────────────────────────────

    @Test
    fun `entry resolves root statement or falls back to first Card`() = runTest {
        val rootResult = rendered(OpenUiSession("root = Card([t])\nt = Text(\"hi\")", noTools).prepare())
        assertEquals("Card", rootResult.root.type)
        assertEquals("root", rootResult.root.statementId)
        val child = assertIs<OpenUiValue.ComponentVal>(childrenOf(rootResult.root).single())
        assertEquals(OpenUiValue.Str("hi"), child.props["text"])
        assertEquals(emptyList(), rootResult.errors)

        val fallbackResult = rendered(OpenUiSession("title = Text(\"x\")\npage = Card([title])", noTools).prepare())
        assertEquals("page", fallbackResult.root.statementId)
        assertTrue(fallbackResult.errors.any { error -> error.code == "no-root" })
    }

    @Test
    fun `invalid programs fail with expected errors`() = runTest {
        val cases = listOf(
            "t = Text(\"x\")" to "no-root",
            "root = 5\npage = Card([])" to "no-root",
            "   " to null,
            "just prose here" to "parse-failed",
        )
        for ((program, expectedCode) in cases) {
            val session = OpenUiSession(program, noTools)
            val result = session.prepare()
            assertIs<OpenUiResult.Failed>(result, program)
            assertNull(session.rootOrNull(), program)
            if (expectedCode != null) {
                assertTrue(result.errors.any { error -> error.code == expectedCode }, program)
            }
        }
    }

    // ── 组件校验恢复（§8.2/§8.4） ────────────────────────────────────

    @Test
    fun `unknown component yields placeholder for non-root and fails for root`() = runTest {
        val nonRoot = rendered(OpenUiSession("root = Card([Nope(1), Text(\"ok\")])", noTools).prepare())
        val children = childrenOf(nonRoot.root)
        assertEquals(2, children.size)
        assertEquals("Nope", assertIs<OpenUiValue.UnknownComponent>(children[0]).type)
        assertIs<OpenUiValue.ComponentVal>(children[1])
        assertTrue(nonRoot.errors.any { error -> error.code == "unknown-component" })

        val nested = rendered(
            OpenUiSession("root = Tabs([{title: \"T\", children: [FutureThing(\"x\")]}])", noTools).prepare(),
        )
        assertTrue(nested.errors.any { error -> error.code == "unknown-component" })
        val tabChildren = ((nested.root.props["tabs"] as OpenUiValue.Arr).v.single() as OpenUiValue.Obj).v["children"] as OpenUiValue.Arr
        assertIs<OpenUiValue.UnknownComponent>(tabChildren.v.single())

        val rootUnknown = OpenUiSession("root = FutureRoot(\"x\")", noTools).prepare()
        assertIs<OpenUiResult.Failed>(rootUnknown)
        assertTrue(rootUnknown.errors.any { error -> error.code == "unknown-component" })
        assertTrue(rootUnknown.errors.any { error -> error.code == "no-root" })
    }

    @Test
    fun `component prop validation recovers according to schema rules`() = runTest {
        val missing = rendered(OpenUiSession("t = Text()\nroot = Card([t])", noTools).prepare())
        assertEquals(0, childrenOf(missing.root).size)
        assertTrue(missing.errors.any { error -> error.code == "missing-required" && error.statementId == "t" })

        val mismatch = rendered(OpenUiSession("t = Text(5)\nroot = Card([t])", noTools).prepare())
        assertEquals(0, childrenOf(mismatch.root).size)
        assertTrue(mismatch.errors.any { error -> error.code == "type-mismatch" })

        val enumFallback = rendered(OpenUiSession("t = Text(\"a\", \"BOGUS\")\nroot = Card([t])", noTools).prepare())
        assertEquals(OpenUiValue.Str("BODY"), assertIs<OpenUiValue.ComponentVal>(childrenOf(enumFallback.root).single()).props["role"])
        assertTrue(enumFallback.errors.any { error -> error.code == "type-mismatch" })

        val excess = rendered(OpenUiSession("t = Text(\"a\", \"BODY\", \"ON_SURFACE\", 1, 99)\nroot = Card([t])", noTools).prepare())
        assertEquals(1, childrenOf(excess.root).size)
        assertTrue(excess.errors.any { error -> error.code == "excess-args" })

        val explicitNull = rendered(OpenUiSession("t = Text(\"a\", null)\nroot = Card([t])", noTools).prepare())
        assertEquals(OpenUiValue.Str("BODY"), assertIs<OpenUiValue.ComponentVal>(childrenOf(explicitNull.root).single()).props["role"])
        assertEquals(emptyList(), explicitNull.errors)

        val bucketsRes = rendered(
            OpenUiSession("""root = Card([BarChart("t", [{label: "a", count: 1}, {label: 2, count: 3}, "junk"])])""", noTools).prepare(),
        )
        val buckets = (childrenOf(bucketsRes.root).single() as OpenUiValue.ComponentVal).props["buckets"] as OpenUiValue.Arr
        assertEquals(1, buckets.v.size)
        assertTrue(bucketsRes.errors.any { error -> error.code == "type-mismatch" })
    }

    // ── Query 宿主工具（§6.1 M1 简化） ───────────────────────────────

    @Test
    fun `query resolves host tool or falls back to defaults on error`() = runTest {
        val tools = FakeTools(
            result = OpenUiValue.Arr(
                listOf(OpenUiValue.Obj(mapOf("label" to OpenUiValue.Str("a"), "count" to OpenUiValue.Num(1.0)))),
            ),
        )
        val okProgram = """
            root = Card([BarChart("t", buckets)])
            buckets = Query("local_handle", { handle: "local://scan/7f3a#histogram" }, [])
        """.trimIndent()
        val okRes = rendered(OpenUiSession(okProgram, tools.resolver).prepare())
        assertEquals(1, ((childrenOf(okRes.root).single() as OpenUiValue.ComponentVal).props["buckets"] as OpenUiValue.Arr).v.size)
        assertEquals(
            listOf<Pair<String, Map<String, OpenUiValue>>>(
                "local_handle" to mapOf("handle" to OpenUiValue.Str("local://scan/7f3a#histogram")),
            ),
            tools.calls,
        )

        val notFoundProgram = """
            root = Card([BarChart("t", buckets)])
            buckets = Query("nope", {}, [{label: "d", count: 1}])
        """.trimIndent()
        val notFoundRes = rendered(OpenUiSession(notFoundProgram, noTools).prepare())
        assertEquals(1, ((childrenOf(notFoundRes.root).single() as OpenUiValue.ComponentVal).props["buckets"] as OpenUiValue.Arr).v.size)
        assertTrue(notFoundRes.errors.any { error -> error.code == "tool-not-found" && error.statementId == "buckets" })

        val errorTools = FakeTools(error = IllegalStateException("boom"))
        val errRes = rendered(
            OpenUiSession("root = Card([BarChart(\"t\", buckets)])\nbuckets = Query(\"local_handle\", {}, [])", errorTools.resolver).prepare(),
        )
        assertTrue(errRes.errors.any { error -> error.code == "tool-error" })
    }

    @Test
    fun `query tool cancellation propagates instead of degrading`() = runTest {
        val tools = FakeTools(error = CancellationException("cancelled"))
        val program = """
            root = Card([BarChart("t", buckets)])
            buckets = Query("local_handle", {}, [])
        """.trimIndent()
        assertFailsWith<CancellationException> {
            OpenUiSession(program, tools.resolver).prepare()
        }
    }

    @Test
    fun `deep nesting does not crash and degrades to parse failure`() = runTest {
        val program = "a = " + "[".repeat(5000) + "1" + "]".repeat(5000)
        val result = OpenUiSession(program, noTools).prepare()
        assertIs<OpenUiResult.Failed>(result)
        assertTrue(result.errors.any { error -> error.code == "parse-exception" || error.code == "parse-failed" })
    }

    // ── @Set/@Reset 状态生命周期 ─────────────────────────────────────

    @Test
    fun `state lifecycle supports initial state set reset and cached queries`() = runTest {
        val tools = FakeTools(
            result = OpenUiValue.Arr(
                listOf(OpenUiValue.Obj(mapOf("label" to OpenUiValue.Str("a"), "count" to OpenUiValue.Num(1.0)))),
            ),
        )
        val program = """
            ${'$'}selected = ""
            root = Card([Text(${'$'}selected), chart])
            chart = BarChart("t", buckets, ${'$'}selected)
            buckets = Query("local_handle", {}, [])
        """.trimIndent()
        val session = OpenUiSession(program, tools.resolver, initialState = mapOf("\$selected" to OpenUiValue.Str("init")))
        rendered(session.prepare())
        assertEquals(1, tools.calls.size)
        assertEquals(OpenUiValue.Str("init"), session.state["\$selected"])

        session.applyAction(OpenUiAction("Set", listOf(OpenUiValue.Str("一月")), target = "\$selected"))
        assertEquals(OpenUiValue.Str("一月"), session.state["\$selected"])
        assertEquals(1, tools.calls.size)
        val text = assertIs<OpenUiValue.ComponentVal>(childrenOf(session.rootOrNull()!!).first())
        assertEquals(OpenUiValue.Binding("\$selected"), text.props["text"])
        val chart = assertIs<OpenUiValue.ComponentVal>(childrenOf(session.rootOrNull()!!)[1])
        assertEquals(OpenUiValue.Binding("\$selected"), chart.props["selected"])

        session.applyAction(OpenUiAction("Reset", listOf(OpenUiValue.Str("\$selected")), target = "\$selected"))
        assertEquals(OpenUiValue.Str(""), session.state["\$selected"])
    }

    @Test
    fun `counter pattern refreshes baked action args and rejects non-state target`() = runTest {
        val program = """
            ${'$'}n = 0
            root = Card([Button("plus", @Set(${'$'}n, ${'$'}n + 1)), Button("bad", @Set("x", 1))])
        """.trimIndent()
        val session = OpenUiSession(program, noTools)
        rendered(session.prepare())

        val firstAction = ((childrenOf(session.rootOrNull()!!)[0] as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions.single()
        assertEquals(OpenUiAction("Set", listOf(OpenUiValue.Num(1.0)), target = "\$n"), firstAction)

        val badAction = (childrenOf(session.rootOrNull()!!)[1] as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal
        assertEquals(emptyList<OpenUiAction>(), badAction.actions)
        assertNull(session.state["x"])

        session.applyAction(firstAction)
        assertEquals(OpenUiValue.Num(1.0), session.state["\$n"])
        val secondAction = ((childrenOf(session.rootOrNull()!!)[0] as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions.single()
        assertEquals(OpenUiAction("Set", listOf(OpenUiValue.Num(2.0)), target = "\$n"), secondAction)
    }

    // ── 动作表达式与 @Run ────────────────────────────────────────────

    @Test
    fun `action expressions normalize bare wrapped custom and unknown calls`() = runTest {
        val program = """
            ${'$'}a = 0
            root = Card([
                Button("Save", @ToAssistant("Save")),
                Button("Do", Action([@Set(${'$'}a, 1), @OpenUrl("https://x")])),
                Button("全部", @Navigate("gallery_search", "7月的照片")),
                Button("x", @Teleport("gallery"))
            ])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, noTools).prepare())
        val children = childrenOf(result.root)

        val bare = ((children[0] as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions
        assertEquals(listOf(OpenUiAction("ToAssistant", listOf(OpenUiValue.Str("Save")))), bare)

        val wrapped = ((children[1] as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions
        assertEquals(
            listOf(
                OpenUiAction("Set", listOf(OpenUiValue.Num(1.0)), target = "\$a"),
                OpenUiAction("OpenUrl", listOf(OpenUiValue.Str("https://x"))),
            ),
            wrapped,
        )

        val custom = ((children[2] as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions
        assertEquals(
            listOf(OpenUiAction("Navigate", listOf(OpenUiValue.Str("gallery_search"), OpenUiValue.Str("7月的照片")))),
            custom,
        )

        assertTrue(result.errors.any { error -> error.code == "unknown-function" })
    }

    @Test
    fun `run tool action handles mutation success failure query refetch and missing target`() = runTest {
        val okTools = FakeTools(result = OpenUiValue.Obj(mapOf("ok" to OpenUiValue.Bool(true))))
        val okProgram = """
            photos = [{"id": 42}]
            fav = Mutation("favorite_media", { id: photos[0].id })
            buckets = Query("local_handle", {}, [])
            root = Card([Button("收藏", Action([@Run(fav), @ToAssistant(fav.status)]))])
        """.trimIndent()
        val okSession = OpenUiSession(okProgram, okTools.resolver)
        rendered(okSession.prepare())
        assertEquals(1, okTools.calls.size)

        assertTrue(okSession.runToolAction("fav"))
        assertEquals("favorite_media" to mapOf("id" to OpenUiValue.Num(42.0)), okTools.calls[1])
        val okAction = ((childrenOf(okSession.rootOrNull()!!).single() as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions[1]
        assertEquals(OpenUiValue.Str("success"), okAction.args[0])

        assertTrue(okSession.runToolAction("buckets"))
        assertEquals(3, okTools.calls.size)

        assertEquals(false, okSession.runToolAction("nope"))
        assertTrue(okSession.lastErrors().any { error -> error.code == "run-target-missing" })

        val errTools = FakeTools(error = IllegalStateException("boom"))
        val errSession = OpenUiSession(
            """fav = Mutation("favorite_media", { id: 1 })
root = Card([Button("收藏", Action([@Run(fav), @ToAssistant(fav.status)]))])""",
            errTools.resolver,
        )
        rendered(errSession.prepare())
        assertEquals(false, errSession.runToolAction("fav"))
        assertTrue(errSession.lastErrors().any { error -> error.code == "tool-error" && error.statementId == "fav" })
        val errAction = ((childrenOf(errSession.rootOrNull()!!).single() as OpenUiValue.ComponentVal).props["action"] as OpenUiValue.ActionVal).actions[1]
        assertEquals(OpenUiValue.Str("error"), errAction.args[0])

        val missingSession = OpenUiSession("fav = Mutation(\"nope\", {})\nroot = Card([Button(\"收藏\", @Run(fav))])", noTools)
        rendered(missingSession.prepare())
        assertEquals(false, missingSession.runToolAction("fav"))
        assertTrue(missingSession.lastErrors().any { error -> error.code == "tool-not-found" && error.statementId == "fav" })
    }

    // ── 孤儿与可达性（§2.3） ────────────────────────────────────────

    @Test
    fun `orphan detection excludes query arg references`() = runTest {
        val tools = FakeTools(result = OpenUiValue.Arr(emptyList()))
        val program = """
            root = Card([t])
            t = Text("a")
            old = Text("b")
            buckets = Query("local_handle", { h: handleId }, [])
            handleId = "local://x"
        """.trimIndent()
        val session = OpenUiSession(program, tools.resolver)
        rendered(session.prepare())
        assertEquals(setOf("old"), session.orphans)
        assertEquals(
            listOf<Pair<String, Map<String, OpenUiValue>>>(
                "local_handle" to mapOf("h" to OpenUiValue.Str("local://x")),
            ),
            tools.calls,
        )
    }

    // ── 端到端（设计 spec §4.3 示例程序） ────────────────────────────

    @Test
    fun `end to end spec example renders with query filled buckets`() = runTest {
        val tools = FakeTools(
            result = OpenUiValue.Arr(
                listOf(
                    OpenUiValue.Obj(mapOf("label" to OpenUiValue.Str("2026-09"), "count" to OpenUiValue.Num(12.0))),
                    OpenUiValue.Obj(mapOf("label" to OpenUiValue.Str("2026-10"), "count" to OpenUiValue.Num(7.0))),
                ),
            ),
        )
        val program = """
            ${'$'}selected = ""
            root = Card([title, chart])
            title = Text("月度照片分布", "SUBHEAD")
            chart = BarChart("按月份", buckets, ${'$'}selected)
            buckets = Query("local_handle", { handle: "local://scan/7f3a#histogram" }, [])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, tools.resolver).prepare())

        assertEquals(emptyList(), result.errors)
        assertEquals("Card", result.root.type)
        val children = childrenOf(result.root)
        assertEquals(2, children.size)
        val title = assertIs<OpenUiValue.ComponentVal>(children[0])
        assertEquals(OpenUiValue.Str("月度照片分布"), title.props["text"])
        assertEquals(OpenUiValue.Str("SUBHEAD"), title.props["role"])
        assertEquals(OpenUiValue.Str("ON_SURFACE"), title.props["colorRole"])

        val chart = assertIs<OpenUiValue.ComponentVal>(children[1])
        assertEquals(OpenUiValue.Str("按月份"), chart.props["title"])
        assertEquals(OpenUiValue.Binding("\$selected"), chart.props["selected"])
        assertEquals(2, (chart.props["buckets"] as OpenUiValue.Arr).v.size)
        assertEquals(1, tools.calls.size)
    }

    // ── Image 组件 ──────────────────────────────────────────────────

    @Test
    fun `image component handles projection id explicit aspect and placeholder`() = runTest {
        val tools = FakeTools(
            result = OpenUiValue.Arr(
                listOf(OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(101.0), "date" to OpenUiValue.Str("2026-10-01")))),
            ),
        )
        val program = """
            photos = Query("local_handle", { handle: "local://scan/7f3a#photos" }, [])
            root = Card([Image(photos[0].id), Image(42, 1.5), Image()])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, tools.resolver).prepare())
        assertEquals(emptyList(), result.errors)
        val children = childrenOf(result.root)
        assertEquals(3, children.size)
        val img0 = assertIs<OpenUiValue.ComponentVal>(children[0])
        assertEquals(OpenUiValue.Num(101.0), img0.props["photo"])
        assertNull(img0.props["aspect"])
        val img1 = assertIs<OpenUiValue.ComponentVal>(children[1])
        assertEquals(OpenUiValue.Num(42.0), img1.props["photo"])
        assertEquals(OpenUiValue.Num(1.5), img1.props["aspect"])
        assertTrue(result.errors.none { error -> error.code == "missing-required" })
    }

    // ── viewState 编解码与契约 ───────────────────────────────────────

    @Test
    fun `viewState encodes decodes escapes and tolerates legacy or malformed input`() {
        val entries = mapOf("selected" to "一月", "month" to "a=b;c%d", "weird=name" to "v")
        val encoded = OpenUiContract.encodeViewState(entries)
        assertTrue(encoded.contains("a%3Db%3Bc%25d"))
        assertTrue(encoded.contains("weird%3Dname"))
        assertEquals(entries, OpenUiContract.decodeViewState(encoded))

        assertEquals("selected=x", OpenUiContract.encodeViewState(mapOf("\$selected" to "x")))
        assertEquals("selected=一月", OpenUiContract.viewStateOfSelected("一月"))
        assertEquals("一月", OpenUiContract.selectedOfViewState("selected=一月"))
        assertNull(OpenUiContract.selectedOfViewState("other"))
        assertNull(OpenUiContract.selectedOfViewState(null))
        assertEquals(mapOf("a" to "1"), OpenUiContract.decodeViewState("garbage;a=1;=x;;"))
        assertEquals(emptyMap(), OpenUiContract.decodeViewState(null))
        assertEquals(emptyMap(), OpenUiContract.decodeViewState(""))
        assertEquals(setOf("Set", "Reset", "Run", "ToAssistant", "OpenUrl"), OpenUiContract.ENGINE_ACTIONS)
    }
}
