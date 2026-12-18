package com.mamba.picme.domain.chat

import com.mamba.picme.domain.chat.openui.OpenUiContract
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [MessagePartsCodec] round-trip、前向兼容 Tombstone 兜底与 18 态分类线格式契约。
 */
class MessagePartsCodecTest {

    @Test
    fun `all message part types round-trip with deep structural equality`() {
        val cases: List<List<MessagePart>> = listOf(
            emptyList(),
            listOf(MessagePart.Text("p0", "你好 **世界**", PartState.DONE)),
            listOf(MessagePart.Text("p0", "流式中", PartState.STREAMING)),
            listOf(MessagePart.Chart("p0", "<svg><rect/></svg>")),
            listOf(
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
            ),
            listOf(
                MessagePart.TaskCard(
                    partId = "p0",
                    toolCallId = "t-1",
                    state = ToolPartState.APPROVAL_REQUESTED,
                    task = EngineerTaskState(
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
                    ),
                ),
            ),
            listOf(
                MessagePart.Image("p0", ref = "/data/img/1.jpg", saved = true),
                MessagePart.EditResult(
                    partId = "p1",
                    ref = "content://m/9",
                    description = "已提亮",
                    suggestions = listOf("再亮一点", "微调"),
                    saved = false,
                ),
            ),
            listOf(
                MessagePart.OptimizeCandidates(
                    "p0",
                    OptimizeCandidateGroup(
                        sourceImageUri = "content://m/1",
                        scene = "人像",
                        recommendedIndex = 1,
                        candidates = listOf(
                            OptimizeCandidateGroup.Candidate("清新", "/tmp/c0.jpg", 7.5f, rejected = false),
                            OptimizeCandidateGroup.Candidate("胶片", "/tmp/c1.jpg", null, rejected = true),
                        ),
                        usedFingerprints = listOf("fp1"),
                        drawIndex = 2,
                    ),
                ),
            ),
            listOf(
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
            ),
            listOf(
                MessagePart.Reasoning("p0", "先查时间范围再过滤人脸", PartState.DONE),
                MessagePart.Reasoning("p1", "流式思考中", PartState.STREAMING),
            ),
            listOf(
                MessagePart.SourceUrl("p0", sourceId = "src-1", url = "https://example.com/article", title = "示例文章"),
                MessagePart.SourceUrl("p1", sourceId = "src-2", url = "https://example.com", title = null),
                MessagePart.SourceDocument("p2", sourceId = "doc-1", mediaType = "application/pdf", title = "季度报告", filename = "report.pdf"),
            ),
            listOf(
                MessagePart.ArtifactRef(
                    partId = "p0",
                    artifactId = "artifact-1",
                    revisionId = "revision-1",
                    fallbackSummary = "103 张北京照片",
                    presentationHint = "NATIVE_PHOTO_GRID",
                ),
            ),
            listOf(MessagePart.Tombstone("p0", originalType = "tool_future", summary = "摘要")),
        )
        for (parts in cases) {
            assertEquals(parts, decode(encode(parts)), "round-trip failed for $parts")
        }
    }

    @Test
    fun `openui and cleanup data parts round-trip with defaults and legacy compatibility`() {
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

        val withoutVersion = listOf(MessagePart.OpenUiCard(partId = "p0", program = "root = Card([])", fallbackSummary = "摘要"))
        assertEquals(withoutVersion, decode(encode(withoutVersion)))
        val legacyJson = """[{"type":"data_genui_program","partId":"p0","program":"root = Card([])","fallbackSummary":"s"}]"""
        assertNull((decode(legacyJson)!!.single() as MessagePart.OpenUiCard).langVersion)

        val cleanupParts: List<MessagePart> = listOf(
            MessagePart.CleanupReport(
                partId = "p0",
                planId = "plan-1",
                freedBytes = 123_456_789L,
                trashedCount = 5,
                selectedCount = 6,
                byCategory = mapOf("EXACT_DUP" to 4, "APP_NOISE" to 1),
                completedAt = 99L,
            ),
            MessagePart.CleanupReport(partId = "p1", planId = "plan-2", freedBytes = 0L, trashedCount = 0, selectedCount = 0, completedAt = 1L),
            MessagePart.CleanupPlan(partId = "p2", planId = "plan-1"),
            MessagePart.CleanupPlan(partId = "p3", planId = "", notice = CleanupPlanNotice.FAILED),
            MessagePart.CleanupReminder(
                partId = "p4",
                cycleId = "2026-W51",
                candidateCount = 12,
                reclaimBytes = 1024L,
                topSources = listOf("WECHAT", "WHATSAPP"),
                analyzedAt = 123L,
            ),
        )
        assertEquals(cleanupParts, decode(encode(cleanupParts)))
        assertTrue(cleanupParts.all { it.category == PartCategory.DATA })
    }

    @Test
    fun `artifact ref omits optional presentation hint and retains fallback summary`() {
        val part = MessagePart.ArtifactRef("p0", "a1", "r1", "摘要")
        val encoded = MessagePartsCodec.encode(listOf(part))
        assertFalse(encoded.contains("presentationHint"))
        assertEquals(listOf(part), decode(encoded))
        assertTrue(encoded.contains("data_artifact"))
        assertTrue(encoded.contains("fallbackSummary"))
    }

