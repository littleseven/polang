package com.mamba.picme.features.debug.openui

import com.mamba.picme.domain.chat.openui.OpenUiLayoutValidator
import com.mamba.picme.domain.chat.openui.OpenUiPromptAssets
import com.mamba.picme.domain.chat.openui.OpenUiResult
import com.mamba.picme.domain.chat.openui.OpenUiSession
import com.mamba.picme.domain.chat.openui.OpenUiValue
import com.mamba.picme.domain.chat.openui.RenderOpenUiValidator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 调试画廊 v14 皮肤样例守卫（2026-11-29 卡精致化 v14，spec《2026-11-29-openui-card-refinement-design》§4）：
 * 真机验收脚本按名字找样例——五条样例的名字与顺序钉死；每条程序必须被 shared 引擎
 * （[OpenUiSession.prepare]，与 server OpenUiPromptAssetsTest「album stats golden program evaluates
 * in shared engine」同一入口）解析成预期组件树且零求值错误。画廊程序不过服务端守卫直接进
 * OpenUiCardHost，DSL 写错只会在真机上显示 ✗/⚠ 而不会让测试红，故在此钉住。
 */
class OpenUiComponentGalleryV14Test {

    private val expectedNames = listOf(
        "v14 统计条",
        "v14 Callout 三态",
        "v14 Progress",
        "v14 柱图",
        "v14 相册统计卡",
    )

    private fun demo(name: String): OpenUiComponentDemo =
        openUiComponentDemosV14.single { candidate -> candidate.name == name }

    /** 走引擎求值：须 Rendered 且零错误（unknown-component / type-mismatch / missing-required 等皆记入 errors）。 */
    private suspend fun evaluate(program: String): OpenUiValue.ComponentVal {
        val result = OpenUiSession(program, tools = { _, _ -> OpenUiValue.Null }).prepare()
        assertTrue("引擎求值应成功：$result", result is OpenUiResult.Rendered)
        val rendered = result as OpenUiResult.Rendered
        assertTrue("样例不应有求值错误：${rendered.errors}", rendered.errors.isEmpty())
        return rendered.root
    }

    private fun arrayItems(value: OpenUiValue?): List<OpenUiValue> = (value as? OpenUiValue.Arr)?.v.orEmpty()

    private fun components(value: OpenUiValue?): List<OpenUiValue.ComponentVal> =
        arrayItems(value).filterIsInstance<OpenUiValue.ComponentVal>()

    private fun children(component: OpenUiValue.ComponentVal): List<OpenUiValue.ComponentVal> =
        components(component.props["children"])

    private fun types(nodes: List<OpenUiValue.ComponentVal>): List<String> =
        nodes.map { node -> node.type }

    private fun child(parent: OpenUiValue.ComponentVal, type: String): OpenUiValue.ComponentVal =
        children(parent).single { node -> node.type == type }

    private fun str(props: Map<String, OpenUiValue>, key: String): String? = (props[key] as? OpenUiValue.Str)?.v

    /** root Column 直下的一串 Card（多卡样例共用）。 */
    private suspend fun evaluateCards(program: String): List<OpenUiValue.ComponentVal> {
        val root = evaluate(program)
        assertEquals("Column", root.type)
        val cards = children(root)
        assertTrue("样例卡不应为空", cards.isNotEmpty())
        assertTrue("Column 子级应全为 Card：${types(cards)}", cards.all { card -> card.type == "Card" })
        return cards
    }

    @Test
    fun `v14 demos are exactly the five named samples in order`() {
        assertEquals(expectedNames, openUiComponentDemosV14.map { entry -> entry.name })
    }

    @Test
    fun `v14 demos sit at the top of the gallery with unique lazy keys`() {
        // LazyColumn 以 demo-<name> 为 key：重名即崩；v14 组须排首位（免滚动即可见）
        val firstGroup = openUiDemoGroups.first()
        assertEquals(expectedNames, firstGroup.demos.map { entry -> entry.name })
        val allNames = openUiDemoGroups.flatMap { group -> group.demos.map { entry -> entry.name } }
        assertEquals("画廊样例名须唯一", allNames.size, allNames.distinct().size)
    }

