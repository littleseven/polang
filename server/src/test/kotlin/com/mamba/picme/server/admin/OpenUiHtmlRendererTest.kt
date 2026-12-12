package com.mamba.picme.server.admin

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiHtmlRendererTest {

    private fun preview(program: String): OpenUiTreePreview = runBlocking {
        OpenUiHtmlRenderer.preview(program)
    }

    @Test
    fun `core components render expected html structure`() {
        val cases = listOf(
            "card+layout" to (
                """
                root = Card(title = "相册概览", [Column([
                    Text("7,120", "DISPLAY"),
                    Text("照片总数", "CAPTION"),
                    Row([Button("查看全部"), Button("分享", variant = "secondary")], spacing = "s"),
                    Grid([Text("人像"), Text("风景"), Text("美食"), Text("宠物")], columns = 2),
                ])])
                """.trimIndent() to listOf("相册概览", "7,120", "font-size:34px", "background:#0a84ff", "background:#eef2f7", "display:flex;flex-direction:row", "grid-template-columns:repeat(2,1fr)", "border-radius:16px")
                ),
            "markdown" to ("""root = Markdown("# 标题\n\n正文 **加粗**")""" to listOf("<h1>标题</h1>", "<strong>加粗</strong>")),
            "bar chart" to ("""root = Card([BarChart(title = "月度", buckets = [{label: "一月", count: 12}, {label: "二月", count: 30}])])""" to listOf("月度", "一月", "background:#5b8def")),
            "pie chart" to ("""root = Card([PieChart("占比", [{label: "人像", value: 42}, {label: "风景", value: 18}])])""" to listOf("conic-gradient", "人像", "42")),
            "table" to ("""root = Card([Table([{label: "月份"}, {label: "数量"}], [["2026-01", 12], ["2026-02", 7]])])""" to listOf("<table", "月份", "2026-01", "12")),
            "accordion" to ("""root = Card([Accordion([{title: "区一", children: [Text("内容一")]}, {title: "区二", children: [Text("内容二")]}])])""" to listOf("区一", "区二", "内容一", "内容二")),
            "callout" to ("""root = Card([Callout("磁盘将满", "告警", "WARNING")])""" to listOf("磁盘将满", "#d97706")),
            "form controls" to (
                """
                ${'$'}level = 30
                ${'$'}flag = true
                root = Card([
                    CheckBox("精选", ${'$'}flag),
                    Switch("通知", false),
                    Slider(value = ${'$'}level, min = 10, max = 90),
                    ChoicePicker("主题", [{label: "浅色", value: "light"}, {label: "深色", value: "dark"}], ${'$'}flag ? "light" : "dark"),
                ])
                """.trimIndent() to listOf("精选", "☑", "通知", "background:#0a84ff;border-radius:2px", "浅色")
                ),
        )
        cases.forEach { (label, pair) ->
            val html = (preview(pair.first) as OpenUiTreePreview.Rendered).bodyHtml
            pair.second.forEach { token ->
                assertTrue("[$label] missing '$token'", html.contains(token))
            }
        }

        val tabsHtml = (preview("""root = Card([Tabs([{title: "照片", children: [Text("一页")]}, {title: "统计", children: [Text("二页")]}])])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(tabsHtml.contains("照片") && tabsHtml.contains("统计") && tabsHtml.contains("一页") && !tabsHtml.contains("二页"))
    }

    @Test
    fun `security gates enforce sandboxed iframe, https-only images, and text escaping`() {
        val iframeHtml = (preview("""root = Card([Html("<!DOCTYPE html><html><body><h1>投票</h1></body></html>")])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(iframeHtml.contains("sandbox=\"allow-scripts\"") && iframeHtml.contains("srcdoc=\"&lt;!DOCTYPE html&gt;"))

        val photoHtml = (preview("""root = Card([Image(photo = 42, aspect = 1.5)])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(photoHtml.contains("照片 42") && photoHtml.contains("aspect-ratio:1.5"))

        val httpsImg = (preview("""root = Card([Image(src = "https://example.com/a.jpg")])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(httpsImg.contains("<img src=\"https://example.com/a.jpg\""))
        val httpImg = (preview("""root = Card([Image(src = "http://example.com/a.jpg")])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(!httpImg.contains("<img"))

        val xssHtml = (preview("""root = Card([Text("<script>alert(1)</script>")])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(!xssHtml.contains("<script>alert(1)</script>") && xssHtml.contains("&lt;script&gt;"))
    }

    @Test
    fun `state bindings resolve and server-side queries degrade gracefully`() {
        val queryHtml = (preview("cnt = Query(\"photo_count\", {})\nroot = Card([Text(\"骨架\"), BarChart(buckets = cnt)])") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(queryHtml.contains("骨架") && queryHtml.contains("BarChart"))

        val boundHtml = (preview("${'$'}name = \"海边之旅\"\nroot = Card([Text(${'$'}name), Text(${'$'}name, \"CAPTION\")])") as OpenUiTreePreview.Rendered).bodyHtml
        assertEquals(2, Regex("海边之旅").findAll(boundHtml).count())
    }

    @Test
    fun `unknown, uncovered, and unparseable programs degrade with placeholders or Failed`() {
        val unknown = preview("""root = Card([FancyWidget(foo = 1), Text("ok")])""") as OpenUiTreePreview.Rendered
        assertTrue(unknown.bodyHtml.contains("ok") && unknown.bodyHtml.contains("FancyWidget") && unknown.bodyHtml.contains("border:1px dashed"))
        assertTrue(unknown.errors.isNotEmpty())

        val video = (preview("""root = Card([Video(src = "https://example.com/v.mp4")])""") as OpenUiTreePreview.Rendered).bodyHtml
        assertTrue(video.contains("border:1px dashed") && video.contains("Video"))

        val failed = preview("这不是一个 OpenUI 程序") as OpenUiTreePreview.Failed
        assertTrue(failed.errors.isNotEmpty())
    }
}