    @Test
    fun `decode returns null for blank or malformed json`() {
        for (input in listOf(null, "", "   ", "not-json", """{"unexpected":"object"}""")) {
            assertNull(MessagePartsCodec.decode(input), "expected null for $input")
        }
    }

    @Test
    fun `decode isolates unknown corrupted or pathological parts as Tombstone`() {
        val unknownAndSiblings = """
            [
              {"type":"text","partId":"p0","markdown":"前文","state":"DONE"},
              {"type":"tool_video_edit","partId":"p1","videoUri":"v.mp4","fallbackSummary":"视频编辑结果"},
              {"type":"text","partId":"p2","markdown":"后文","state":"DONE"}
            ]
        """.trimIndent()
        assertEquals(
            listOf(
                MessagePart.Text("p0", "前文", PartState.DONE),
                MessagePart.Tombstone("p1", originalType = "tool_video_edit", summary = "视频编辑结果"),
                MessagePart.Text("p2", "后文", PartState.DONE),
            ),
            assertNotNull(MessagePartsCodec.decode(unknownAndSiblings)),
        )

        val corrupted = """[{"type":"text","partId":"p0","state":"DONE"},{"type":"text","partId":"p1","markdown":"存活","state":"DONE"}]"""
        assertEquals(
            listOf(
                MessagePart.Tombstone("p0", originalType = "text"),
                MessagePart.Text("p1", "存活", PartState.DONE),
            ),
            assertNotNull(MessagePartsCodec.decode(corrupted)),
        )

        val singleCases = listOf(
            """[{"type":"data_future_x","partId":"p0"}]""" to MessagePart.Tombstone("p0", originalType = "data_future_x"),
            """[{"type":"future_part"}]""" to MessagePart.Tombstone("p0", originalType = "future_part"),
            """[{"type":["x"],"partId":"p0"}]""" to MessagePart.Tombstone("p0", originalType = "unknown"),
        )
        for ((json, expected) in singleCases) {
            assertEquals(expected, assertNotNull(MessagePartsCodec.decode(json)).single(), json)
        }
    }

    @Test
    fun `decode tolerates unknown fields and maps legacy data_ui to Tombstone`() {
        assertEquals(
            listOf(MessagePart.Text("p0", "hi", PartState.DONE)),
            assertNotNull(MessagePartsCodec.decode("""[{"type":"text","partId":"p0","markdown":"hi","futureField":123}]""")),
        )

        val legacyMixed = """
            [
              {"type":"text","partId":"p0","markdown":"前后的文本","state":"DONE"},
              {"type":"data_ui","partId":"p1","surfaceId":"s1","messagesJson":"[]","fallbackSummary":"3 月的照片统计"},
              {"type":"data_genui_program","partId":"p2","program":"root = Markdown(\"hi\")","fallbackSummary":"卡"}
            ]
        """.trimIndent()
        val mixedParts = assertNotNull(MessagePartsCodec.decode(legacyMixed))
        assertEquals(MessagePart.Tombstone("p1", originalType = "data_ui", summary = "3 月的照片统计"), mixedParts[1])
        assertIs<MessagePart.OpenUiCard>(mixedParts[2])

        assertEquals(
            MessagePart.Tombstone("p1", originalType = "data_ui", summary = null),
            assertNotNull(MessagePartsCodec.decode("""[{"type":"data_ui","partId":"p1","surfaceId":"s","messagesJson":"[]","fallbackSummary":""}]""")).single(),
        )
        assertEquals(
            MessagePart.Tombstone("p0", originalType = "data_ui", summary = "x"),
            assertNotNull(MessagePartsCodec.decode("""[{"type":"data_ui","fallbackSummary":"x"}]""")).single(),
        )
    }

    @Test
    fun `sealed descriptor locks the 18-value terminal taxonomy`() {
        val sealed = MessagePart.serializer().descriptor.getElementDescriptor(1)
        assertEquals(18, sealed.elementsCount)
        val serialNames = (0 until sealed.elementsCount)
            .map { sealed.getElementDescriptor(it).serialName }
            .toSet()
        assertEquals(
            setOf(
                "text", "image", "reasoning",
                "tool_chart", "tool_html", "tool_task", "tool_image_edit", "tool_browser", "tool_interactive_app",
                "data_optimize_candidates", "data_genui_program", "data_cleanup_report", "data_cleanup_plan", "data_cleanup_reminder", "data_artifact",
                "source_url", "source_document",
                "tombstone",
            ),
            serialNames,
        )
    }

    @Test
    fun `serial name prefix matches declared category without leaking category field`() {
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
            MessagePart.ArtifactRef("p0", "a1", "r1", "摘要"),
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
            if (part.category == PartCategory.CONTENT || part.category == PartCategory.REASONING) {
                assertTrue(
                    !json.contains("\"type\":\"tool_") &&
                        !json.contains("\"type\":\"data_") &&
                        !json.contains("\"type\":\"source_"),
                )
            }
            assertFalse(json.contains("category"), "$json must not carry category field")
        }
    }

    private fun encode(parts: List<MessagePart>): String = MessagePartsCodec.encode(parts)

    private fun decode(json: String): List<MessagePart>? = MessagePartsCodec.decode(json)
}
