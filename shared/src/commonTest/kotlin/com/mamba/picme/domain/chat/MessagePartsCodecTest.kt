package com.mamba.picme.domain.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.mamba.picme.domain.chat.openui.OpenUiContract

/**
 * [MessagePartsCodec] round-trip 与容错（spec §12 JVM 单测：序列化 round-trip）。
 *
 * 同时充当 parts 模型不可变性 smoke：全部子类型为 data class（structural equality），
 * round-trip 后等值即证明深度值语义成立。
 */
class MessagePartsCodecTest {

    @Test
    fun `empty list round-trips`() {
        assertEquals(emptyList(), MessagePartsCodec.decode(MessagePartsCodec.encode(emptyList())))
    }

    @Test
    fun `text part round-trips`() {
        val parts = listOf(MessagePart.Text("p0", "你好 **世界**", PartState.DONE))
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `text part streaming state round-trips`() {
        val parts = listOf(MessagePart.Text("p0", "流式中", PartState.STREAMING))
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `chart part round-trips`() {
        val parts = listOf(MessagePart.Chart("p0", "<svg><rect/></svg>"))
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `html card part carries display metadata`() {
        val parts = listOf(
            MessagePart.HtmlCard(
                partId = "p0",
                html = "<html><body>hi</body></html>",
                meta = HtmlCardMeta(
                    display = "fullpage",
                    displayMode = HtmlCardDisplayMode.FULLPAGE,
                    measuredHeightPx = 640,
                    summary = "周报卡片",
                ),
            ),
        )
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `task card part round-trips with engineer state`() {
        val task = EngineerTaskState(
            taskId = "t-1",
            sourceText = "修复编译错误",
            sid = "abc123def456",
            status = EngineerTaskStatus.AWAITING_DELIVER,
            stage = "交付审批",
            recentStages = listOf("编辑", "编译"),
            turns = 3,
            costCents = 42,
            startedAtMs = 1000L,
            updatedAtMs = 2000L,
            fileChangeCount = 2,
            truncatedReason = null,
            errorSummary = null,
            resultSummary = "全部通过",
            resolution = EngineerTaskResolution.DELIVERED,
            deliverBranch = "feat/x",
        )
        val parts = listOf(
            MessagePart.TaskCard(
                partId = "p0",
                toolCallId = "t-1",
                state = ToolPartState.APPROVAL_REQUESTED,
                task = task,
            ),
        )
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `image and edit result parts round-trip`() {
        val parts = listOf(
            MessagePart.Image("p0", ref = "/data/img/1.jpg", saved = true),
            MessagePart.EditResult(
                partId = "p1",
                ref = "content://m/9",
                description = "已提亮",
                suggestions = listOf("再亮一点", "微调"),
                saved = false,
            ),
        )
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `optimize candidates part round-trips`() {
        val group = OptimizeCandidateGroup(
            sourceImageUri = "content://m/1",
            scene = "人像",
            recommendedIndex = 1,
            candidates = listOf(
                OptimizeCandidateGroup.Candidate("清新", "/tmp/c0.jpg", 7.5f, rejected = false),
                OptimizeCandidateGroup.Candidate("胶片", "/tmp/c1.jpg", null, rejected = true),
            ),
            usedFingerprints = listOf("fp1"),
            drawIndex = 2,
        )
        val parts = listOf(MessagePart.OptimizeCandidates("p0", group))
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `openui card part round-trips with lang version and null default`() {
        // 协议版本协商（OpenUiContract.LANG_VERSION）：done 帧 lang_version 落 part 持久化；
        // null 默认 = 旧 server / 旧 partsJson 双向兼容
        val withVersion = listOf(
            MessagePart.OpenUiCard(
                partId = "p0",
                program = "root = Card([])",
                fallbackSummary = "摘要",
                viewState = "selected=a",
                langVersion = OpenUiContract.LANG_VERSION,
            ),
        )
        assertEquals(withVersion, decode(encode(withVersion)))

        val withoutVersion = listOf(
            MessagePart.OpenUiCard(partId = "p0", program = "root = Card([])", fallbackSummary = "摘要"),
        )
        assertEquals(withoutVersion, decode(encode(withoutVersion)))
        assertNull(decode(encode(withoutVersion))!![0].let { part -> (part as MessagePart.OpenUiCard).langVersion })

        // 旧版本写入的 JSON（无 lang_version 字段）解码落默认值 null
        val legacyJson =
            """[{"type":"data_genui_program","partId":"p0","program":"root = Card([])","fallbackSummary":"s"}]"""
        val legacy = decode(legacyJson)!!.single() as MessagePart.OpenUiCard
        assertNull(legacy.langVersion)
    }

    @Test
    fun `cleanup report part round trips with category counts`() {
        // AI 清理回联战报（Agent 清理 spec §9，2026-11-29）：端侧生成的 data part，
        // byCategory 键 = CleanupCategory.name；归类 DATA、不回灌 LLM
        val withCounts = listOf(
            MessagePart.CleanupReport(
                partId = "p0",
                planId = "plan-1",
                freedBytes = 123_456_789L,
                trashedCount = 5,
                selectedCount = 6,
                byCategory = mapOf("EXACT_DUP" to 4, "APP_NOISE" to 1),
                completedAt = 99L,
            ),
        )
        assertEquals(withCounts, decode(encode(withCounts)))
        assertEquals(PartCategory.DATA, withCounts.single().category)

        // 默认空 byCategory 不写出（encodeDefaults=false），解码回填默认值
        val bare = listOf(
            MessagePart.CleanupReport(
                partId = "p0",
                planId = "plan-2",
                freedBytes = 0L,
                trashedCount = 0,
                selectedCount = 0,
                completedAt = 1L,
            ),
        )
        assertEquals(bare, decode(encode(bare)))
    }

    @Test
    fun `cleanup plan part round trips with plan id and notice`() {
        // AI 清理方案摘要卡（Agent 清理 spec §10，对话路径 C1）：part 只存 planId（数字由卡片实时读方案）；
        // notice 非空 = 后台慢路径的结局通知卡，此时 planId 为空串。归类 DATA、不回灌 LLM
        val parts = listOf(
            MessagePart.CleanupPlan(partId = "p0", planId = "plan-1"),
            MessagePart.CleanupPlan(partId = "p0", planId = "", notice = CleanupPlanNotice.FAILED),
        )
        assertEquals(parts, decode(encode(parts)))
        assertEquals(PartCategory.DATA, parts.first().category)
    }

    @Test
    fun `browser live part round-trips`() {
        val parts = listOf(
            MessagePart.BrowserLive(
                partId = "call-1",
                sessionId = "s-1",
                state = ToolPartState.OUTPUT_AVAILABLE,
                currentUrl = "https://example.com",
                pageTitle = "Example",
                frameJpegBase64 = "anFk",
                actions = listOf(BrowserActionEntry("打开 example.com"), BrowserActionEntry("点击 价格")),
                actionCount = 2,
                resultSummary = "已查到价格",
            ),
        )
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `reasoning part round-trips`() {
        // 值域终态新增（2026-11-08）：思考链一等 part，两态流式口径同 Text
        val parts = listOf(
            MessagePart.Reasoning("p0", "先查时间范围再过滤人脸", PartState.DONE),
            MessagePart.Reasoning("p1", "流式思考中", PartState.STREAMING),
        )
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `source parts round-trip`() {
        // 值域终态新增（2026-11-08）：web_search 引用 + 文档引用（预留）
        val parts = listOf(
            MessagePart.SourceUrl(
                partId = "p0",
                sourceId = "src-1",
                url = "https://example.com/article",
                title = "示例文章",
            ),
            MessagePart.SourceUrl(partId = "p1", sourceId = "src-2", url = "https://example.com", title = null),
            MessagePart.SourceDocument(
                partId = "p2",
                sourceId = "doc-1",
                mediaType = "application/pdf",
                title = "季度报告",
                filename = "report.pdf",
            ),
        )
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `decode returns null for blank or malformed json`() {
        assertNull(MessagePartsCodec.decode(null))
        assertNull(MessagePartsCodec.decode(""))
        assertNull(MessagePartsCodec.decode("   "))
        assertNull(MessagePartsCodec.decode("not-json"))
        assertNull(MessagePartsCodec.decode("""{"unexpected":"object"}"""))
    }

    @Test
    fun `decode falls back to Tombstone part for future discriminator`() {
        // 前向兼容兜底钉（值域终态 spec §5）：伪造未来鉴别值 data_future_x 原位落
        // Tombstone 占位（originalType 保留原值）——不再整条 null 拖垮同消息其它
        // part；原始 payload 留在 partsJson 原文，升级新版本后同一行自动恢复为正式卡片
        val parts = assertNotNull(MessagePartsCodec.decode("""[{"type":"data_future_x","partId":"p0"}]"""))
        assertEquals(listOf(MessagePart.Tombstone("p0", originalType = "data_future_x")), parts)
    }

    @Test
    fun `decode isolates unknown part without dropping siblings`() {
        // part 级细粒度兜底：未知/损坏 part 不穿透、不拖垮同消息其它 part，块序保住
        val partsJson = """
            [
              {"type":"text","partId":"p0","markdown":"前文","state":"DONE"},
              {"type":"tool_video_edit","partId":"p1","videoUri":"v.mp4","fallbackSummary":"视频编辑结果"},
              {"type":"text","partId":"p2","markdown":"后文","state":"DONE"}
            ]
        """.trimIndent()
        val parts = assertNotNull(MessagePartsCodec.decode(partsJson))
        assertEquals(3, parts.size)
        assertEquals(MessagePart.Text("p0", "前文", PartState.DONE), parts[0])
        assertEquals(
            MessagePart.Tombstone("p1", originalType = "tool_video_edit", summary = "视频编辑结果"),
            parts[1],
        )
        assertEquals(MessagePart.Text("p2", "后文", PartState.DONE), parts[2])
    }

    @Test
    fun `decode falls back to Tombstone for corrupted known part`() {
        // 已知类型字段损坏（markdown 缺失）：同样原位 Tombstone，不拖垮整条消息
        val partsJson = """
            [
              {"type":"text","partId":"p0","state":"DONE"},
              {"type":"text","partId":"p1","markdown":"存活","state":"DONE"}
            ]
        """.trimIndent()
        val parts = assertNotNull(MessagePartsCodec.decode(partsJson))
        assertEquals(2, parts.size)
        assertEquals(MessagePart.Tombstone("p0", originalType = "text"), parts[0])
        assertEquals(MessagePart.Text("p1", "存活", PartState.DONE), parts[1])
    }

    @Test
    fun `tombstone part synthesizes partId from index when missing`() {
        val parts = assertNotNull(MessagePartsCodec.decode("""[{"type":"future_part"}]"""))
        assertEquals(MessagePart.Tombstone("p0", originalType = "future_part"), parts.single())
    }

    @Test
    fun `decode tolerates pathological non-primitive type value`() {
        // 病态 payload（type 为数组/对象）：as? 安全形态不抛，落 Tombstone
        val parts = assertNotNull(MessagePartsCodec.decode("""[{"type":["x"],"partId":"p0"}]"""))
        assertEquals(MessagePart.Tombstone("p0", originalType = "unknown"), parts.single())
    }

    @Test
    fun `tombstone part round-trips through encode`() {
        // 幂等：Tombstone 自身是合法鉴别值（防意外持久化后再读炸）；
        // 生产写路径永不产生 Tombstone（读时投影，原始 payload 保留）
        val parts = listOf(MessagePart.Tombstone("p0", originalType = "tool_future", summary = "摘要"))
        assertEquals(parts, decode(encode(parts)))
    }

    @Test
    fun `decode tolerates unknown fields on known part`() {
        // 前向兼容：新版本字段被忽略，其余字段正常还原
        val decoded = MessagePartsCodec.decode(
            """[{"type":"text","partId":"p0","markdown":"hi","futureField":123}]""",
        )
        assertNotNull(decoded)
        assertEquals(listOf(MessagePart.Text("p0", "hi", PartState.DONE)), decoded)
    }

    @Test
    fun `legacy data_ui value falls to Tombstone without text promotion`() {
        // A2UI legacy 机器出清（2026-11-08 值域终态）：`data_ui` 不再显式拦截提升
        // fallbackSummary 为 Text——未知/退役鉴别值统一走 Tombstone 兜底
        //（可读摘要仍提升进 summary 字段）
        val partsJson = """
            [
              {"type":"text","partId":"p0","markdown":"前后的文本","state":"DONE"},
              {"type":"data_ui","partId":"p1","surfaceId":"s1","messagesJson":"[]","fallbackSummary":"3 月的照片统计"},
              {"type":"data_genui_program","partId":"p2","program":"root = Markdown(\"hi\")","fallbackSummary":"卡"}
            ]
        """.trimIndent()
        val parts = assertNotNull(MessagePartsCodec.decode(partsJson))
        assertEquals(3, parts.size)
        assertEquals(MessagePart.Tombstone("p1", originalType = "data_ui", summary = "3 月的照片统计"), parts[1])
        assertIs<MessagePart.OpenUiCard>(parts[2])
    }

    @Test
    fun `legacy data_ui without summary falls to bare Tombstone`() {
        // 旧断言（提升 fallbackSummary → Text）随墓碑拦截删除改写：摘要缺失落裸 Tombstone
        val partsJson =
            """[{"type":"data_ui","partId":"p1","surfaceId":"s","messagesJson":"[]","fallbackSummary":""}]"""
        val parts = assertNotNull(MessagePartsCodec.decode(partsJson))
        assertEquals(
            MessagePart.Tombstone("p1", originalType = "data_ui", summary = null),
            parts.single(),
        )
    }

    @Test
    fun `legacy data_ui without partId defaults to p0`() {
        val partsJson = """[{"type":"data_ui","fallbackSummary":"x"}]"""
        val parts = assertNotNull(MessagePartsCodec.decode(partsJson))
        assertEquals(
            MessagePart.Tombstone("p0", originalType = "data_ui", summary = "x"),
            parts.single(),
        )
    }

    @Test
    fun `encode uses category taxonomy type discriminator`() {
        val encoded = encode(listOf(MessagePart.Chart("p0", "<svg/>")))
        assertTrue(""""type":"tool_chart"""" in encoded, encoded)
        assertTrue(""""partId":"p0"""" in encoded, encoded)
    }

    @Test
    fun `sealed descriptor locks the 16-value terminal taxonomy`() {
        // kotlinx.serialization 1.10.0 起 sealed 描述符为 {type, value} 两元素包装，
        // 子类描述符收纳在 "value"（CONTEXTUAL kotlinx.serialization.Sealed<...>）内层——
        // 外层 elementsCount 恒为 2，须下沉一层枚举子类 @SerialName。
        // 10→13（2026-11-08 值域终态）：+reasoning/source_url/source_document 三新 part；
        // `unsupported` 随转正改名 `tombstone`；`data_ui_openui` 改名 `data_genui_program`
        //（命名规约第 2 条「禁嵌实现技术名」首次执行）。
        // 13→14（2026-11-29 Agent 清理 M2 Task 10）：+`data_cleanup_report`（AI 清理回联战报卡，data 类）。
        // 14→15（2026-11-29 Agent 清理 M2 对话路径 C1）：+`data_cleanup_plan`（AI 清理方案摘要卡，data 类）。
        // 15→16（2026-12-12 MCP Apps）：+`tool_interactive_app`（外部交互 App，tool 类）。
        val sealed = MessagePart.serializer().descriptor.getElementDescriptor(1)
        assertEquals(16, sealed.elementsCount)
        val serialNames = (0 until sealed.elementsCount)
            .map { sealed.getElementDescriptor(it).serialName }
            .toSet()
        assertEquals(
            setOf(
                "text", "image",
                "reasoning",
                "tool_chart", "tool_html", "tool_task", "tool_image_edit", "tool_browser", "tool_interactive_app",
                "data_optimize_candidates", "data_genui_program", "data_cleanup_report", "data_cleanup_plan",
                "source_url", "source_document",
                // 兜底鉴别值（读时投影，永不出现于生产写路径；归类 DATA 但不携前缀——
                // 同旧 `unsupported` 先例的约定外保留值）
                "tombstone",
            ),
            serialNames,
        )
    }

    @Test
    fun `serial name prefix matches declared category`() {
        // wireName 钉桩：category → 线格式命名空间（content/reasoning/tool/data/source），
        // 与 type 前缀约定对应（content/reasoning 类 bare 无前缀）
        assertEquals(
            listOf("content", "reasoning", "tool", "data", "source"),
            PartCategory.entries.map { it.wireName },
        )
        val parts: List<MessagePart> = listOf(
            MessagePart.Text("p0", "hi"),
            MessagePart.Reasoning("p0", "思考"),
            MessagePart.Image("p0", ref = "u"),
            MessagePart.Chart("p0", svg = "<svg/>"),
            MessagePart.HtmlCard("p0", html = "<html/>"),
            MessagePart.TaskCard(
                "p0",
                toolCallId = "t",
                state = ToolPartState.OUTPUT_AVAILABLE,
                task = EngineerTaskState(taskId = "t", sourceText = "做", startedAtMs = 0L, updatedAtMs = 0L),
            ),
            MessagePart.EditResult("p0", description = "已提亮"),
            MessagePart.BrowserLive("p0", sessionId = "s"),
            MessagePart.OptimizeCandidates(
                "p0",
                OptimizeCandidateGroup(
                    sourceImageUri = "u",
                    scene = "s",
                    recommendedIndex = 0,
                    drawIndex = 1,
                    candidates = emptyList(),
                    usedFingerprints = emptyList(),
                ),
            ),
            MessagePart.SourceUrl("p0", sourceId = "src-1", url = "https://example.com"),
            MessagePart.SourceDocument("p0", sourceId = "doc-1", mediaType = "application/pdf", title = "报告"),
            MessagePart.CleanupReport("p0", "plan-1", 10L, 2, 3, completedAt = 1L),
            MessagePart.CleanupPlan("p0", "plan-1"),
        )
        parts.forEach { part ->
            val json = MessagePartsCodec.encode(listOf(part))
            val expectedPrefix = when (part.category) {
                PartCategory.CONTENT, PartCategory.REASONING -> null
                PartCategory.TOOL -> "\"type\":\"tool_"
                PartCategory.DATA -> "\"type\":\"data_"
                PartCategory.SOURCE -> "\"type\":\"source_"
            }
            if (expectedPrefix != null) assertTrue(json.contains(expectedPrefix), "$json should carry prefix for $part")
            // bare 类（content/reasoning）反锁：不得带保留前缀
            if (part.category == PartCategory.CONTENT || part.category == PartCategory.REASONING) {
                assertTrue(
                    !json.contains("\"type\":\"tool_") &&
                        !json.contains("\"type\":\"data_") &&
                        !json.contains("\"type\":\"source_"),
                )
            }
            // category 是纯代码面属性：getter-only 无后备字段，不得泄漏进线格式
            assertFalse(json.contains("category"), "$json must not carry category field")
        }
    }

    @Test
    fun `part lists are deeply immutable value snapshots`() {
        val original = listOf(MessagePart.Text("p0", "a", PartState.DONE))
        val copy = original.map { part -> (part as MessagePart.Text).copy(markdown = "b") }
        // data class 值语义：copy 不污染原列表元素
        assertEquals("a", (original[0] as MessagePart.Text).markdown)
        assertEquals("b", (copy[0] as MessagePart.Text).markdown)
    }

    private fun encode(parts: List<MessagePart>): String = MessagePartsCodec.encode(parts)

    private fun decode(json: String): List<MessagePart>? = MessagePartsCodec.decode(json)
}
