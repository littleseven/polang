package com.mamba.picme.server.agent

import com.mamba.picme.domain.chat.openui.OpenUiLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenUI 程序负载校验器测试：覆盖放行形态、白名单、隐私/安全闸、位图/视频上限、构图 lint、大字面量防 SOE 与 FollowupBar 规则。
 */
class RenderOpenUiValidatorTest {

    private val validMinimal = """
        root = Card([Text("你好")])
    """.trimIndent()

    private val validWithQuery = """
        ${'$'}selected = ""
        root = Card([Text("月度照片"), chart])
        chart = BarChart("月桶", buckets, ${'$'}selected)
        buckets = Query("local_handle", { handle: "local://scan/7f3a9b1c2d3e#histogram" }, [])
    """.trimIndent()

    private fun hugeHtmlProgram(htmlChars: Int): String {
        val body = buildString {
            append("<html><body>")
            var i = 0
            while (length < htmlChars) {
                append("<div class=\\\"row\\\" data-i=\\\"").append(i % 10).append("\\\">x</div>")
                i++
            }
            append("</body></html>")
        }
        return "// summary: 演示\nroot = Html(\"$body\")"
    }

    @Test
    fun `valid programs and whitelisted components pass structural validation`() {
        val validPrograms = listOf(
            "minimal" to validMinimal,
            "local_handle query" to validWithQuery,
            "query before root" to """
                ${'$'}selected = ""
                buckets = Query("local_handle", { handle: "local://scan/f9d33db29ed6#histogram" }, [])
                root = Card([Text("2026 年照片月度分布", "HEADLINE"), Text("共 148 张，按拍摄月份统计", "CAPTION"), BarChart("每月照片数", buckets, ${'$'}selected)])
            """.trimIndent(),
            "image component" to """
                photos = Query("local_handle", { handle: "local://scan/7f3a9b1c2d3e#photos" }, [])
                root = Card([Text("海边之旅", "HEADLINE"), Row([Image(photos[0].id), Image(photos[1].id), Image(photos[2].id)]), Text(photos[0].date, "CAPTION")])
            """.trimIndent(),
            "paginated album" to """
                ${'$'}page = 0
                photos = Query("local_handle", { handle: "local://scan/7f3a9b1c2d3e#photos" }, [])
                names = ["西湖晨光", "断桥残影", "柳浪闻莺", "灵隐午后", "九溪烟树", "龙井茶山", "钱塘暮色", "河坊夜市", "满陇桂雨", "北高峰远眺", "吴山天风"]
                tags = ["湖景", "湖景", "公园", "古刹", "溪谷", "山野", "江景", "夜景", "花事", "山景", "城景"]
                root = Card([
                  CardHeader("杭州精选", subtitle = "11 张 · 第 " + (${'$'}page + 1) + " / 2 页"),
                  Row([
                    Column([Box([Image(photos[${'$'}page * 9 + 0].id, aspect = 0.75), Tag(tags[${'$'}page * 9 + 0])], align = "bottomStart"), Text(names[${'$'}page * 9 + 0], maxLines = 1)], spacing = "xs"),
                    Column([Box([Image(photos[${'$'}page * 9 + 1].id, aspect = 0.75), Tag(tags[${'$'}page * 9 + 1])], align = "bottomStart"), Text(names[${'$'}page * 9 + 1], maxLines = 1)], spacing = "xs"),
                    (${'$'}page * 9 + 2 < photos.length) ? Column([Box([Image(photos[${'$'}page * 9 + 2].id, aspect = 0.75), Tag(tags[${'$'}page * 9 + 2])], align = "bottomStart"), Text(names[${'$'}page * 9 + 2], maxLines = 1)], spacing = "xs") : null
                  ], align = "start"),
                  Row([
                    ${'$'}page > 0 ? Button("← 上一页", @Set(${'$'}page, ${'$'}page - 1), "secondary") : null,
                    ${'$'}page < 1 ? Button("下一页 →", @Set(${'$'}page, ${'$'}page + 1), "secondary") : null
                  ], align = "center")
                ])
                fallbackSummary = "11 张精选，数据在原设备"
            """.trimIndent(),
            "image literal aspect" to "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photos\" }, [])\nroot = Card([Image(photos[0].id, 1.5)])",
            "inline query" to """
                ${'$'}selected = ""
                root = Card([Text("月度分布"), BarChart("每月照片数", Query("local_handle", { handle: "local://scan/7f3a9b1c2d3e#histogram" }, []), ${'$'}selected)])
            """.trimIndent(),
            "bare action" to """root = Card([Button("查看全部", @OpenUrl("https://example.com/album"))])""",
            "no root fallback to Card" to """page = Card([Text("x")])""",
            "literals and comments ignored" to """root = Card([Text("看 Video(1) 学构图")]) # Video( 注释""",
            "m2 interactive" to """
                ${'$'}level = 50
                ${'$'}flag = false
                ${'$'}choice = "a"
                root = Card([Icon("photo"), Icon("warning"), Divider(), List([Text("x")], "HORIZONTAL"), Tabs([{title: "t", children: [Text("y")]}]), CheckBox("精选", ${'$'}flag), ChoicePicker("排序", [{label: "时间", value: "a"}], ${'$'}choice), Slider(value = ${'$'}level)])
            """.trimIndent(),
            "classic layout" to "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photos\" }, [])\nroot = Card([Banner(\"精选\", photo = photos[0].id), StatRow([{value: \"1\", label: \"a\"}]), ListItem(\"行\", icon = \"photo\", trailing = \"x\"), StatItem(\"2\", \"b\")])",
            "photo pattern" to "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photos\" }, [])\nroot = Card([CardHeader(\"2026年7月\", actionLabel = \"查看全部\"), PhotoGrid(photos = [photos[0].id, photos[1].id], columns = 2), AvatarRow([{photo: photos[0].id, label: \"妈妈\"}])])",
            "mutation run chain" to """
                photos = Query("local_handle", { handle: "local://scan/7f3a9b1c2d3e#photos" }, [])
                fav = Mutation("favorite_media", { id: photos[0].id })
                root = Card([Button("收藏并逛相册", Action([@Run(fav), @Navigate("gallery")]))])
            """.trimIndent(),
            "Html component" to "root = Card([Html(\"<p>hi</p>\")])",
            "Progress component" to "root = Card([Progress(40)])",
        )
        validPrograms.forEach { (label, program) ->
            assertNull("应放行 [$label]", RenderOpenUiValidator.validateToError(program))
        }

        val componentCases = listOf(
            "Table([{label: \"月份\"}], [[\"2026-01\", 12]])",
            "PieChart(\"占比\", [{label: \"人像\", value: 42}])",
            "LineChart(\"趋势\", [\"01\", \"02\"], [{name: \"全部\", values: [1, 2]}])",
            "Callout(\"结论\", \"提示\", \"WARNING\")",
            "Markdown(\"# 标题\\n- 甲\")",
            "Accordion([{title: \"明细\", children: [Text(\"x\")]}])",
            "Switch(\"通知\", ${'$'}flag)",
            "Stack([Text(\"x\")], \"row\", \"m\")",
            "Separator(\"vertical\")",
            "MarkDownRenderer(\"# 标题\")",
            "CardHeader(\"标题\", \"副题\")",
            "TextCallout(\"提示\", \"说明\", \"warning\")",
            "ImageBlock(\"https://cos.polang.net/a.png\")",
            "Tag(\"精选\", \"star\")",
            "ListBlock([{title: \"一\"}], \"number\")",
            "Steps([{title: \"第一步\"}])",
            "Modal(\"弹窗\", ${'$'}open, [Text(\"x\")])",
            "Form(\"f\", [Input(\"city\")])",
            "Select(\"s\", [{value: \"a\", label: \"甲\"}])",
            "Chips(\"c\", [{value: \"a\", label: \"甲\"}], \"single\")",
            "EditableTable(\"t\", [{type: \"text\", key: \"k\", header: \"列\"}], [{id: \"1\", values: [\"v\"]}])",
            "AreaChart(\"趋势\", [\"01\"], [{name: \"全部\", values: [1]}])",
            "RadarChart(\"能力\", [\"a\"], [{name: \"我\", values: [1]}])",
            "RadialChart(\"环\", [{category: \"甲\", value: 1}])",
            "ScatterChart(\"散点\", [{name: \"s\", points: [[1, 2]]}])",
            "MetricIndicatorInline(\"+12%\")",
            "SnippetCardBlock([{lhs: [Text(\"k\")], rhs: [Text(\"v\")]}])",
            "VisualCardBlock([{body: \"封面\"}])",
            "TabItem(\"v\", \"触发\", [Text(\"x\")])",
            "Series(\"系列\", [1, 2])",
            "Slice(\"甲\", 1)",
            "Point(1, 2)",
        )
        componentCases.forEach { component ->
            val program = "${'$'}flag = true\n${'$'}open = false\nroot = Card([$component])"
            assertNull("应放行组件: $component", RenderOpenUiValidator.validateToError(program))
        }
    }

