package com.mamba.picme.server.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiLayoutNormalizerTest {

    @Test
    fun `n1 adds weights to bare image-text rows and handles trailing commas`() {
        val cases = listOf(
            "image-text" to (
                "root = Card([Row([Image(photos[0].id), Text(\"说明\")])])" to
                    "root = Card([Row([Image(photos[0].id), Text(\"说明\")], weights = [1, 2])])"
                ),
            "text-image" to (
                "root = Card([Row([Text(\"说明\"), Image(photos[0].id)])])" to
                    "root = Card([Row([Text(\"说明\"), Image(photos[0].id)], weights = [2, 1])])"
                ),
            "already has weights" to (
                "root = Card([Row([Image(photos[0].id), Text(\"a\")], weights = [1, 3])])" to
                    "root = Card([Row([Image(photos[0].id), Text(\"a\")], weights = [1, 3])])"
                ),
            "pure image row" to (
                "root = Card([Row([Image(photos[0].id), Image(photos[1].id)])])" to
                    "root = Card([Row([Image(photos[0].id), Image(photos[1].id)])])"
                ),
            "trailing comma after array" to (
                "root = Card([Row([Image(photos[0].id), Text(\"说明\")],)])" to
                    "root = Card([Row([Image(photos[0].id), Text(\"说明\")], weights = [1, 2])])"
                ),
            "trailing comma inside array" to (
                "root = Card([Row([Image(photos[0].id), Text(\"说明\"),])])" to
                    "root = Card([Row([Image(photos[0].id), Text(\"说明\"),], weights = [1, 2])])"
                ),
        )
        cases.forEach { (label, pair) ->
            assertEquals(label, pair.second, OpenUiLayoutNormalizer.normalize(pair.first))
        }
    }

    @Test
    fun `n2 merges consecutive spacers and downgrades sizes in vertical flow`() {
        val cases = listOf(
            "merge max" to (
                "root = Card([Text(\"a\"), Spacer(\"s\"), Spacer(\"l\"), Text(\"b\")])" to
                    "root = Card([Text(\"a\"), Spacer(\"l\"), Text(\"b\")])"
                ),
            "downgrade xs" to (
                "root = Card([Text(\"a\"), Spacer(\"xs\"), Text(\"b\")])" to
                    "root = Card([Text(\"a\"), Spacer(\"s\"), Text(\"b\")])"
                ),
            "downgrade xl" to (
                "root = Card([Text(\"a\"), Spacer(\"xl\"), Text(\"b\")])" to
                    "root = Card([Text(\"a\"), Spacer(\"l\"), Text(\"b\")])"
                ),
            "downgrade 2xl vertical" to (
                "root = Card([Text(\"a\"), Spacer(\"2xl\"), Text(\"b\")])" to
                    "root = Card([Text(\"a\"), Spacer(\"l\"), Text(\"b\")])"
                ),
            "merge+downgrade 2xl column" to (
                "root = Card([Column([Spacer(\"m\"), Spacer(\"2xl\")])])" to
                    "root = Card([Column([Spacer(\"l\")])])"
                ),
            "keep 2xl in row" to (
                "root = Card([Row([Spacer(\"m\"), Spacer(\"2xl\")])])" to
                    "root = Card([Row([Spacer(\"2xl\")])])"
                ),
            "single merged spacer stays put" to (
                "root = Card([Row([Spacer(\"s\"), Spacer(\"l\")])])" to
                    "root = Card([Row([Spacer(\"l\")])])"
                ),
            "merge+downgrade xl column" to (
                "root = Card([Column([Spacer(\"s\"), Spacer(\"xl\")])])" to
                    "root = Card([Column([Spacer(\"l\")])])"
                ),
        )
        cases.forEach { (label, pair) ->
            val once = OpenUiLayoutNormalizer.normalize(pair.first)
            assertEquals(label, pair.second, once)
            assertEquals("$label idempotent", once, OpenUiLayoutNormalizer.normalize(once))
        }
    }

    @Test
    fun `n3 unwraps bare single-child containers and n4 centers stat columns`() {
        val cases = listOf(
            "n3 unwrap bare" to (
                "root = Card([Column([Text(\"hi\")])])" to
                    "root = Card([Text(\"hi\")])"
                ),
            "n3 keep named args" to (
                "root = Card([Column([Text(\"hi\")], align = \"center\")])" to
                    "root = Card([Column([Text(\"hi\")], align = \"center\")])"
                ),
            "n3 unwrap even when child gained weights" to (
                "root = Card([Column([Row([Image(photos[0].id), Text(\"a\")])])])" to
                    "root = Card([Row([Image(photos[0].id), Text(\"a\")], weights = [1, 2])])"
                ),
            "n3 keep non-component action child" to (
                "root = Card([Column([@ToAssistant(\"hi\")])])" to
                    "root = Card([Column([@ToAssistant(\"hi\")])])"
                ),
            "n4 center stat column" to (
                "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")]), Column([Text(\"771\", \"DISPLAY\")], align = \"center\")])])" to
                    "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")], align = \"center\"), Column([Text(\"771\", \"DISPLAY\")], align = \"center\")])])"
                ),
            "n4 trailing comma" to (
                "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")],), Text(\"x\")])])" to
                    "root = Card([Row([Column([Text(\"7,120\", \"DISPLAY\")], align = \"center\"), Text(\"x\")])])"
                ),
        )
        cases.forEach { (label, pair) ->
            val once = OpenUiLayoutNormalizer.normalize(pair.first)
            assertEquals(label, pair.second, once)
            assertEquals("$label idempotent", once, OpenUiLayoutNormalizer.normalize(once))
        }
    }

    @Test
    fun `n5 strips trailing dsml tags including production gugong payload`() {
        val clean = "root = Card([Text(\"hi\")])"
        assertEquals(clean, OpenUiLayoutNormalizer.normalize(clean))

        val simple = "// summary: 故宫一日游\nroot = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\")])\n</｜｜DSML｜｜ parameter>\n</｜｜DSML｜｜ invoke>\n</｜｜DSML｜｜ calls>"
        val expectedSimple = "// summary: 故宫一日游\nroot = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\")])"
        val onceSimple = OpenUiLayoutNormalizer.normalize(simple)
        assertEquals(expectedSimple, onceSimple)
        assertEquals(onceSimple, OpenUiLayoutNormalizer.normalize(onceSimple))

        val leaked = "// summary: 故宫一日行程卡片，含时间轴、预约须知与关键提示\n" +
            "root = Card([Text(\"故宫一日游 · 行程规划\", \"HEADLINE\"), Text(\"中轴线 + 东西六宫 · 约 4–5 小时 · 全程步行 8–10 公里\", \"CAPTION\"), Spacer(\"s\"), Callout(\"故宫周一闭馆（法定节假日除外），且需提前 7 天实名预约，旺季当天基本无票——今晚先确认明天不是周一并查余票。\", \"出发前必确认\", \"WARNING\"), Spacer(\"s\"), CardHeader(\"推荐路线\", subtitle = \"午门进 · 神武门出 · 单向游览\"), Timeline([{title: \"午门安检排队\", subtitle: \"8:30 开门，旺季建议 7:40 到，带身份证原件\", time: \"08:00\"}, {title: \"午门 → 三大殿 → 乾清宫\", subtitle: \"太和门、太和殿、中和殿、保和殿，上午顺光适合拍照\", time: \"08:30–10:00\"}, {title: \"东六宫 · 钟表馆珍宝馆\", subtitle: \"两馆各需另购 10 元门票，馆内禁闪光灯\", time: \"10:00–11:30\"}, {title: \"御花园休息 · 午餐\", subtitle: \"冰窖餐厅或自带简餐，园内餐饮偏贵且排队\", time: \"11:30–12:30\"}, {title: \"西六宫 · 慈宁宫雕塑馆\", subtitle: \"储秀宫、翊坤宫，人相对少，适合细看\", time: \"12:30–14:00\"}, {title: \"神武门出 · 登景山\", subtitle: \"对面景山万春亭俯瞰故宫全景，门票 2 元，日落最佳\", time: \"14:00–15:00\"}])])\n" +
            "</｜｜DSML｜｜ parameter>\n</｜｜DSML｜｜ invoke>\n</｜｜DSML｜｜ calls>"
        val cleaned = OpenUiLayoutNormalizer.normalize(leaked)
        assertFalse(cleaned.contains("DSML"))
        assertEquals(leaked.substringBefore("\n</｜｜DSML"), cleaned)
    }

    @Test
    fun `n6 escapes bare inner quotes and preserves layout gate visibility`() {
        val raw = "root = Column([Markdown(\"先说结论：**现在还挑不出\"模糊\"或\"重复\"的照片**，没有\"截图\"\"文档\"这类标签可筛。\"), FollowupBar([Button(\"怎么启动扫描\", @ToAssistant(\"怎么启动相册扫描\"))])])"
        val expected = "root = Column([Markdown(\"先说结论：**现在还挑不出\\\"模糊\\\"或\\\"重复\\\"的照片**，没有\\\"截图\\\"\\\"文档\\\"这类标签可筛。\"), FollowupBar([Button(\"怎么启动扫描\", @ToAssistant(\"怎么启动相册扫描\"))])])"
        assertEquals(expected, OpenUiLayoutNormalizer.normalize(raw))

        val clean = "root = Text(\"say \\\"x\\\" and “y”\")"
        assertEquals(clean, OpenUiLayoutNormalizer.normalize(clean))
        val once = OpenUiLayoutNormalizer.normalize("root = Text(\"a \"b\" c\")")
        assertEquals("root = Text(\"a \\\"b\\\" c\")", once)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))

        val oddQuotes = "root = Card([Text(\"a \"b\"), StatRow([{value: \"1\"}]), StatRow([{value: \"2\"}])])"
        val error = RenderOpenUiValidator.validateProgramToError(oddQuotes)
        assertNotNull("奇偶错位曾让布局门禁静默放行", error)
        assertTrue(error!!.contains("StatRow"))
    }

    @Test
    fun `n7 lifts followup bars out of cards across all shapes idempotently`() {
        val bar = "FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))])"
        val barA = "FollowupBar([Button(\"a\", @ToAssistant(\"甲\"))])"
        val barB = "FollowupBar([Button(\"b\", @ToAssistant(\"乙\"))])"

        val transformCases = listOf(
            "card root" to (
                "root = Card([Text(\"结论\", \"BODY\"), $bar])" to
                    "root = Column([Card([Text(\"结论\", \"BODY\")]), $bar])"
                ),
            "column root" to (
                "root = Column([Card([StatRow([{value: \"7\", label: \"照片\"}]), $bar]), Text(\"尾注\", \"CAPTION\")])" to
                    "root = Column([Card([StatRow([{value: \"7\", label: \"照片\"}])]), $bar, Text(\"尾注\", \"CAPTION\")])"
                ),
            "multi-card order" to (
                "root = Column([Card([Text(\"甲\", \"BODY\"), $barA]), Card([$barB, Text(\"乙\", \"BODY\")]), Text(\"尾注\", \"CAPTION\")])" to
                    "root = Column([Card([Text(\"甲\", \"BODY\")]), $barA, Card([Text(\"乙\", \"BODY\")]), $barB, Text(\"尾注\", \"CAPTION\")])"
                ),
            "both ends" to (
                "root = Card([$barA, Text(\"结论\", \"BODY\"), $barB])" to
                    "root = Column([Card([Text(\"结论\", \"BODY\")]), $barA, $barB])"
                ),
            "adjacent at start" to (
                "root = Card([$barA, $barB, Text(\"结论\", \"BODY\")])" to
                    "root = Column([Card([Text(\"结论\", \"BODY\")]), $barA, $barB])"
                ),
            "non-column root" to (
                "root = Row([Card([Text(\"结论\", \"BODY\"), $bar]), Text(\"尾注\", \"CAPTION\")])" to
                    "root = Column([Row([Card([Text(\"结论\", \"BODY\")]), Text(\"尾注\", \"CAPTION\")]), $bar])"
                ),
            "named args" to (
                "root = Card([Text(\"结论\", \"BODY\"), $bar], title = \"盘点\")" to
                    "root = Column([Card([Text(\"结论\", \"BODY\")], title = \"盘点\"), $bar])"
                ),
            "trailing comma" to (
                "root = Card([Text(\"结论\", \"BODY\"), $bar,])" to
                    "root = Column([Card([Text(\"结论\", \"BODY\"),]), $bar])"
                ),
            "named array children" to (
                "root = Card(children = [Text(\"结论\", \"BODY\"), $bar])" to
                    "root = Column([Card(children = [Text(\"结论\", \"BODY\")]), $bar])"
                ),
            "multiline middle" to (
                "root = Column([Card([\n  Text(\"结论\", \"BODY\"),\n  $bar,\n  Text(\"尾注\", \"CAPTION\")\n]), Text(\"卡外\", \"CAPTION\")])" to
                    "root = Column([Card([\n  Text(\"结论\", \"BODY\"),\n  Text(\"尾注\", \"CAPTION\")\n]), $bar, Text(\"卡外\", \"CAPTION\")])"
                ),
            "multiline last" to (
                "root = Card([\n  Text(\"结论\", \"BODY\"),\n  $bar\n])" to
                    "root = Column([Card([\n  Text(\"结论\", \"BODY\")\n]), $bar])"
                ),
            "multiline first" to (
                "root = Column([Card([\n  $bar,\n  Text(\"结论\", \"BODY\")\n]), Text(\"卡外\", \"CAPTION\")])" to
                    "root = Column([Card([\n  Text(\"结论\", \"BODY\")\n]), $bar, Text(\"卡外\", \"CAPTION\")])"
                ),
            "multiline adjacent first" to (
                "root = Column([Card([\n  $bar,\n  $bar,\n  Text(\"结论\", \"BODY\")\n]), Text(\"卡外\", \"CAPTION\")])" to
                    "root = Column([Card([\n  Text(\"结论\", \"BODY\")\n]), $bar, $bar, Text(\"卡外\", \"CAPTION\")])"
                ),
            "after n3 column unwrap" to (
                "root = Column([Column([Card([Text(\"结论\", \"BODY\"), $bar])])])" to
                    "root = Column([Card([Text(\"结论\", \"BODY\")]), $bar])"
                ),
            "after n3 row unwrap" to (
                "root = Column([Row([Card([Text(\"结论\", \"BODY\"), $bar])])]), Text(\"尾注\", \"CAPTION\")])"
                    .replace("])])]),", "])]),") to
                    "root = Column([Card([Text(\"结论\", \"BODY\")]), $bar, Text(\"尾注\", \"CAPTION\")])"
                ),
            "re-renders adjacent spacers" to (
                "root = Card([Text(\"结论\", \"BODY\"), Spacer(\"s\"), $bar, Spacer(\"xl\")])" to
                    "root = Column([Card([Text(\"结论\", \"BODY\"), Spacer(\"l\")]), $bar])"
                ),
        )
        transformCases.forEach { (label, pair) ->
            val once = OpenUiLayoutNormalizer.normalize(pair.first)
            assertEquals(label, pair.second, once)
            assertEquals("$label idempotent", once, OpenUiLayoutNormalizer.normalize(once))
        }

        val unchangedCases = listOf(
            "root = Column([Card([Text(\"结论\", \"BODY\")]), $bar])",
            "root = Column([Markdown(\"先说结论。\"), $bar])",
            "root = $bar",
            "root = Column([Row([Card([Text(\"结论\", \"BODY\"), $bar]), Text(\"尾注\", \"CAPTION\")]), Text(\"卡外\", \"CAPTION\")])",
            "root = Card([Text(\"结论\", \"BODY\")], title = $bar)",
            "root = Card([{note: $bar}, Text(\"结论\", \"BODY\")])",
            "// summary: 相册盘点\nroot = Column([Card([Text(\"相册盘点\", \"HEADLINE\"), StatRow([{value: \"7\", label: \"照片\"}])]), Text(\"尾注\", \"CAPTION\")])",
            "root = Card([$bar])",
            "root = Card([Spacer(\"s\"), $bar])",
            "root = Column([Card([$bar]), Text(\"尾注\", \"CAPTION\")])",
        )
        unchangedCases.forEach { program ->
            assertEquals(program, OpenUiLayoutNormalizer.normalize(program))
        }

        val lifted = OpenUiLayoutNormalizer.normalize("root = Card([Text(\"结论\", \"BODY\"), $bar])")
        assertNull(RenderOpenUiValidator.validateToError(lifted))
        assertTrue(OpenUiLayoutValidator.validate(lifted).isEmpty())
        val roots = OpenUiCallTree.parse(lifted).orEmpty()
        assertEquals(listOf("Column"), roots.map { it.name })
        assertEquals(listOf("Card", "FollowupBar"), roots.single().children.map { it.name })

        val truncated = "root = Card([Text(\"结论\", \"BODY\"), FollowupBar([Button(\"看看\", @ToAssistant(\"看看相册\"))"
        listOf("", "截断", truncated).forEach { garbage ->
            assertEquals(garbage, OpenUiLayoutNormalizer.normalize(garbage))
        }
    }

    @Test
    fun `golden programs are fixed points and huge html survives without stack overflow`() {
        listOf(
            OpenUiPromptAssets.GOLDEN_STATS_PROGRAM,
            OpenUiPromptAssets.GOLDEN_MIXED_PROGRAM,
            OpenUiPromptAssets.GOLDEN_LAYOUT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_STAT_TILE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_CLASSIC_PROGRAM,
            OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
        ).forEach { golden ->
            assertEquals(golden, golden, OpenUiLayoutNormalizer.normalize(golden))
        }

        val combined = "root = Card([Row([Image(photos[0].id), Text(\"x\")]), Column([Text(\"y\")])])"
        val once = OpenUiLayoutNormalizer.normalize(combined)
        assertEquals(once, OpenUiLayoutNormalizer.normalize(once))

        val body = buildString {
            append("<html><body>")
            var i = 0
            while (length < 60_000) {
                append("<div class=\\\"r\\\" data-i=\\\"").append(i % 10).append("\\\">x</div>")
                i++
            }
            append("</body></html>")
        }
        val hugeProgram = "// summary: 演示\nroot = Html(\"$body\")"
        assertEquals(hugeProgram, OpenUiLayoutNormalizer.normalize(hugeProgram))
    }
}
