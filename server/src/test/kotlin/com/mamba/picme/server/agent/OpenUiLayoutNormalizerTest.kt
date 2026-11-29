package com.mamba.picme.server.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiLayoutNormalizerTest {

    // N1：图文 Row 缺 weights → 按图位补 [1,2] / [2,1]
    @Test
    fun `n1 adds weights to bare image-text row`() {
        val program = "root = Card([Row([Image(photos[0].id), Text(\"说明\")])])"
        val normalized = OpenUiLayoutNormalizer.normalize(program)
        assertEquals(
            "root = Card([Row([Image(photos[0].id), Text(\"说明\")], weights = [1, 2])])",
            normalized,
        )
    }

    @Test
    fun `n1 reversed order gets flipped weights`() {
        val program = "root = Card([Row([Text(\"说明\"), Image(photos[0].id)])])"
        assertEquals(
            "root = Card([Row([Text(\"说明\"), Image(photos[0].id)], weights = [2, 1])])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n1 skips row with weights or pure image row`() {
        val hasWeights = "root = Card([Row([Image(photos[0].id), Text(\"a\")], weights = [1, 3])])"
        assertEquals(hasWeights, OpenUiLayoutNormalizer.normalize(hasWeights))
        val pureImages = "root = Card([Row([Image(photos[0].id), Image(photos[1].id)])])"
        assertEquals(pureImages, OpenUiLayoutNormalizer.normalize(pureImages))
    }

    // N3：单子裸容器解包（有命名实参不解包）
    @Test
    fun `n3 unwraps single-child bare container`() {
        val program = "root = Card([Column([Text(\"hi\")])])"
        assertEquals("root = Card([Text(\"hi\")])", OpenUiLayoutNormalizer.normalize(program))
    }

    @Test
    fun `n3 keeps container with named args`() {
        val program = "root = Card([Column([Text(\"hi\")], align = \"center\")])"
        assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
    }

    // N4：Row 直接子级 Column 含 DISPLAY 未居中 → 补 align
    @Test
    fun `n4 centers stat column`() {
        val program = "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")]), Column([Text(\"771\", \"DISPLAY\")], align = \"center\")])])"
        assertEquals(
            "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")], align = \"center\"), " +
                "Column([Text(\"771\", \"DISPLAY\")], align = \"center\")])])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    // 评审 I-1：args 尾随逗号形态下追加命名实参不得产出双逗号——客户端 parseCall
    // 本可容忍尾随逗号，双逗号会让 parsePrefix 抛异常 → 整卡致命降级 fallback
    @Test
    fun `n1 tolerates trailing comma after children array`() {
        val trailing = "root = Card([Row([Image(photos[0].id), Text(\"说明\")],)])"
        assertEquals(
            "root = Card([Row([Image(photos[0].id), Text(\"说明\")], weights = [1, 2])])",
            OpenUiLayoutNormalizer.normalize(trailing),
        )
        // 数组内尾随逗号（客户端本就容忍的形态）同样不得被改写出双逗号
        val insideArray = "root = Card([Row([Image(photos[0].id), Text(\"说明\"),])])"
        assertEquals(
            "root = Card([Row([Image(photos[0].id), Text(\"说明\"),], weights = [1, 2])])",
            OpenUiLayoutNormalizer.normalize(insideArray),
        )
    }

    @Test
    fun `n4 tolerates trailing comma in column args`() {
        val program = "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")],), Text(\"x\")])])"
        assertEquals(
            "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")], align = \"center\"), Text(\"x\")])])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    // N2：连续 Spacer 合并取最大档；纵向流 xs/xl 降档
    @Test
    fun `n2 merges consecutive spacers keeping max size`() {
        val program = "root = Card([Text(\"a\"), Spacer(\"s\"), Spacer(\"l\"), Text(\"b\")])"
        assertEquals(
            "root = Card([Text(\"a\"), Spacer(\"l\"), Text(\"b\")])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n2 downgrades xs and xl in vertical flow`() {
        val program = "root = Card([Text(\"a\"), Spacer(\"xs\"), Text(\"b\")])"
        assertEquals(
            "root = Card([Text(\"a\"), Spacer(\"s\"), Text(\"b\")])",
            OpenUiLayoutNormalizer.normalize(program),
        )
        val xl = "root = Card([Text(\"a\"), Spacer(\"xl\"), Text(\"b\")])"
        assertEquals(
            "root = Card([Text(\"a\"), Spacer(\"l\"), Text(\"b\")])",
            OpenUiLayoutNormalizer.normalize(xl),
        )
    }

    // 2026-11-01 间距词汇统一批次：Spacer 扩 2xl 档——降档映射改显式表（旧
    // replace("xl","l") 会把 "2xl" 腐蚀成非法 "2l"），纵向流 2xl→l、横向 Row 不降
    @Test
    fun `n2 downgrades 2xl in vertical flow but keeps it in row`() {
        val vertical = "root = Card([Text(\"a\"), Spacer(\"2xl\"), Text(\"b\")])"
        assertEquals(
            "root = Card([Text(\"a\"), Spacer(\"l\"), Text(\"b\")])",
            OpenUiLayoutNormalizer.normalize(vertical),
        )
        val merged = "root = Card([Column([Spacer(\"m\"), Spacer(\"2xl\")])])"
        val once = OpenUiLayoutNormalizer.normalize(merged)
        assertEquals("root = Card([Column([Spacer(\"l\")])])", once)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
        val row = "root = Card([Row([Spacer(\"m\"), Spacer(\"2xl\")])])"
        assertEquals(
            "root = Card([Row([Spacer(\"2xl\")])])",
            OpenUiLayoutNormalizer.normalize(row),
        )
    }

    // 评审修 1：N3 裸判定不得被子项改写注入的命名实参遮蔽——唯一子 Row 被 N1 补
    // weights 后，自身全裸的父容器仍须解包
    @Test
    fun `n3 unwraps bare container even when only child gained weights`() {
        val program = "root = Card([Column([Row([Image(photos[0].id), Text(\"a\")])])])"
        val once = OpenUiLayoutNormalizer.normalize(program)
        assertEquals(
            "root = Card([Row([Image(photos[0].id), Text(\"a\")], weights = [1, 2])])",
            once,
        )
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
    }

    // 评审修 2 反例 A：N2 合并腾空后的单 Spacer 容器不再二跳解包（幂等）
    @Test
    fun `container holding single merged spacer stays put`() {
        val program = "root = Card([Row([Spacer(\"s\"), Spacer(\"l\")])])"
        val once = OpenUiLayoutNormalizer.normalize(program)
        assertEquals("root = Card([Row([Spacer(\"l\")])])", once)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
    }

    // 评审修 2 反例 B：merge 取最大档产出的字面量在纵向流同样降档（xl 不残留）
    @Test
    fun `merged spacer downgrades max size in vertical flow`() {
        val program = "root = Card([Column([Spacer(\"s\"), Spacer(\"xl\")])])"
        val once = OpenUiLayoutNormalizer.normalize(program)
        assertEquals("root = Card([Column([Spacer(\"l\")])])", once)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
    }

    // 评审修 3：唯一子为非组件调用（@动作）不解包——回退拼接会剥掉 @ 前缀，
    // 产出白名单外裸调用
    @Test
    fun `n3 keeps container whose only child is a non-component call`() {
        val program = "root = Card([Column([@ToAssistant(\"hi\")])])"
        assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
    }

    // 不动点 + 幂等 + 安全
    @Test
    fun `golden programs pass through unchanged`() {
        listOf(
            OpenUiPromptAssets.GOLDEN_STATS_PROGRAM,
            // 三图 Row = N1 多图跳过的教学示例
            OpenUiPromptAssets.GOLDEN_MIXED_PROGRAM,
            OpenUiPromptAssets.GOLDEN_LAYOUT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_STAT_TILE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_CLASSIC_PROGRAM,
            // 布局可控性批次两黄金（Task 14 I-1 补钉）
            OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            // 卡精致化 v14 相册统计卡（2026-11-29：标题行 weights=[1,0] 两行 + 卡外 FollowupBar 均为不动点）
            OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
        ).forEach { golden ->
            assertEquals(golden, golden, OpenUiLayoutNormalizer.normalize(golden))
        }
    }

    @Test
    fun `normalize is idempotent and safe on garbage`() {
        val program = "root = Card([Row([Image(photos[0].id), Text(\"x\")]), Column([Text(\"y\")])])"
        val once = OpenUiLayoutNormalizer.normalize(program)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
        assertEquals("截断", OpenUiLayoutNormalizer.normalize("截断"))
    }

    // N5（2026-11-01 故宫卡事故）：deepseek-v4-flash 在 turn-native 线生成完程序后，
    // 把其 DSML 工具调用收尾标记吐在响应尾部（全角｜，实为模型侧污染；偶发，
    // 同日相册卡干净）——归一化尾部剥离，两条通路（ensureValidProgram /
    // ProgramGuard）共用本漏斗
    @Test
    fun `n5 strips trailing dsml boundary tags`() {
        val program = "// summary: 故宫一日游\n" +
            "root = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\")])" +
            "\n</｜｜DSML｜｜ parameter>\n</｜｜DSML｜｜ invoke>\n</｜｜DSML｜｜ calls>"
        assertEquals(
            "// summary: 故宫一日游\nroot = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\")])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n5 strip is idempotent and leaves clean program untouched`() {
        val clean = "root = Card([Text(\"hi\")])"
        assertEquals(clean, OpenUiLayoutNormalizer.normalize(clean))
        val once = OpenUiLayoutNormalizer.normalize(clean + "\n</｜｜DSML｜｜ calls>")
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
    }

    /** 生产原文回归夹具：2026-11-01 21:31 故宫卡（session cc2928c6）逐字载荷。 */
    @Test
    fun `n5 cleans the real gugong card payload from production`() {
        val leaked = "// summary: 故宫一日行程卡片，含时间轴、预约须知与关键提示" + "\n" +
            "root = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\"), Text(\"中轴线 + 东西六宫 · 约 4–5 小时 · 全程步行 8–10 公里\", \"CAPTION\"), Spacer(\"s\"), Callout(\"故宫周一闭馆（法定节假日除外），且需提前 7 天实名预约，旺季当天基本无票——今晚先确认明天不是周一并查余票。\", \"出发前必确认\", \"WARNING\"), Spacer(\"s\"), CardHeader(\"推荐路线\", subtitle = \"午门进 · 神武门出 · 单向游览\"), Timeline([{title: \"午门安检排队\", subtitle: \"8:30 开门，旺季建议 7:40 到，带身份证原件\", time: \"08:00\"}, {title: \"午门 → 三大殿 → 乾清宫\", subtitle: \"太和门、太和殿、中和殿、保和殿，上午顺光适合拍照\", time: \"08:30–10:00\"}, {title: \"东六宫 · 钟表馆珍宝馆\", subtitle: \"两馆各需另购 10 元门票，馆内禁闪光灯\", time: \"10:00–11:30\"}, {title: \"御花园休息 · 午餐\", subtitle: \"冰窖餐厅或自带简餐，园内餐饮偏贵且排队\", time: \"11:30–12:30\"}, {title: \"西六宫 · 慈宁宫雕塑馆\", subtitle: \"储秀宫、翊坤宫，人相对少，适合细看\", time: \"12:30–14:00\"}, {title: \"神武门出 · 登景山\", subtitle: \"对面景山万春亭俯瞰故宫全景，门票 2 元，日落最佳\", time: \"14:00–15:00\"}])])" + "\n" +
            "</｜｜DSML｜｜ parameter>" + "\n" +
            "</｜｜DSML｜｜ invoke>" + "\n" +
            "</｜｜DSML｜｜ calls>"
        val cleaned = OpenUiLayoutNormalizer.normalize(leaked)
        assertFalse(cleaned.contains("DSML"))
        assertEquals(
            "// summary: 故宫一日行程卡片，含时间轴、预约须知与关键提示\n" +
                "root = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\"), Text(\"中轴线 + 东西六宫 · 约 4–5 小时 · 全程步行 8–10 公里\", \"CAPTION\"), Spacer(\"s\"), Callout(\"故宫周一闭馆（法定节假日除外），且需提前 7 天实名预约，旺季当天基本无票——今晚先确认明天不是周一并查余票。\", \"出发前必确认\", \"WARNING\"), Spacer(\"s\"), CardHeader(\"推荐路线\", subtitle = \"午门进 · 神武门出 · 单向游览\"), Timeline([{title: \"午门安检排队\", subtitle: \"8:30 开门，旺季建议 7:40 到，带身份证原件\", time: \"08:00\"}, {title: \"午门 → 三大殿 → 乾清宫\", subtitle: \"太和门、太和殿、中和殿、保和殿，上午顺光适合拍照\", time: \"08:30–10:00\"}, {title: \"东六宫 · 钟表馆珍宝馆\", subtitle: \"两馆各需另购 10 元门票，馆内禁闪光灯\", time: \"10:00–11:30\"}, {title: \"御花园休息 · 午餐\", subtitle: \"冰窖餐厅或自带简餐，园内餐饮偏贵且排队\", time: \"11:30–12:30\"}, {title: \"西六宫 · 慈宁宫雕塑馆\", subtitle: \"储秀宫、翊坤宫，人相对少，适合细看\", time: \"12:30–14:00\"}, {title: \"神武门出 · 登景山\", subtitle: \"对面景山万春亭俯瞰故宫全景，门票 2 元，日落最佳\", time: \"14:00–15:00\"}])])",
            cleaned,
        )
    }

    // N6：字符串字面量内裸双引号转义（2026-11-28 回复截断事故）——模型给词语加裸半角引号，
    // 端侧严格词法在首个内引号处闭合字面量、回复只剩开头；ensureValidProgram / ProgramGuard
    // 两条通路共用本漏斗，落库前把内引号转义（矫正本体 OpenUiStringRepair 的用例在 shared）
    @Test
    fun `n6 escapes bare inner quotes before validation`() {
        val program = "root = Column([Markdown(\"先说结论：**现在还挑不出\"模糊\"或\"重复\"的照片**，没有\"截图\"\"文档\"这类标签可筛。\"), " +
            "FollowupBar([Button(\"怎么启动扫描\", @ToAssistant(\"怎么启动相册扫描\"))])])"
        assertEquals(
            "root = Column([Markdown(\"先说结论：**现在还挑不出\\\"模糊\\\"或\\\"重复\\\"的照片**，没有\\\"截图\\\"\\\"文档\\\"这类标签可筛。\"), " +
                "FollowupBar([Button(\"怎么启动扫描\", @ToAssistant(\"怎么启动相册扫描\"))])])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n6 leaves escaped literals byte-identical and is idempotent`() {
        val clean = "root = Text(\"say \\\"x\\\" and “y”\")"
        assertEquals(clean, OpenUiLayoutNormalizer.normalize(clean))
        val once = OpenUiLayoutNormalizer.normalize("root = Text(\"a \"b\" c\")")
        assertEquals("root = Text(\"a \\\"b\\\" c\")", once)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
    }

    @Test
    fun `n6 lets the layout gate see the real structure behind odd inner quotes`() {
        // 内引号为奇数个时奇偶扫描错位、调用树扫不出（门禁静默放行）；矫正先行后 R2 照常命中
        val program = "root = Card([Text(\"a \"b\"), StatRow([{value: \"1\"}]), StatRow([{value: \"2\"}])])"
        val error = RenderOpenUiValidator.validateProgramToError(program)
        assertNotNull("奇偶错位曾让布局门禁静默放行", error)
        assertTrue(error!!.contains("StatRow"))
    }

    @Test
    fun `normalize survives huge Html literal args`() {
        // 2026-11-04 SOE 回归：Html 节点 args = 整页 HTML，旧 stripStrings 的
        // 交替-星号字面量正则逐字符递归必爆栈；改 OpenUiStringScan 字符扫描后幂等放行
        val body = buildString {
            append("<html><body>")
            var i = 0
            while (length < 60_000) {
                append("<div class=\\\"r\\\" data-i=\\\"").append(i % 10).append("\\\">x</div>")
                i++
            }
            append("</body></html>")
        }
        val program = "// summary: 演示\nroot = Html(\"$body\")"
        assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
    }

    // N7（2026-11-29 卡精致化 v14，spec §7）：FollowupBar 不得是 Card 的直接子级——根语句层机械
    // 上提：根自身是 Card → 整句包 Column([Card([...]), FollowupBar([...])])；根已是 Column → 追问条
    // 插到该 Card 之后；追问条原文逐字保留、只带走一个分隔逗号，其余字符不动
    @Test
    fun `n7 lifts followup bar out of a card root`() {
        val program = "root = Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])"
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\")]), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n7 moves followup bar after its card inside a column root`() {
        val program = "root = Column([Card([StatRow([{value: \"7\", label: \"照片\"}]), " +
            "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])]), Text(\"尾注\", \"CAPTION\")])"
        assertEquals(
            "root = Column([Card([StatRow([{value: \"7\", label: \"照片\"}])]), " +
                "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))]), Text(\"尾注\", \"CAPTION\")])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n7 lifts one bar per card keeping card order`() {
        // 两张卡各带一条：各提各的、紧跟各自的卡；第二张卡的追问条居首（吃其后逗号）
        val program = "root = Column([" +
            "Card([Text(\"甲\", \"BODY\"), FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))])]), " +
            "Card([FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))]), Text(\"乙\", \"BODY\")]), " +
            "Text(\"尾注\", \"CAPTION\")])"
        assertEquals(
            "root = Column([" +
                "Card([Text(\"甲\", \"BODY\")]), FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))]), " +
                "Card([Text(\"乙\", \"BODY\")]), FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))]), " +
                "Text(\"尾注\", \"CAPTION\")])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n7 lifts every bar of a card in order without double commas`() {
        // 首尾各一条：居首吃其后逗号、居末吃其前逗号；中间子级逐字保留
        val bothEnds = "root = Card([FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))]), Text(\"结论\", \"BODY\"), " +
            "FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))])])"
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\")]), FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))]), " +
                "FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))])])",
            OpenUiLayoutNormalizer.normalize(bothEnds),
        )
        // 两条相邻且居首：第一条吃到两卡之间的逗号，与第二条的前导逗号重叠——合并删除、不留双逗号
        val adjacent = "root = Card([FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))]), " +
            "FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))]), Text(\"结论\", \"BODY\")])"
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\")]), FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))]), " +
                "FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))])])",
            OpenUiLayoutNormalizer.normalize(adjacent),
        )
    }

    @Test
    fun `n7 wraps a non-column root holding the card`() {
        // 根是 Row：追问条不能并排插进横向容器——整句值包一层 Column，追问条落在最外
        val program = "root = Row([Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])]), " +
            "Text(\"尾注\", \"CAPTION\")])"
        assertEquals(
            "root = Column([Row([Card([Text(\"结论\", \"BODY\")]), Text(\"尾注\", \"CAPTION\")]), " +
                "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            OpenUiLayoutNormalizer.normalize(program),
        )
    }

    @Test
    fun `n7 keeps card named args and pre-existing trailing comma`() {
        // Card 命名实参随卡保留；输入自带的尾随逗号（客户端容忍形态，N1 用例同口径）逐字保留、上提不新增
        val named = "root = Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])], title = \"盘点\")"
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\")], title = \"盘点\"), " +
                "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            OpenUiLayoutNormalizer.normalize(named),
        )
        val trailing = "root = Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))]),])"
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\"),]), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            OpenUiLayoutNormalizer.normalize(trailing),
        )
    }

    @Test
    fun `n7 leaves followup bars outside cards unchanged`() {
        listOf(
            // 根 Column 下已在卡外（黄金形态）——不得再包一层
            "root = Column([Card([Text(\"结论\", \"BODY\")]), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            // 对话形态收尾（无卡）
            "root = Column([Markdown(\"先说结论。\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            "root = FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])",
            // Card 嵌在更深层（双子级 Row 内，N3 不解包）不是根的直接子级——不动
            "root = Column([Row([Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])]), " +
                "Text(\"尾注\", \"CAPTION\")]), Text(\"卡外\", \"CAPTION\")])",
            // 命名实参值位置不是裸数组元素——不动
            "root = Card([Text(\"结论\", \"BODY\")], title = FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))]))",
        ).forEach { program ->
            assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
        }
    }

    // v14 评审修复 G（KDoc 精确化的行为钉）：「不是裸数组元素就跳过」只看追问条**本身**——它前一个非空白字符
    // 是 `=`（命名实参值）/ `:`（对象字段）才跳过；命名数组值 children = [...] 内的元素前一个字符是 `,` / `[`，
    // 与裸数组元素同样上提（旧注释把它一概归入「命名实参值 → 不动」是错的）
    @Test
    fun `n7 lifts a bar that is an element of a named array value`() {
        val bar = "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])"
        val namedArray = "root = Card(children = [Text(\"结论\", \"BODY\"), $bar])"
        assertEquals(
            "root = Column([Card(children = [Text(\"结论\", \"BODY\")]), $bar])",
            OpenUiLayoutNormalizer.normalize(namedArray),
        )
        // 对象字段（前一个非空白字符是冒号）：不是数组元素，所在 Card 整体不动
        val objectField = "root = Card([{note: $bar}, Text(\"结论\", \"BODY\")])"
        assertEquals(objectField, OpenUiLayoutNormalizer.normalize(objectField))
    }

    @Test
    fun `n7 leaves cards without followup bars byte-identical`() {
        val program = "// summary: 相册盘点\nroot = Column([Card([Text(\"相册盘点\", \"HEADLINE\"), " +
            "StatRow([{value: \"7\", label: \"照片\"}])]), Text(\"尾注\", \"CAPTION\")])"
        assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
    }

    // 上提后卡内须剩内容件：只剩追问条 / 留白件的空卡比追问条在卡内更糟（存量渲染本就合法）——不动
    @Test
    fun `n7 keeps a card that would be left without content`() {
        listOf(
            "root = Card([FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            "root = Card([Spacer(\"s\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            "root = Column([Card([FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])]), Text(\"尾注\", \"CAPTION\")])",
        ).forEach { program ->
            assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
        }
    }

    @Test
    fun `n7 keeps separators clean across newline-indented children`() {
        val bar = "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])"
        // 子级以 ",\n" + 缩进分隔、追问条居中：前导逗号随它一起切走，前后子级各留一个分隔符
        val middle = "root = Column([Card([\n" +
            "  Text(\"结论\", \"BODY\"),\n" +
            "  $bar,\n" +
            "  Text(\"尾注\", \"CAPTION\")\n" +
            "]), Text(\"卡外\", \"CAPTION\")])"
        assertEquals(
            "root = Column([Card([\n" +
                "  Text(\"结论\", \"BODY\"),\n" +
                "  Text(\"尾注\", \"CAPTION\")\n" +
                "]), $bar, Text(\"卡外\", \"CAPTION\")])",
            OpenUiLayoutNormalizer.normalize(middle),
        )
        // 居末：卡内不得残留尾随分隔符（`Text(...),\n])`）
        val last = "root = Card([\n" +
            "  Text(\"结论\", \"BODY\"),\n" +
            "  $bar\n" +
            "])"
        assertEquals(
            "root = Column([Card([\n" +
                "  Text(\"结论\", \"BODY\")\n" +
                "]), $bar])",
            OpenUiLayoutNormalizer.normalize(last),
        )
        // 居首：吃其后逗号连同 `[` 后的换行缩进，后面子级不留前导分隔符
        val first = "root = Column([Card([\n" +
            "  $bar,\n" +
            "  Text(\"结论\", \"BODY\")\n" +
            "]), Text(\"卡外\", \"CAPTION\")])"
        assertEquals(
            "root = Column([Card([\n" +
                "  Text(\"结论\", \"BODY\")\n" +
                "]), $bar, Text(\"卡外\", \"CAPTION\")])",
            OpenUiLayoutNormalizer.normalize(first),
        )
        // 居首且两条相邻：两条各吃其后逗号（共用逗号不重复吃），剩余子级的换行缩进逐行保留
        val adjacentFirst = "root = Column([Card([\n" +
            "  $bar,\n" +
            "  $bar,\n" +
            "  Text(\"结论\", \"BODY\")\n" +
            "]), Text(\"卡外\", \"CAPTION\")])"
        assertEquals(
            "root = Column([Card([\n" +
                "  Text(\"结论\", \"BODY\")\n" +
                "]), $bar, $bar, Text(\"卡外\", \"CAPTION\")])",
            OpenUiLayoutNormalizer.normalize(adjacentFirst),
        )
    }

    @Test
    fun `n7 runs after n3 so a card unwrapped into root scope is lifted in one pass`() {
        // N3 解包把 Card 提升为根的直接子级（N7 作用域）——N7 须看 N1–N4 改写后的树形
        val program = "root = Column([Column([Card([Text(\"结论\", \"BODY\"), " +
            "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])])])"
        val once = OpenUiLayoutNormalizer.normalize(program)
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\")]), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            once,
        )
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
        // 单子裸 Row 同理解包：Card 到根作用域后同一次内上提，追问条紧跟卡、尾注仍在最后
        val rowWrapped = "root = Column([Row([Card([Text(\"结论\", \"BODY\"), " +
            "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])]), Text(\"尾注\", \"CAPTION\")])"
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\")]), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))]), " +
                "Text(\"尾注\", \"CAPTION\")])",
            OpenUiLayoutNormalizer.normalize(rowWrapped),
        )
    }

    @Test
    fun `n7 re-renders after lifting so spacers it made adjacent merge in one pass`() {
        // 追问条出卡后，原本被它隔开的两个 Spacer 变连续（N2 合并条件）——须在同一次 normalize 内合并
        val program = "root = Card([Text(\"结论\", \"BODY\"), Spacer(\"s\"), " +
            "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))]), Spacer(\"xl\")])"
        val once = OpenUiLayoutNormalizer.normalize(program)
        assertEquals(
            "root = Column([Card([Text(\"结论\", \"BODY\"), Spacer(\"l\")]), " +
                "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
            once,
        )
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
    }

    @Test
    fun `n7 output passes the gates and stays safe on garbage`() {
        val lifted = OpenUiLayoutNormalizer.normalize(
            "root = Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])])",
        )
        assertNull(RenderOpenUiValidator.validateToError(lifted))
        assertTrue(OpenUiLayoutValidator.validate(lifted).isEmpty())
        val roots = OpenUiCallTree.parse(lifted).orEmpty()
        assertEquals(listOf("Column"), roots.map { root -> root.name })
        assertEquals(listOf("Card", "FollowupBar"), roots.single().children.map { child -> child.name })
        // 垃圾 / 空输入 / 流式截断（括号不配对 → 扫描失败）：原样返回、不抛
        assertEquals("", OpenUiLayoutNormalizer.normalize(""))
        assertEquals("截断", OpenUiLayoutNormalizer.normalize("截断"))
        val truncated = "root = Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))"
        assertEquals(truncated, OpenUiLayoutNormalizer.normalize(truncated))
    }

    @Test
    fun `n7 is idempotent across all lifted shapes`() {
        val bar = "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])"
        listOf(
            "root = Card([Text(\"结论\", \"BODY\"), $bar])",
            "root = Column([Card([StatRow([{value: \"7\", label: \"照片\"}]), $bar]), Text(\"尾注\", \"CAPTION\")])",
            "root = Column([Card([Text(\"甲\", \"BODY\"), $bar]), Card([Text(\"乙\", \"BODY\"), $bar])])",
            "root = Card([$bar, Text(\"结论\", \"BODY\"), $bar])",
            "root = Card([$bar, $bar, Text(\"结论\", \"BODY\")])",
            "root = Row([Card([Text(\"结论\", \"BODY\"), $bar]), Text(\"尾注\", \"CAPTION\")])",
            "root = Card([Text(\"结论\", \"BODY\"), $bar], title = \"盘点\")",
            "root = Column([Card([\n  Text(\"结论\", \"BODY\"),\n  $bar\n]), Text(\"卡外\", \"CAPTION\")])",
            "root = Card([Text(\"结论\", \"BODY\"), Spacer(\"s\"), $bar, Spacer(\"xl\")])",
            "root = Column([Column([Card([Text(\"结论\", \"BODY\"), $bar])])])",
        ).forEach { program ->
            val once = OpenUiLayoutNormalizer.normalize(program)
            assertEquals(once, OpenUiLayoutNormalizer.normalize(once))
        }
    }
}