    @Test
    fun `all golden prompt examples pass validation and lint`() {
        val validateOnly = listOf(
            "stats" to OpenUiPromptAssets.GOLDEN_STATS_PROGRAM,
            "mixed" to OpenUiPromptAssets.GOLDEN_MIXED_PROGRAM,
            "interactive" to OpenUiPromptAssets.GOLDEN_INTERACTIVE_PROGRAM,
            "report" to OpenUiPromptAssets.GOLDEN_REPORT_PROGRAM,
            "stat_tile" to OpenUiPromptAssets.GOLDEN_STAT_TILE_PROGRAM,
        )
        validateOnly.forEach { (name, program) ->
            assertNull("golden [$name] validate", RenderOpenUiValidator.validateToError(program))
        }

        val validateAndLint = listOf(
            "photo_text" to OpenUiPromptAssets.GOLDEN_PHOTO_TEXT_PROGRAM,
            "layout" to OpenUiPromptAssets.GOLDEN_LAYOUT_PROGRAM,
            "classic" to OpenUiPromptAssets.GOLDEN_CLASSIC_PROGRAM,
            "photo" to OpenUiPromptAssets.GOLDEN_PHOTO_PROGRAM,
            "compare" to OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            "timeline" to OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            "followup" to OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM,
        )
        validateAndLint.forEach { (name, program) ->
            assertNull("golden [$name] validate", RenderOpenUiValidator.validateToError(program))
            assertEquals("golden [$name] lint", emptyList<String>(), RenderOpenUiValidator.lintComposition(program))
        }
        assertNull(RenderOpenUiValidator.validateProgramToError(OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM))
    }

