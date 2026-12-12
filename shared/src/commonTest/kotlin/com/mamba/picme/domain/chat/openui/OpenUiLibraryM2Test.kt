package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * OpenUI 组件库 M2/M3 与扩展组件校验：
 * 组件注册表一致性 + BINDABLE_* / OBJECT_ARRAY / PRIMITIVE_ARRAY / ENUM 校验 + @Set 写 Num/Bool state + photo 投影求值。
 */
class OpenUiLibraryM2Test {

    private val noTools = OpenUiToolResolver { name, _ ->
        throw OpenUiToolNotFoundException(name)
    }

    private fun rendered(result: OpenUiResult): OpenUiResult.Rendered {
        assertIs<OpenUiResult.Rendered>(result)
        return result
    }

    private fun childrenOf(component: OpenUiValue.ComponentVal): List<OpenUiValue> =
        (component.props["children"] as OpenUiValue.Arr).v

    private fun childAt(root: OpenUiValue.ComponentVal, index: Int): OpenUiValue.ComponentVal {
        val child = childrenOf(root)[index]
        assertIs<OpenUiValue.ComponentVal>(child)
        return child
    }

    @Test
    fun `library registers the full official component set and derives componentNames`() {
        assertEquals(104, OpenUiLibrary.components.size)
        assertEquals(OpenUiLibrary.components.keys, OpenUiLibrary.componentNames)
        assertEquals(59, OpenUiLibrary.iconNames.size)
        val nameProp = OpenUiLibrary.components.getValue("Icon").props.single { prop -> prop.name == "name" }
        assertEquals(OpenUiPropType.ENUM, nameProp.type)
        assertEquals(OpenUiLibrary.iconNames, nameProp.enumValues)
    }

