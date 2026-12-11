package com.mamba.picme.server.agent

import com.mamba.picme.domain.chat.openui.OpenUiResult
import com.mamba.picme.domain.chat.openui.OpenUiSession
import com.mamba.picme.domain.chat.openui.OpenUiValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenUI prompt 资产守卫（2026-11-05 常量搬家：原工具描述守卫测试改名，
 * 断言改钉 [OpenUiPromptAssets] 新位置；工具行为钉已随 render_ui_openui 工具退役删除）：
 * 钉住 DSL_RULES 关键段字面量（与 RenderOpenUiValidator.lintComposition 阈值同源）+
 * GOLDEN 程序过协议/布局门禁。
 */
class OpenUiPromptAssetsTest {

    @Test
    fun `dsl rules pin display and button composition rules`() {
        // 构图规则描述字面量与 RenderOpenUiValidator.lintComposition 阈值同源
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("一屏 ≤4 个"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("一卡 Button ≤3 个"))
    }

    @Test
    fun `dsl rules keep raw string indentation bytes`() {
        // raw string 前导空白是字符串值一部分（曾被脚本 dedent 腐蚀）：
        // 5 空格前缀续行钉住，防 re-indent 回归
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("\n     如 Text(${'$'}selected)"))
    }

    @Test
    fun `dsl rules pin full library expansion sections`() {
        // 2026-10-25 官方全量补全（spec《openui-full-library-design》）：
        // 表单 name 键控写入约定 / 元素形状组件不独立使用 / Image photo·src 二缺一
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("name 键控"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("@Set(${'$'}<name>, 值)"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("仅作父组件数组元素的对象形状，不独立使用"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("photo 与 src 二缺一必给"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("选项 value 内禁止逗号"))
        // 新组件代表签名入规则（LLM 唯一可见的组件文档）
        listOf("Stack(", "Form(", "RadarChart(", "SnippetCardBlock(", "EditableTable(")
            .forEach { signature ->
                assertTrue("DSL_RULES 缺 $signature", OpenUiPromptAssets.DSL_RULES.contains(signature))
            }
    }

    @Test
    fun `dsl rules pin Html component signature`() {
        // 2026-11-01 review 🟡2：Html 是 turn-native 线 HTML 唯一通路，签名必须入规则——
        // 裸名单形态模型只能猜必填参数（猜错 missing-required 静默丢组件）
        assertTrue("DSL_RULES 缺 Html(", OpenUiPromptAssets.DSL_RULES.contains("Html(html*)"))
        assertTrue("DSL_RULES 缺 Html 清洗约束", OpenUiPromptAssets.DSL_RULES.contains("禁远程 <script src>"))
        // 规则 1 修订：位置参数按签名序 + 可选参数推荐命名实参（黄金示例同款写法）
        assertTrue("规则 1 应为命名实参口径", OpenUiPromptAssets.DSL_RULES.contains("命名实参"))
    }

    @Test
    fun `dsl rules tell the model to escape inner double quotes`() {
        // 2026-11-28 回复截断事故：模型给文案里的词语加裸半角引号——端侧有字面量边界矫正
        // 兜底（OpenUiStringRepair），源头仍要明示转义写法（LLM 唯一可见的字符串规则）
        assertTrue(
            "规则 1 应明示字符串内引号转义",
            OpenUiPromptAssets.DSL_RULES.contains("必须写成 \\\"（引用词语也可改用「」"),
        )
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("不要写裸引号——裸引号会把字符串从中间截断"))
    }

    @Test
    fun `dsl rules pin unified spacing scale and rhythm rules`() {
        // 2026-11-01 间距词汇统一批次：spacing/Spacer/Stack gap 同一官方七档刻度，
        // 各档 dp 语义与节奏规则（7.6）是 LLM 唯一可见的间距文档
        assertTrue(
            "签名应为统一七档刻度",
            OpenUiPromptAssets.DSL_RULES.contains("spacing∈none|xs|s|m|l|xl|2xl"),
        )
        assertTrue("DSL_RULES 缺 7.6 间距节奏规则", OpenUiPromptAssets.DSL_RULES.contains("7.6 间距与节奏规则"))
        assertTrue("7.6 缺 dp 语义表", OpenUiPromptAssets.DSL_RULES.contains("m=12（默认组件间距"))
        assertTrue("7.6 缺分区间隔规则", OpenUiPromptAssets.DSL_RULES.contains("分区间隔大于组内间隔"))
        assertTrue("Spacer 应扩 2xl", OpenUiPromptAssets.DSL_RULES.contains("size∈xs|s|m|l|xl|2xl"))
    }

    @Test
    fun `layout batch golden programs pass protocol and layout gates`() {
        listOf(
            OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM,
            OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
        ).forEach { golden ->
            assertNull("协议校验应过：$golden", RenderOpenUiValidator.validateToError(golden))
            assertTrue("布局门禁应过：$golden", OpenUiLayoutValidator.validate(golden).isEmpty())
            assertTrue("黄金程序不应被矫正改写", OpenUiLayoutNormalizer.normalize(golden) == golden)
        }
    }

    // 2026-11-29 卡精致化 v14（spec《2026-11-29-openui-card-refinement-design》§6/§7）：
    // 真机实证相册盘点卡被教成「文字报告」——数字重复、正文成主体、追问条挤在卡底。
    // 版式范式菜单须有相册统计/概览范式（标题行 + StatRow + Callout + 柱图，数字只说一遍）
    // 并同源内嵌黄金示例；后续选项段不再教「Card 内末尾」追问条，数据卡同样放卡外
    @Test
    fun `dsl rules teach album stats paradigm with followup bar outside the card`() {
        val rules = OpenUiPromptAssets.DSL_RULES
        // 范式条目紧跟「统计报告」之后（菜单顺序钉住，浏览/对比/时间轴范式不被挤前）
        val reportIndex = rules.indexOf("- 统计报告（月度/年度回顾）")
        val statsIndex = rules.indexOf("- 相册统计/概览（统计我的相册、相册盘点、空间去哪了、索引就绪度）")
        assertTrue("DSL_RULES 缺相册统计/概览范式条目", reportIndex >= 0 && statsIndex > reportIndex)
        assertTrue(statsIndex < rules.indexOf("- 相册分组浏览 / 看照片"))
        assertTrue("范式条目缺标题行写法", rules.contains("标题行（HEADLINE + 右侧 CAPTION）+ StatRow 关键数字"))
        assertTrue("范式条目缺数字只说一遍", rules.contains("数字只在组件里出现、同一组数字只说一遍"))
        assertTrue("范式条目缺追问条卡外", rules.contains("卡内正文至多一句；FollowupBar 放卡外。黄金示例："))
        // 黄金示例同源内嵌（改示例测试必红，防范式描述与示例脱节）
        assertTrue(
            "相册统计黄金示例应紧随范式条目内嵌",
            rules.contains("卡内正文至多一句；FollowupBar 放卡外。黄金示例：\n" + OpenUiPromptAssets.GOLDEN_ALBUM_STATS),
        )
        // 追问条位置：数据卡同样放卡外；旧「Card 内末尾」口径不得残留
        assertTrue(
            "后续选项段应教数据卡追问条放卡外",
            rules.contains("数据卡同样放卡外：root = Column([Card([...]), FollowupBar([...])])，FollowupBar 不进 Card"),
        )
        assertTrue(!rules.contains("Card 内末尾"))
    }

    // Task 8b（2026-11-29）：范式条目的柱图口径须写明数据来源——真机实证模型会照黄金示例的
    // 字面 buckets 编造一组「按月新增」分布数字；柱图只许绑定 #histogram 等查询句柄的真实数据
    @Test
    fun `album stats paradigm ties the bar chart to real histogram data`() {
        val rules = OpenUiPromptAssets.DSL_RULES
        val statsIndex = rules.indexOf("- 相册统计/概览（")
        val bulletEnd = rules.indexOf("黄金示例：", statsIndex)
        assertTrue("DSL_RULES 缺相册统计/概览范式条目", statsIndex >= 0 && bulletEnd > statsIndex)
        val bullet = rules.substring(statsIndex, bulletEnd)
        assertTrue("范式条目应注明柱图数据取自 #histogram 查询句柄", bullet.contains("#histogram"))
        assertTrue("范式条目应禁止编造分布数字", bullet.contains("禁止编造分布数字"))
        assertTrue("范式条目应写明没有数据就不放柱图", bullet.contains("没有该数据就不放柱图"))
        assertTrue("旧口径「有月度/年度分布时」不得残留", !bullet.contains("（有月度/年度分布时）"))
    }

    // v14 评审修复 F（2026-11-29）：范式条目原漏掉黄金示例里的「索引就绪度」小节，且柱图括注插在
    // 「+ Callout 结论/下一步 +」之后把 A + B + C 链拆断；改为与黄金示例同序——标题行 + StatRow +
    // （有就绪度/占比类数据时）SUBHEAD 小节 + 每项标签行/进度 + Callout；柱图后置为「有真实分布数据再加」
    @Test
    fun `album stats paradigm lists the readiness section and keeps the chain`() {
        val rules = OpenUiPromptAssets.DSL_RULES
        val statsIndex = rules.indexOf("- 相册统计/概览（")
        val bulletEnd = rules.indexOf("黄金示例：", statsIndex)
        assertTrue("DSL_RULES 缺相册统计/概览范式条目", statsIndex >= 0 && bulletEnd > statsIndex)
        val bullet = rules.substring(statsIndex, bulletEnd)
        // 与黄金示例同序：StatRow 之后是（有就绪度/占比类数据时的）SUBHEAD 小节，再是每项写法与 Callout
        // （raw string 5 空格续行一并钉住：链不得再被括注拆断）
        assertTrue(
            "范式条目应有就绪度/占比类数据的 SUBHEAD 小节（紧跟 StatRow）",
            bullet.contains("+ StatRow 关键数字 +\n     （有就绪度/占比类数据时）SUBHEAD 小节 + 每项"),
        )
        assertTrue(
            "范式条目应给出每项「标签行 + Progress」写法并直连 Callout",
            bullet.contains(
                "「Row([Text(项目), Text(数值)], weights = [1, 0]) + Progress(百分比)」+\n" +
                    "     Callout 结论/下一步；有 #histogram 等真实分布数据时再加一张单系列柱图",
            ),
        )
        assertTrue("数字不在 Markdown 正文里复述", bullet.contains("不在 Markdown 正文里复述"))
        // 旧括注（`**数据**时` 起头、插在 + Callout 之后拆断链）不得残留
        assertTrue("旧括注「有…**数据**时」不得残留", !bullet.contains("**数据**时"))
        assertTrue("旧「）单系列柱图；」收尾不得残留", !bullet.contains("）单系列柱图；"))
    }

    // v14 评审修复 E（2026-11-29）：prompt 曾自相矛盾——黄金示例用 Text("索引就绪度", "SUBHEAD") 作分区标题（渲染器只把
    // SUBHEAD 字阶的 Text / 图表 / Table 当分区起头，CardHeader 不是、吃不到 ≥16dp 分区间距），而通用布局食谱仍教
    // 「页内分区标题 → CardHeader」、7.6 ③ 的「渲染器对分区起头自动 ≥16dp」又不点名组件
    @Test
    fun `layout recipe teaches SUBHEAD Text as the in card section title`() {
        val rules = OpenUiPromptAssets.DSL_RULES
        assertTrue(
            "食谱应教页内分区标题用 SUBHEAD Text",
            rules.contains("- 页内分区标题 → Text(\"分区标题\", \"SUBHEAD\")（分区起头自动 ≥16dp，无需 Spacer）；"),
        )
        assertTrue(
            "食谱应把 CardHeader 留给带尾部动作位的分组标题",
            rules.contains("CardHeader 留给带尾部动作位的分组标题（如「查看全部」）"),
        )
        assertTrue("旧口径「页内分区标题 → CardHeader」不得残留", !rules.contains("页内分区标题 → CardHeader"))
        assertTrue("旧写法 CardHeader(\"分区标题\", \"可选副题\") 不得残留", !rules.contains("CardHeader(\"分区标题\", \"可选副题\")"))
        // 7.6 ③：「分区起头自动 ≥16dp」须点名真正算分区起头的组件，不再让模型以为 CardHeader 也算
        assertTrue(
            "7.6 ③ 应点名分区起头 = SUBHEAD 字阶的 Text / 图表 / Table",
            rules.contains("渲染器对分区起头（SUBHEAD 字阶的 Text / 图表 / Table）自动 ≥16dp，无需手动加 Spacer"),
        )
        assertTrue("7.6 ③ 旧的无组件口径不得残留", !rules.contains("渲染器对分区起头自动 ≥16dp"))
    }

    @Test
    fun `album stats golden program passes protocol and layout gates`() {
        val golden = OpenUiPromptAssets.GOLDEN_ALBUM_STATS
        assertNull("协议校验应过：$golden", RenderOpenUiValidator.validateToError(golden))
        assertTrue("布局门禁应过：$golden", OpenUiLayoutValidator.validate(golden).isEmpty())
        assertTrue("黄金程序不应被矫正改写", OpenUiLayoutNormalizer.normalize(golden) == golden)
        // 终结链路同口径（ensureValidProgram / ProgramGuard）+ 构图 lint（DISPLAY/Button 计数、
        // CardHeader actionLabel 配对）零警告
        assertNull(RenderOpenUiValidator.validateProgramToError(golden))
        assertTrue("构图 lint 应无警告：${RenderOpenUiValidator.lintComposition(golden)}", RenderOpenUiValidator.lintComposition(golden).isEmpty())
    }

    @Test
    fun `album stats golden program evaluates in shared engine`() {
        // 端上真实渲染走 shared OpenUiSession 求值——黄金示例须被引擎解析成
        // Column([Card(…), FollowupBar(3×Button)]) 且零求值错误。BarChart.buckets 元素形状是
        // {label, count}：写成 {label, value} 会被 OBJECT_ARRAY 校验整桶剔除（柱图空白），而
        // 服务端正则级校验不拦——只有真解析器拦得住，故在此钉住
        val result = runBlocking {
            OpenUiSession(
                OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
                tools = { _, _ -> OpenUiValue.Null },
            ).prepare()
        }
        assertTrue("引擎求值应成功：$result", result is OpenUiResult.Rendered)
        val rendered = result as OpenUiResult.Rendered
        assertTrue("黄金示例不应有求值错误：${rendered.errors}", rendered.errors.isEmpty())
        val root = rendered.root
        assertEquals("Column", root.type)
        val children = (root.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals(2, children.size)
        val card = children[0] as? OpenUiValue.ComponentVal
        assertEquals("Card", card?.type)
        val cardChildren = (card?.props?.get("children") as? OpenUiValue.Arr)?.v.orEmpty()
            .filterIsInstance<OpenUiValue.ComponentVal>()
        // 卡内顺序：标题行 → StatRow → 分区标题 → 标签行/进度 ×2 → Callout → 柱图（追问条不在卡内）。
        // 分区标题是 Text SUBHEAD 而非 CardHeader（spec §6 pattern）：CardHeader 不被端侧当作分区起点，
        // 吃不到 Android/iOS 的分区间距（Task 8b 修正）
        assertEquals(
            listOf("Row", "StatRow", "Text", "Row", "Progress", "Row", "Progress", "Callout", "BarChart"),
            cardChildren.map { component -> component.type },
        )
        assertEquals("分区标题应为 SUBHEAD 字阶", "SUBHEAD", (cardChildren[2].props["role"] as? OpenUiValue.Str)?.v)
        val statItems = (cardChildren.single { component -> component.type == "StatRow" }
            .props["items"] as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals(3, statItems.size)
        val buckets = (cardChildren.single { component -> component.type == "BarChart" }
            .props["buckets"] as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals("柱图 6 桶应全部存活（元素形状 {label, count}）", 6, buckets.size)
        // FollowupBar 在 Card 外（root Column 第二子级），每项挂 @ToAssistant
        val followupBar = children[1] as? OpenUiValue.ComponentVal
        assertEquals("FollowupBar", followupBar?.type)
        val items = (followupBar?.props?.get("items") as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals(3, items.size)
        items.forEach { item ->
            val button = item as? OpenUiValue.ComponentVal
            assertEquals("Button", button?.type)
            assertTrue("每个选项必须挂 @ToAssistant 动作", button?.props?.containsKey("action") == true)
        }
    }

    @Test
    fun `group photo golden program evaluates the complete native card`() {
        val golden = OpenUiPromptAssets.GOLDEN_GROUP_PHOTO_PROGRAM
        assertTrue("合影卡黄金示例应进入提示资产", OpenUiPromptAssets.DSL_RULES.contains(golden))
        assertNull("协议校验应过：$golden", RenderOpenUiValidator.validateToError(golden))
        assertTrue("布局门禁应过：$golden", OpenUiLayoutValidator.validate(golden).isEmpty())
        assertTrue("黄金程序不应被矫正改写", OpenUiLayoutNormalizer.normalize(golden) == golden)

        val photoRefs = OpenUiValue.Arr(
            List(12) { index ->
                OpenUiValue.Obj(
                    mapOf(
                        "id" to OpenUiValue.Num(index.toDouble()),
                        "date" to OpenUiValue.Str("2026-02-01"),
                    ),
                )
            },
        )
        val result = runBlocking {
            OpenUiSession(golden, tools = { _, _ -> photoRefs }).prepare()
        }
        assertTrue("引擎求值应成功：$result", result is OpenUiResult.Rendered)
        val root = (result as OpenUiResult.Rendered).root
        assertEquals("Card", root.type)
        val children = (root.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            .filterIsInstance<OpenUiValue.ComponentVal>()
        assertEquals(listOf("Row", "Text", "PhotoGrid"), children.map { it.type })
        val titleRow = (children[0].props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            .filterIsInstance<OpenUiValue.ComponentVal>()
        assertEquals(listOf("Text", "Text"), titleRow.map { it.type })
        assertEquals("郭帅 & 大宝 合影", (titleRow[0].props["text"] as? OpenUiValue.Str)?.v)
        assertEquals("12 张", (titleRow[1].props["text"] as? OpenUiValue.Str)?.v)
        assertEquals("按时间倒序 · 2024.02 → 2026.02", (children[1].props["text"] as? OpenUiValue.Str)?.v)
    }

    @Test
    fun `follow-up rules teach followup bar semantics`() {
        // 2026-11-28 FollowupBar 重设计：后续选项段是 LLM 唯一可见的 follow-up 规则文档
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("后续选项"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("FollowupBar([Button(选项标签, @ToAssistant(选项全文))"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("≤3 项"))
        // 标签上限是显示宽度（CJK 计 2、拉丁计 1）而非字符数——ReplyLanguage 强制非中文用户
        // 标签写本地语言，按字数拒会错杀正常英文标签（2026-11-28 终审 Important）
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("宽度 ≤12 个汉字位"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("拉丁字母约 24 字符"))
        assertTrue(!OpenUiPromptAssets.DSL_RULES.contains("标签 ≤12 字"))
        // 旧形态不再被引导（标签 ≤8 字 / Buttons([...]) 防回潮——旧约束曾致规则段与合同段矛盾）
        assertTrue(!OpenUiPromptAssets.DSL_RULES.contains("variant = \"tertiary\""))
        assertTrue(!OpenUiPromptAssets.DSL_RULES.contains("标签 ≤8 字"))
        assertTrue(!OpenUiPromptAssets.DSL_RULES.contains("Buttons([...])"))
        // 黄金示例内嵌进规则正文（同源钉住）
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains(OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM))
        // 签名清单含 FollowupBar
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("FollowupBar(items*=[Button...])"))
    }

    @Test
    fun `follow-up golden program evaluates in shared engine`() {
        // 端上真实渲染走 shared OpenUiSession 求值——黄金示例除服务端结构校验外，
        // 必须被引擎解析成 Column([Markdown, FollowupBar(3×Button)]) 组件树（防 DSL 写法
        // 过得了正则级校验、过不了真解析器的脱节；管理后台组件树预览同路径）
        val result = runBlocking {
            OpenUiSession(
                OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM,
                tools = { _, _ -> OpenUiValue.Null },
            ).prepare()
        }
        assertTrue("引擎求值应成功：$result", result is OpenUiResult.Rendered)
        val root = (result as OpenUiResult.Rendered).root
        assertEquals("Column", root.type)
        val children = (root.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals(2, children.size)
        val followupBar = children[1] as? OpenUiValue.ComponentVal
        assertEquals("FollowupBar", followupBar?.type)
        val items = (followupBar?.props?.get("items") as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals(3, items.size)
        items.forEach { item ->
            val button = item as? OpenUiValue.ComponentVal
            assertEquals("Button", button?.type)
            assertTrue("每个选项必须挂 @ToAssistant 动作", button?.props?.containsKey("action") == true)
        }
    }

    // v14 评审修复（2026-11-29）→ v16「克制的深色」（2026-11-30）：规则 3 的皮肤描述须与端侧皮肤一致
    // （Progress 4dp / StatRow 28sp + 11sp 标签 / Markdown 卡内 14sp / CAPTION 卡内 12sp 次级色 / Tag tone 淡底）；
    // 规则 3 是 LLM 唯一可见的组件文档；签名逐字不动。
    @Test
    fun `rule 3 describes v16 skins and keeps every signature verbatim`() {
        val rules = OpenUiPromptAssets.DSL_RULES
        val rule3 = rules.substring(rules.indexOf("3. 可用组件签名"), rules.indexOf("4. 数据禁令"))
        assertTrue("规则 3 段应存在", rule3.isNotEmpty())
        // Progress：4dp 轨道（v16，原 v14 6dp）
        assertTrue("规则 3 残留 v14「6dp 圆角轨道」", !rule3.contains("6dp 圆角轨道"))
        assertTrue("Progress 应写 4dp 圆角轨道 + 主色填充", rule3.contains("Progress(value*)：通用进度条——4dp 圆角轨道 + 主色填充"))
        // StatRow：28sp 数字 + 格间细分隔线 + 次级色标签（原「每项 DISPLAY 大数字 + CAPTION 弱色标签」）
        assertTrue("规则 3 残留 v13「每项 DISPLAY 大数字 + CAPTION 弱色标签」", !rule3.contains("每项 DISPLAY 大数字 + CAPTION 弱色标签"))
        assertTrue("StatRow 应写 28sp 数字", rule3.contains("每项 28sp 粗体等宽数字"))
        assertTrue("StatRow 应写格间细分隔线", rule3.contains("格间细分隔线"))
        assertTrue("StatRow 应写次级色标签", rule3.contains("11sp 次级色标签"))
        assertTrue("StatItem 应注明与 StatRow 同款单元皮肤", rule3.contains("StatItem 同款单元皮肤"))
        // Card：surfaceContainer 卡底
        assertTrue("Card 应写明 surfaceContainer 卡底", rule3.contains("卡底 surfaceContainer"))
        // 单系列柱图：主色柱、无柱道
        assertTrue("单系列柱图应写明主色柱、无柱道", rule3.contains("单系列形态：主色柱、无柱道"))
        // Callout：左侧语义色竖导轨提示块
        val callout = rule3.substring(rule3.indexOf("Callout(text*"), rule3.indexOf("（默认 INFO）；"))
        assertTrue("Callout 应写明左导轨提示块", callout.contains("结论/告警高亮块（左侧语义色竖导轨提示块）"))
        // 卡内正文 14sp（= BODY）、说明文字 12sp 次级色（v16 七级归一）；Tag tone 淡底
        assertTrue("Markdown 应写明卡内正文 14sp", rule3.contains("卡内正文 14sp"))
        assertTrue("CAPTION 应写明卡内 12sp 次级色", rule3.contains("CAPTION 是说明文字，卡内 12sp 次级色"))
        assertTrue("Tag tone 应写状态色淡底", rule3.contains("tone 是状态 chip 档：状态色淡底+同色文字"))
        // 当前公开签名（无行为可选 prop 不再公开）
        listOf(
            "Progress(value*)",
            "StatRow(items*=[{value*, label?}])",
            "Callout(text*, title?, tone?)",
            "BarChart(title?, buckets?, selected?, labels?, series?, variant?)",
            "Card(children*, spacing?, title?, align?)",
            "Markdown(text*) / MarkDownRenderer(textMarkdown*)",
        ).forEach { signature ->
            assertTrue("规则 3 签名不得改动：$signature", rule3.contains(signature))
        }
        // P2 语言面（ProgressRow / Callout 动作属性）不提前进规则
        assertTrue("P2 ProgressRow 不得提前进 DSL 规则", !rules.contains("ProgressRow"))
        assertTrue("Callout 描述不得提前写动作属性", !callout.contains("动作") && !callout.contains("action"))
    }

    // v14 评审修复（2026-11-29）：「在 root 树末尾追加 FollowupBar」有歧义——「树末尾」不等于 root Column 的
    // 最后一个子级，模型可能把它塞进 Card 内末尾（Task 9 矫正规则 N7 刚把这种形态上提）
    @Test
    fun `follow-up placement pins followup bar as the last child of the root column`() {
        val rules = OpenUiPromptAssets.DSL_RULES
        assertTrue("旧歧义措辞「在 root 树」不得残留", !rules.contains("在 root 树"))
        // 跨行写法一并钉住（raw string 5 空格续行）：「最后一个子级」与「追加 FollowupBar(…)」须是同一句
        assertTrue(
            "后续选项段应写明「作为 root Column 的最后一个子级追加 FollowupBar」",
            rules.contains("作为 root Column 的最后一个子级\n     追加 FollowupBar([Button(选项标签, @ToAssistant(选项全文)), ...])，≤3 项"),
        )
    }
}