    @Test
    fun `whitelist and icon set derive from shared openui library`() {
        assertEquals(OpenUiLibrary.componentNames, RenderOpenUiValidator.ALLOWED_COMPONENTS)
        assertEquals(104, RenderOpenUiValidator.ALLOWED_COMPONENTS.size)
        assertEquals(OpenUiLibrary.iconNames.joinToString(", "), OpenUiPromptAssets.ICON_NAMES_TEXT)
        assertEquals(OpenUiLibrary.iconNames.toSet(), RenderOpenUiValidator.ICON_NAMES)
    }

    @Test
    fun `structural, whitelist, icon, and length violations are rejected`() {
        val oversized = "root = Card([Text(\"x\")])\n" + "a = 1\n".repeat(30_000)
        assertTrue(oversized.length > RenderOpenUiValidator.MAX_PROGRAM_LENGTH)

        val cases = listOf(
            Triple("missing root", """title = Text("x")""", listOf("root")),
            Triple("blank", "   ", emptyList()),
            Triple("invalid Video arg", """root = Card([Video("x")])""", listOf("Video")),
            Triple("lookalike DataTable", """root = Card([DataTable("x")])""", listOf("DataTable")),
            Triple("disallowed Col", """root = Card([Col("x")])""", listOf("Col")),
            Triple("unknown icon", """root = Card([Icon("explode")])""", listOf("explode", "预定义图标集")),
            Triple("oversized", oversized, listOf("超长")),
        )
        cases.forEach { (label, program, expectedTokens) ->
            val error = RenderOpenUiValidator.validateToError(program)
            assertNotNull("应拒绝 [$label]", error)
            expectedTokens.forEach { token ->
                assertTrue("[$label] 期望含 '$token'，实际：$error", error!!.contains(token))
            }
        }
    }