    @Test
    fun `bindable props accept literals and bindings across components`() = runTest {
        val program = """
            ${'$'}flag = false
            ${'$'}level = 50
            ${'$'}selected = ""
            ${'$'}body = "**结论**"
            root = Card([
                CheckBox("精选", ${'$'}flag),
                CheckBox("回收站", true),
                Slider(value = ${'$'}level),
                Slider(value = 30, min = 10, max = 90),
                Text("静态文案"),
                Text(${'$'}selected, "CAPTION"),
                Markdown("# 标题\n- 甲"),
                Markdown(${'$'}body),
                Switch("通知", ${'$'}flag),
                Switch("锁定", true)
            ])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, noTools).prepare())
        assertEquals(emptyList(), result.errors)
        assertEquals(OpenUiValue.Binding("\$flag"), childAt(result.root, 0).props["checked"])
        assertEquals(OpenUiValue.Bool(true), childAt(result.root, 1).props["checked"])
        val boundSlider = childAt(result.root, 2)
        assertEquals(OpenUiValue.Binding("\$level"), boundSlider.props["value"])
        assertEquals(OpenUiValue.Num(0.0), boundSlider.props["min"])
        assertEquals(OpenUiValue.Num(100.0), boundSlider.props["max"])
        val literalSlider = childAt(result.root, 3)
        assertEquals(OpenUiValue.Num(30.0), literalSlider.props["value"])
        assertEquals(OpenUiValue.Num(10.0), literalSlider.props["min"])
        assertEquals(OpenUiValue.Num(90.0), literalSlider.props["max"])
        assertEquals(OpenUiValue.Str("静态文案"), childAt(result.root, 4).props["text"])
        assertEquals(OpenUiValue.Binding("\$selected"), childAt(result.root, 5).props["text"])
        assertEquals(OpenUiValue.Str("# 标题\n- 甲"), childAt(result.root, 6).props["text"])
        assertEquals(OpenUiValue.Binding("\$body"), childAt(result.root, 7).props["text"])
        assertEquals(OpenUiValue.Binding("\$flag"), childAt(result.root, 8).props["checked"])
        assertEquals(OpenUiValue.Bool(true), childAt(result.root, 9).props["checked"])
    }

    @Test
    fun `bindable props reject wrong type and drop the component`() = runTest {
        val cases = listOf(
            """root = Card([CheckBox("精选", "yes"), Text("ok")])""",
            """root = Card([Slider(value = "high"), Text("ok")])""",
            """root = Card([Switch("通知", "yes"), Text("ok")])""",
        )
        for (program in cases) {
            val result = rendered(OpenUiSession(program, noTools).prepare())
            assertEquals(1, childrenOf(result.root).size, program)
            assertTrue(result.errors.any { error -> error.code == "type-mismatch" }, program)
        }
    }

    @Test
    fun `nested component arrays in object fields validate for tabs and accordion`() = runTest {
        val program = """
            root = Card([
                Tabs([{title: "照片", children: [Text("一页"), Icon("photo")]}, {title: "统计", children: []}]),
                Accordion([{title: "明细", children: [Text("一月 12 张"), Icon("photo")]}, {title: "空区", children: []}])
            ])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, noTools).prepare())
        assertEquals(emptyList(), result.errors)
        val tabList = childAt(result.root, 0).props["tabs"]
        assertIs<OpenUiValue.Arr>(tabList)
        assertEquals(2, tabList.v.size)
        val firstTab = tabList.v[0] as OpenUiValue.Obj
        assertEquals(OpenUiValue.Str("照片"), firstTab.v["title"])
        assertIs<OpenUiValue.ComponentVal>((firstTab.v["children"] as OpenUiValue.Arr).v[0])

        val accItems = childAt(result.root, 1).props["items"]
        assertIs<OpenUiValue.Arr>(accItems)
        assertEquals(2, accItems.v.size)
        val firstAcc = accItems.v[0] as OpenUiValue.Obj
        assertEquals(OpenUiValue.Str("明细"), firstAcc.v["title"])
        assertIs<OpenUiValue.ComponentVal>((firstAcc.v["children"] as OpenUiValue.Arr).v[0])
    }

    @Test
    fun `object array filters malformed elements and records type mismatch`() = runTest {
        val cases = listOf(
            """root = Card([Tabs([{title: "坏", children: 5}, {title: "好", children: [Text("x")]}])])""" to "tabs",
            """root = Card([Accordion([{title: "坏", children: 5}, {title: "好", children: [Text("x")]}])])""" to "items",
            """root = Card([PieChart("占比", [{label: "人像", value: 42}, {label: "风景"}])])""" to "slices",
            """root = Card([LineChart("趋势", ["a", "b"], [{name: "好", values: [1, 2]}, {name: "坏", values: [{label: "x"}]}])])""" to "series",
        )
        for ((program, propName) in cases) {
            val result = rendered(OpenUiSession(program, noTools).prepare())
            val listVal = childAt(result.root, 0).props[propName]
            assertIs<OpenUiValue.Arr>(listVal, program)
            assertEquals(1, listVal.v.size, program)
            assertTrue(result.errors.any { error -> error.code == "type-mismatch" }, program)
        }
    }

    @Test
    fun `set action writes bool and num state and re-evaluates bindings`() = runTest {
        val program = """
            ${'$'}flag = false
            ${'$'}level = 50
            root = Card([CheckBox("精选", ${'$'}flag), Slider(value = ${'$'}level), Text(${'$'}flag ? "开" : "关")])
        """.trimIndent()
        val session = OpenUiSession(program, noTools)
        rendered(session.prepare())

        session.applyAction(OpenUiAction("Set", listOf(OpenUiValue.Bool(true)), target = "\$flag"))
        session.applyAction(OpenUiAction("Set", listOf(OpenUiValue.Num(80.0)), target = "\$level"))

        assertEquals(OpenUiValue.Bool(true), session.state["\$flag"])
        assertEquals(OpenUiValue.Num(80.0), session.state["\$level"])
        val root = session.rootOrNull()!!
        assertEquals(OpenUiValue.Binding("\$flag"), childAt(root, 0).props["checked"])
        assertEquals(OpenUiValue.Binding("\$level"), childAt(root, 1).props["value"])
        assertEquals(OpenUiValue.Str("开"), childAt(root, 2).props["text"])
    }

    @Test
    fun `primitive array rejects invalid nesting or element types`() = runTest {
        val cases = listOf(
            """root = Card([Table([{label: "m"}], [[["a"]]]), Text("ok")])""",
            """root = Card([Table([{label: "m"}], [[{label: "x"}]]), Text("ok")])""",
            """root = Card([Table([{label: "m"}], "nope"), Text("ok")])""",
        )
        for (program in cases) {
            val result = rendered(OpenUiSession(program, noTools).prepare())
            assertEquals(1, childrenOf(result.root).size, program)
            assertTrue(result.errors.any { error -> error.code == "type-mismatch" }, program)
        }
    }

    @Test
    fun `m3 data display components evaluate valid programs`() = runTest {
        val program = """
            root = Card([
                Table([{label: "月份"}, {label: "数量"}], [["2026-01", 12], ["2026-02", true]]),
                PieChart("类目占比", [{label: "人像", value: 42}, {label: "风景", value: 18}]),
                LineChart("拍摄趋势", ["2026-01", "2026-02"], [{name: "全部", values: [12, 20]}, {name: "人像", values: [5, 9]}]),
                Callout("默认提示"),
                Callout("告警", "注意", "WARNING"),
                Text("7,120", "DISPLAY")
            ])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, noTools).prepare())
        assertEquals(emptyList(), result.errors)

        val rows = childAt(result.root, 0).props["rows"] as OpenUiValue.Arr
        assertEquals(2, rows.v.size)
        assertEquals(OpenUiValue.Str("2026-01"), (rows.v[0] as OpenUiValue.Arr).v[0])
        assertEquals(OpenUiValue.Num(12.0), (rows.v[0] as OpenUiValue.Arr).v[1])

        val slices = childAt(result.root, 1).props["slices"] as OpenUiValue.Arr
        assertEquals(OpenUiValue.Num(42.0), (slices.v[0] as OpenUiValue.Obj).v["value"])

        val chart = childAt(result.root, 2)
        val series = chart.props["series"] as OpenUiValue.Arr
        assertEquals(OpenUiValue.Num(12.0), ((series.v[0] as OpenUiValue.Obj).v["values"] as OpenUiValue.Arr).v[0])

        assertEquals(OpenUiValue.Str("INFO"), childAt(result.root, 3).props["tone"])
        assertEquals(OpenUiValue.Str("WARNING"), childAt(result.root, 4).props["tone"])
        assertEquals(OpenUiValue.Str("DISPLAY"), childAt(result.root, 5).props["role"])
    }

    @Test
    fun `invalid enum values fall back to schema defaults with error recorded`() = runTest {
        val calloutRes = rendered(OpenUiSession("""root = Card([Callout("提示", "t", "FATAL")])""", noTools).prepare())
        assertEquals(OpenUiValue.Str("INFO"), childAt(calloutRes.root, 0).props["tone"])
        assertTrue(calloutRes.errors.any { error -> error.code == "type-mismatch" })

        val alignRes = rendered(
            OpenUiSession("""root = Card([Column([Text("x")], align = "middle"), Text("ok")])""", noTools).prepare(),
        )
        assertEquals(2, childrenOf(alignRes.root).size)
        assertEquals(OpenUiValue.Str("stretch"), childAt(alignRes.root, 0).props["align"])
        assertTrue(alignRes.errors.any { error -> error.code == "type-mismatch" })
    }

    @Test
    fun `layout primitives and legacy spacing evaluate with defaults`() = runTest {
        val program = """
            root = Card([
                Grid([Text("a"), Text("b"), Text("c"), Text("d")], columns = 2),
                Box([Text("x")]),
                Spacer("s"),
                Row([Text("l"), Text("r")], weights = [1, 2]),
                Column([Text("7,120", "DISPLAY")], align = "center")
            ], spacing = "COMPACT")
        """.trimIndent()
        val result = rendered(OpenUiSession(program, noTools).prepare())
        assertEquals(emptyList(), result.errors)
        assertEquals(OpenUiValue.Str("COMPACT"), result.root.props["spacing"])
        assertEquals(OpenUiValue.Num(2.0), childAt(result.root, 0).props["columns"])
        assertEquals(OpenUiValue.Str("topStart"), childAt(result.root, 1).props["align"])
        assertEquals(OpenUiValue.Str("s"), childAt(result.root, 2).props["size"])
        assertEquals(
            OpenUiValue.Arr(listOf(OpenUiValue.Num(1.0), OpenUiValue.Num(2.0))),
            childAt(result.root, 3).props["weights"],
        )
        assertEquals(OpenUiValue.Str("center"), childAt(result.root, 4).props["align"])
    }

    @Test
    fun `photo projection components evaluate photo ids`() = runTest {
        val photos = OpenUiValue.Arr(
            listOf(
                OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(101.0), "date" to OpenUiValue.Str("2026-07-18"))),
                OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(102.0), "date" to OpenUiValue.Str("2026-07-19"))),
            ),
        )
        val tools = OpenUiToolResolver { name, _ ->
            if (name == "local_handle") photos else throw OpenUiToolNotFoundException(name)
        }
        val program = """
            photos = Query("local_handle", { handle: "local://scan/7f3a#photos" }, [])
            root = Card([
                ImageTextLarge("海边日落", photo = photos[0].id, subtitle = "2026-07-18"),
                ImageText("山顶云海", photo = photos[1].id),
                Banner("本周精选", photo = photos[0].id, subtitle = "2026-07-18"),
                StatRow([{value: "7,120", label: "照片"}, {value: "12", label: "月份"}]),
                ListItem("海边日落", photo = photos[0].id, trailing = "07-18"),
                VisualCardBlock([{body: "精选", bgPhoto: photos[0].id}]),
                CardHeader("2026年7月", actionLabel = "查看全部", action = OpenUrl("polang://gallery")),
                PhotoGrid(photos = [photos[0].id, photos[1].id], columns = 2),
                AvatarRow([{photo: photos[0].id, label: "妈妈"}, {photo: photos[1].id}])
            ])
        """.trimIndent()
        val result = rendered(OpenUiSession(program, tools).prepare())
        assertEquals(emptyList(), result.errors)
        assertEquals(OpenUiValue.Num(101.0), childAt(result.root, 0).props["photo"])
        assertEquals(OpenUiValue.Num(102.0), childAt(result.root, 1).props["photo"])
        assertEquals(OpenUiValue.Num(101.0), childAt(result.root, 2).props["photo"])
        assertEquals(2, (childAt(result.root, 3).props["items"] as OpenUiValue.Arr).v.size)
        assertEquals(OpenUiValue.Num(101.0), childAt(result.root, 4).props["photo"])
        val blockItem = ((childAt(result.root, 5).props["items"] as OpenUiValue.Arr).v[0] as OpenUiValue.Obj).v
        assertEquals(OpenUiValue.Num(101.0), blockItem["bgPhoto"])
        assertEquals(OpenUiValue.Str("查看全部"), childAt(result.root, 6).props["actionLabel"])
        assertEquals(
            OpenUiValue.Arr(listOf(OpenUiValue.Num(101.0), OpenUiValue.Num(102.0))),
            childAt(result.root, 7).props["photos"],
        )
        val avatars = (childAt(result.root, 8).props["items"] as OpenUiValue.Arr).v
        assertEquals(OpenUiValue.Num(101.0), (avatars[0] as OpenUiValue.Obj).v["photo"])
    }
}