    @Test
    fun `stat bar demo evaluates into three cells four cells and a standalone item`() = runTest {
        val cards = evaluateCards(demo("v14 统计条").program)
        assertEquals(3, cards.size)
        val threeCells = child(cards[0], "StatRow")
        assertEquals(3, arrayItems(threeCells.props["items"]).size)
        val fourCells = child(cards[1], "StatRow")
        val values = arrayItems(fourCells.props["items"]).map { item -> (item as OpenUiValue.Obj).let { obj -> str(obj.v, "value") } }
        // 4 格行用 5 位数量级触发自动缩字（28sp 下超宽、20sp 下限内整字可读）；不得出现 1,234,567
        // 这类 20sp 仍放不下、真机截成「1,234…」的数值（v14 评审修复，真机截图实证）
        assertEquals(listOf("12,788", "3,456", "260", "564"), values)
        val standalone = child(cards[2], "StatItem")
        assertEquals("2,717", str(standalone.props, "value"))
    }

    @Test
    fun `callout demo evaluates into info warning neutral and danger text callouts`() = runTest {
        val cards = evaluateCards(demo("v14 Callout 三态").program)
        assertEquals(4, cards.size)
        val callouts = cards.take(3).map { card -> child(card, "Callout") }
        assertEquals(listOf("INFO", "WARNING", "NEUTRAL"), callouts.map { callout -> str(callout.props, "tone") })
        assertEquals(listOf("索引就绪", "索引未完成"), callouts.take(2).map { callout -> str(callout.props, "title") })
        assertNull("NEUTRAL 态不应带标题", callouts[2].props["title"])
        assertEquals("danger", str(child(cards[3], "TextCallout").props, "variant"))
    }

    @Test
    fun `progress demo evaluates into labelled rows and three progress values`() = runTest {
        val root = evaluate(demo("v14 Progress").program)
        assertEquals("Card", root.type)
        assertEquals(
            listOf("Row", "Progress", "Spacer", "Row", "Progress", "Spacer", "Progress"),
            types(children(root)),
        )
        val values = children(root).filter { node -> node.type == "Progress" }
            .map { progress -> (progress.props["value"] as OpenUiValue.Num).v }
        assertEquals(listOf(8.0, 66.0, 100.0), values)
    }

    @Test
    fun `bar chart demo evaluates into single series charts of eight and fourteen buckets`() = runTest {
        val cards = evaluateCards(demo("v14 柱图").program)
        assertEquals(2, cards.size)
        val buckets = cards.map { card -> arrayItems(child(card, "BarChart").props["buckets"]) }
        assertEquals(listOf(8, 14), buckets.map { bucket -> bucket.size })
        // 桶元素形状 {label, count}：写成 {label, value} 会被整桶剔除（size 0）
        val labels = buckets[1].map { bucket -> (bucket as OpenUiValue.Obj).let { obj -> str(obj.v, "label") } }
        assertEquals("14 桶标签应互不相同", labels.size, labels.distinct().size)
    }

    @Test
    fun `album stats demo is the shared golden program and evaluates cleanly`() = runTest {
        val entry = demo("v14 相册统计卡")
        assertEquals(OpenUiPromptAssets.GOLDEN_ALBUM_STATS, entry.program)
        val root = evaluate(entry.program)
        assertEquals(listOf("Card", "FollowupBar"), types(children(root)))
    }

    @Test
    fun `v14 demos pass protocol and layout gates`() {
        // 画廊程序同时是「模型该写成什么样」的参照：服务端守卫（协议 + 布局门禁）也应放行
        openUiComponentDemosV14.forEach { entry ->
            val protocolError = RenderOpenUiValidator.validateToError(entry.program)
            assertNull("协议校验应过：${entry.name}：$protocolError", protocolError)
            val layoutViolations = OpenUiLayoutValidator.validate(entry.program)
            assertTrue("布局门禁应过：${entry.name}：$layoutViolations", layoutViolations.isEmpty())
        }
    }
}