    @Test
    fun `query and local handle validation enforces tool name, hex id, and fragment whitelist`() {
        assertNull(
            RenderOpenUiValidator.validateToError(
                "videos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#videos\" }, [])\nroot = Card([Text(\"x\")])",
            ),
        )

        val invalidCases = listOf(
            Triple("non local_handle", "root = Card([Text(\"x\")])\ndata = Query(\"media_list\", {}, [])", listOf("local_handle")),
            Triple("missing handle arg", "root = Card([BarChart(\"t\", buckets)])\nbuckets = Query(\"local_handle\", {}, [])", listOf("local://scan/")),
            Triple("malformed handle", "root = Card([BarChart(\"t\", buckets)])\nbuckets = Query(\"local_handle\", { handle: \"local://foo/bar\" }, [])", listOf("local://foo/bar")),
            Triple("typo #photo", "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photo\" }, [])\nroot = Card([Image(photos[0].id)])", listOf("#histogram", "#photos")),
            Triple("typo #video", "videos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#video\" }, [])\nroot = Card([Text(\"x\")])", listOf("#videos")),
            Triple("placeholder handle", "root = Card([BarChart(\"t\", buckets)])\nbuckets = Query(\"local_handle\", { handle: \"local://scan/placeholder#histogram\" }, [])", listOf("local://scan/placeholder#histogram")),
            Triple("short handle", "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a#photos\" }, [])\nroot = Card([Text(\"x\")])", emptyList()),
            Triple("non-hex handle", "photos = Query(\"local_handle\", { handle: \"local://scan/ZZZ33db29ed6#photos\" }, [])\nroot = Card([Text(\"x\")])", emptyList()),
        )
        invalidCases.forEach { (label, program, expectedTokens) ->
            val error = RenderOpenUiValidator.validateToError(program)
            assertNotNull("应拒绝 [$label]", error)
            expectedTokens.forEach { token ->
                assertTrue("[$label] 期望含 '$token'，实际：$error", error!!.contains(token))
            }
        }
    }

    @Test
    fun `privacy media path and https url gates enforce security`() {
        val validCases = listOf(
            """root = Card([Html("<div><img src=\"https://polang.net/x.png\"></div>")])""",
            """root = Card([Image(src = "https://cos.polang.net/banner.png", alt = "封面")])""",
            "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photos\" }, [])\nroot = Card([Image(photos[0].id, 1.5, \"https://cos.polang.net/banner.png\")])",
            """root = Card([VisualCardBlock([{body: "封面", bgImageSrc: "https://cos.polang.net/bg.png"}])])""",
            """root = Card([ListBlock([{title: "一", image: "https://cos.polang.net/t.png"}], "image")])""",
            """root = Card([Button("b", @OpenUrl("https://polang.net/x"))])""",
            "${'$'}u = \"https://polang.net\"\nroot = Card([Button(\"b\", @OpenUrl(${'$'}u))])",
        )
        validCases.forEach { program ->
            assertNull("应放行: $program", RenderOpenUiValidator.validateToError(program))
        }

        val invalidCases = listOf(
            Triple("Image content://", """root = Card([Image("content://media/external/images/media/101")])""", listOf("媒体路径")),
            Triple("Text content://", """root = Card([Text("content://media/1")])""", listOf("媒体路径")),
            Triple("Html media://", """root = Card([Html("<div><img src=\"media://12345\"></div>")])""", listOf("media")),
            Triple("Image named http", """root = Card([Image(src = "http://insecure.example.com/a.png")])""", listOf("https://")),
            Triple("Image positional http", "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photos\" }, [])\nroot = Card([Image(photos[0].id, 1.5, \"http://insecure.example.com/a.png\")])", listOf("Image.src", "https://")),
            Triple("Image missing photo and src", """root = Card([Image()])""", listOf("photo", "src")),
            Triple("ImageGallery http", """root = Card([ImageGallery([{src: "http://insecure.example.com/a.png"}])])""", listOf("https://")),
            Triple("VisualCardBlock bgImageSrc http", """root = Card([VisualCardBlock([{body: "封面", bgImageSrc: "http://insecure.example.com/bg.png"}])])""", listOf("bgImageSrc", "https://")),
            Triple("ListBlock image http", """root = Card([ListBlock([{title: "一", image: "http://insecure.example.com/t.png"}], "image")])""", listOf("image", "https://")),
            Triple("OpenUrl file://", """root = Card([Button("b", @OpenUrl("file:///etc/passwd"))])""", listOf("@OpenUrl 只接受 https://")),
            Triple("OpenUrl market://", """root = Card([Button("b", @OpenUrl("market://details?id=x"))])""", listOf("@OpenUrl 只接受 https://")),
            Triple("OpenUrl javascript:", """root = Card([Button("b", @OpenUrl("javascript:alert(1)"))])""", listOf("@OpenUrl 只接受 https://")),
        )
        invalidCases.forEach { (label, program, expectedTokens) ->
            val error = RenderOpenUiValidator.validateToError(program)
            assertNotNull("应拒绝 [$label]", error)
            expectedTokens.forEach { token ->
                assertTrue("[$label] 期望含 '$token'，实际：$error", error!!.contains(token))
            }
        }
    }

    @Test
    fun `quoted action expressions are rejected while bare actions pass`() {
        val quotedCases = listOf(
            """root = Card([Button("查看全部", "@OpenUrl(\"https://example.com/album\")")])""" to "裸动作表达式",
            """root = Card([Button("b", "@Run(mutation)")])""" to "动作表达式被包成了字符串",
            """root = Card([Button("b", "@Action([@Set(${'$'}a, 1)])")])""" to "动作表达式被包成了字符串",
            """root = Card([Button("b", "@Navigate(\"task_center\")")])""" to "动作表达式被包成了字符串",
        )
        quotedCases.forEach { (program, expected) ->
            val error = RenderOpenUiValidator.validateToError(program)
            assertNotNull("应拒绝: $program", error)
            assertTrue("期望含 '$expected'，实际：$error", error!!.contains(expected))
        }

        listOf(
            """root = Card([Button("b", @Run(mut))])""",
            """root = Card([Button("b", @Navigate("task_center"))])""",
        ).forEach { program ->
            assertNull("裸动作应放行: $program", RenderOpenUiValidator.validateToError(program))
        }
    }

    @Test
    fun `image bitmap cap enforces combined limit without double counting`() {
        val photosQuery = "photos = Query(\"local_handle\", { handle: \"local://scan/7f3a9b1c2d3e#photos\" }, [])\n"
        val max = RenderOpenUiValidator.MAX_IMAGE_COMPONENTS
        val gallery11 = (1..11).joinToString(", ") { i -> "{src: \"https://cos.polang.net/$i.png\"}" }
        val gallery12 = (1..12).joinToString(", ") { i -> "{src: \"https://cos.polang.net/$i.png\"}" }
        val gallery13 = (1..13).joinToString(", ") { i -> "{src: \"https://cos.polang.net/$i.png\"}" }
        val gridIds12 = (0..11).joinToString(", ") { i -> "photos[$i].id" }
        val gridIds13 = (0..12).joinToString(", ") { i -> "photos[$i].id" }

        val withinLimit = listOf(
            "Image at limit" to photosQuery + "root = Card([" + (1..max).joinToString(", ") { "Image(photos[$it].id)" } + "])",
            "gallery 12" to "root = Card([ImageGallery([$gallery12])])",
            "Image(src) not double counted" to "root = Card([Image(src = \"https://cos.polang.net/cover.png\"), ImageGallery([$gallery11])])",
            "Image(photo) not double counted" to photosQuery + "root = Card([Image(photo = photos[0].id), ImageGallery([$gallery11])])",
            "banner and bgPhoto within limit" to photosQuery + "root = Card([Banner(\"a\", photo = photos[0].id), Banner(\"b\", photo = photos[1].id), VisualCardBlock([{body: \"c\", bgPhoto: photos[2].id}])])",
            "PhotoGrid 12 alone" to photosQuery + "root = Card([PhotoGrid(photos = [$gridIds12], columns = 4)])",
        )
        withinLimit.forEach { (label, program) ->
            assertNull("限内应放行 [$label]", RenderOpenUiValidator.validateToError(program))
        }

        val overLimit = listOf(
            "Image over limit" to photosQuery + "root = Card([" + (1..(max + 1)).joinToString(", ") { "Image(photos[$it].id)" } + "])",
            "gallery 13" to "root = Card([ImageGallery([$gallery13])])",
            "Image + gallery 12" to photosQuery + "root = Card([Image(photos[0].id), ImageGallery([$gallery12])])",
            "ImageText photo 13" to photosQuery + "root = Card([" + (1..13).joinToString(", ") { "ImageText(\"t$it\", photo = photos[0].id)" } + "])",
            "bgPhoto 13" to photosQuery + "root = Card([VisualCardBlock([" + (1..13).joinToString(", ") { "{body: \"b$it\", bgPhoto: photos[0].id}" } + "])])",
            "PhotoGrid 13" to photosQuery + "root = Card([PhotoGrid(photos = [$gridIds13])])",
            "PhotoGrid 12 + AvatarRow" to photosQuery + "root = Card([PhotoGrid(photos = [$gridIds12], columns = 4), AvatarRow([{photo: photos[0].id}])])",
        )
        overLimit.forEach { (label, program) ->
            val error = RenderOpenUiValidator.validateToError(program)
            assertNotNull("超限应拒绝 [$label]", error)
            assertTrue("[$label] 期望含 '上限'，实际：$error", error!!.contains("上限"))
        }
    }

    @Test
    fun `video component validation and independent cap`() {
        val images12 = (1..12).joinToString(", ") { "Image(src = \"https://cos.polang.net/$it.png\")" }
        val videos4 = (1..4).joinToString(", ") { "Video(src = \"https://cos.polang.net/$it.mp4\")" }
        val videos5 = (1..5).joinToString(", ") { "Video(src = \"https://cos.polang.net/$it.mp4\")" }

        listOf(
            "videos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#videos\" }, [])\nroot = Card([Video(photo = videos[0].id)])",
            """root = Card([Video(src = "https://cos.polang.net/demo.mp4")])""",
            "root = Card([$images12, $videos4])",
        ).forEach { program ->
            assertNull("应放行: $program", RenderOpenUiValidator.validateToError(program))
        }

        listOf(
            Triple("missing source", """root = Card([Video(aspect = 1.5)])""", "Video 缺视频来源"),
            Triple("named non-https", """root = Card([Video(src = "http://x.com/a.mp4")])""", "公网视频地址"),
            Triple("positional non-https", "videos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#videos\" }, [])\nroot = Card([Video(videos[0].id, 1.5, \"ftp://x.com/a.mp4\")])", "Video.src 只接受 https://"),
            Triple("over cap 5", "root = Card([$videos5])", "视频 5 个超上限"),
        ).forEach { (label, program, expected) ->
            val error = RenderOpenUiValidator.validateToError(program)
            assertNotNull("应拒绝 [$label]", error)
            assertTrue("[$label] 期望含 '$expected'，实际：$error", error!!.contains(expected))
        }
    }

    @Test
    fun `lintComposition checks display, button, html escape hatch, and actionLabel rules`() {
        val cleanCases = listOf(
            "4 DISPLAY" to "root = Card([" + (1..4).joinToString(", ") { "Text(\"$it\", \"DISPLAY\")" } + "])",
            "3 Button" to "root = Card([" + (1..3).joinToString(", ") { "Button(\"b$it\")" } + "])",
            "literals ignored" to """root = Card([Text("Button 是按钮组件，DISPLAY 是大数字"), Button("确定")])""",
            "no Html" to "root = Card([Text(\"标题\", \"HEADLINE\")])",
            "Html in literal" to """root = Card([Text("Html( 是沙箱逃生舱组件")])""",
            "wired CardHeader" to "root = Card([CardHeader(\"最近月份\", actionLabel = \"查看全部\", action = @ToAssistant(\"查看全部 最近月份\"))])",
            "wired ListItem" to "root = Card([ListItem(\"行\", actionLabel = \"查看\", action = @ToAssistant(\"查看 行\"))])",
            "wired ListBlock" to "root = Card([ListBlock([{title: \"行\", actionLabel: \"查看\", action: @ToAssistant(\"查看 行\")}])])",
        )
        cleanCases.forEach { (label, program) ->
            assertEquals("不应警告 [$label]", emptyList<String>(), RenderOpenUiValidator.lintComposition(program))
        }

        val fiveDisplay = "root = Card([" + (1..5).joinToString(", ") { "Text(\"$it\", \"DISPLAY\")" } + "])"
        val fourButtons = "root = Card([" + (1..4).joinToString(", ") { "Button(\"b$it\")" } + "])"
        val htmlCard = "root = Card([Html(\"<p>hi</p>\")])"

        assertTrue(RenderOpenUiValidator.lintComposition(fiveDisplay).single().contains("DISPLAY"))
        assertNull(RenderOpenUiValidator.validateToError(fiveDisplay))
        assertTrue(RenderOpenUiValidator.lintComposition(fourButtons).single().contains("Button"))
        assertEquals(2, RenderOpenUiValidator.lintComposition("root = Card([" + (1..5).joinToString(", ") { "Text(\"$it\", \"DISPLAY\")" } + ", " + (1..4).joinToString(", ") { "Button(\"b$it\")" } + "])").size)
        assertTrue(RenderOpenUiValidator.lintComposition(htmlCard).single().contains("Html escape-hatch used"))
        assertNull(RenderOpenUiValidator.validateToError(htmlCard))

        listOf(
            "root = Card([CardHeader(\"最近月份\", actionLabel = \"查看全部\")])",
            "root = Card([ListItem(\"行\", icon = \"photo\", actionLabel = \"查看\")])",
            "root = Card([ListBlock([{title: \"行\", actionLabel: \"查看\"}])])",
        ).forEach { bare ->
            assertEquals("缺 action 应警告: $bare", 1, RenderOpenUiValidator.lintComposition(bare).size)
        }
    }

    @Test
    fun `validateProgramToError applies normalize-first and layout gate with turn-native wording`() {
        val invalid = RenderOpenUiValidator.validateProgramToError("这是一段没有 root 的纯文本")
        assertNotNull(invalid)
        assertTrue(invalid!!.contains("缺 root"))
        assertTrue("错误文案仍是工具口径: $invalid", invalid.contains("重新输出完整程序"))

        assertNull(RenderOpenUiValidator.validateProgramToError("root = Card([Text(\"标题\", \"HEADLINE\")])"))

        val layoutBad = "root = Card([Grid([Image(photos[0].id), Image(photos[1].id)], columns = 2)])"
        val layoutError = RenderOpenUiValidator.validateProgramToError(layoutBad)
        assertNotNull(layoutError)
        assertTrue("实际：$layoutError", layoutError!!.contains("重新输出完整程序"))
        assertTrue("实际：$layoutError", !layoutError.contains("render_ui_openui"))

        val spacers = (1..9_500).joinToString(", ") { "Spacer(\"xs\")" }
        val raw = "root = Column([$spacers])"
        assertTrue(raw.length > RenderOpenUiValidator.MAX_PROGRAM_LENGTH)
        assertTrue(RenderOpenUiValidator.validateToError(raw, turnNative = true)!!.contains("超长"))
        assertTrue(OpenUiLayoutNormalizer.normalize(raw).length <= RenderOpenUiValidator.MAX_PROGRAM_LENGTH)
        assertNull(RenderOpenUiValidator.validateProgramToError(raw))
    }

    @Test
    fun `huge literals survive validation and lint without stack overflow`() {
        val hugeHtml = hugeHtmlProgram(60_000)
        assertNull(RenderOpenUiValidator.validateToError(hugeHtml))
        assertNull(RenderOpenUiValidator.validateProgramToError(hugeHtml))

        val withViolation = hugeHtmlProgram(40_000) + "\nicon = Icon(\"notAnIcon\")"
        val error = RenderOpenUiValidator.validateToError(withViolation)
        assertNotNull(error)
        assertTrue("实际：$error", error!!.contains("notAnIcon"))

        val bigText = "长".repeat(20_000)
        val texts = (1..5).joinToString(", ") { "Text(\"$bigText\", \"DISPLAY\")" }
        assertTrue(RenderOpenUiValidator.lintComposition("root = Card([$texts])").any { it.contains("DISPLAY") })
    }

    @Test
    fun `followup bar validates item count, types, actions, label width, and lint decoupling`() {
        val validCases = listOf(
            "3 items" to """root = Column([Markdown("整理建议"), FollowupBar([Button("挑最佳镜头", @ToAssistant("从上周的照片里挑出最佳镜头")), Button("按场景分组", @ToAssistant("把上周的照片按场景分组")), Button("找出废片", @ToAssistant("找出上周照片里可以删掉的废片"))])])""",
            "wrapped Action" to """root = FollowupBar([Button("a", Action([@ToAssistant("a")]))])""",
            "12 cjk chars" to "root = FollowupBar([Button(\"把上周照片按场景分组整理\", @ToAssistant(\"从上周的照片里挑出最佳镜头并把它们整理成一个精选相册\"))])",
            "latin 1 unit" to """root = FollowupBar([Button("Pick best shots", @ToAssistant("Pick the best shots from last week"))])""",
            "24 latin units" to """root = FollowupBar([Button("${"A".repeat(24)}", @ToAssistant("x"))])""",
            "literal @Navigate" to """root = FollowupBar([Button("@Navigate是啥", @ToAssistant("解释 @Navigate 动作的用法"))])""",
            "variable ref items" to "followups = [Button(\"a\", @ToAssistant(\"a\")), Button(\"b\", @ToAssistant(\"b\"))]\nroot = FollowupBar(followups)",
        )
        validCases.forEach { (label, program) ->
            assertTrue("应放行 [$label]：${RenderOpenUiValidator.validate(program)}", RenderOpenUiValidator.validate(program).isEmpty())
        }

        val cjk13 = "一二三四五六七八九十一二三"
        val invalidCases = listOf(
            Triple("more than 3", """root = FollowupBar([Button("a", @ToAssistant("a")), Button("b", @ToAssistant("b")), Button("c", @ToAssistant("c")), Button("d", @ToAssistant("d"))])""", listOf("FollowupBar", "3")),
            Triple("non ToAssistant", """root = FollowupBar([Button("去相册", @Navigate("gallery"))])""", listOf("FollowupBar", "@ToAssistant")),
            Triple("mixed @Run", """root = FollowupBar([Button("a", @ToAssistant("a")), Button("b", @Run("x"))])""", listOf("FollowupBar", "@Run")),
            Triple("non-Button item", """root = FollowupBar([Text("x")])""", listOf("FollowupBar", "须为 Button")),
            Triple("overlong positional CJK", "root = FollowupBar([Button(\"$cjk13\", @ToAssistant(\"$cjk13\"))])", listOf("FollowupBar", "12", "宽度 26")),
            Triple("overlong named CJK", "root = FollowupBar([Button(label = \"$cjk13\", action = @ToAssistant(\"$cjk13\"))])", listOf("FollowupBar", "12")),
            Triple("25 latin units", """root = FollowupBar([Button("${"A".repeat(25)}", @ToAssistant("x"))])""", listOf("FollowupBar", "宽度 25")),
            Triple("32 latin units", """root = FollowupBar([Button("A very long English label here!!", @ToAssistant("x"))])""", listOf("FollowupBar", "宽度 32")),
        )
        invalidCases.forEach { (label, program, expectedTokens) ->
            val violations = RenderOpenUiValidator.validate(program)
            assertTrue("应拒绝 [$label]，实际：$violations", violations.any { v -> expectedTokens.all { v.contains(it) } })
        }

        // Mixed list lacking action: only offending item flagged
        val mixedViolations = RenderOpenUiValidator.validate("""root = FollowupBar([Button("a", @ToAssistant("a")), Button("b")])""")
        assertTrue(mixedViolations.any { it.contains("FollowupBar") && it.contains("「b」") })
        assertTrue(mixedViolations.none { it.contains("「a」") })

        // Lint decoupling: FollowupBar buttons excluded, card buttons still counted
        val decoupled = """root = Card([Button("a", @Run("x")), Button("b", @Run("y")), Button("c", @Run("z")), FollowupBar([Button("f1", @ToAssistant("f1")), Button("f2", @ToAssistant("f2")), Button("f3", @ToAssistant("f3"))])])"""
        assertTrue(RenderOpenUiValidator.lintComposition(decoupled).isEmpty())
        val fourCardButtons = """root = Card([Button("a", @Run("x")), Button("b", @Run("y")), Button("c", @Run("z")), Button("d", @Run("w")), FollowupBar([Button("一个比较长的追问标签", @ToAssistant("一个比较长的追问选项全文"))])])"""
        assertTrue(RenderOpenUiValidator.lintComposition(fourCardButtons).any { it.contains("Button 4 个超建议上限") })
    }
}
