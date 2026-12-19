package com.mamba.picme.domain.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [projectChatRow] 全值域投影规则与 [primaryPartOf] 判型锚测试。
 */
class ChatMessageProjectionTest {

    private fun wireTypeOf(part: MessagePart): String {
        val element = Json.parseToJsonElement(MessagePartsCodec.encodePart(part))
        return element.jsonObject["type"]!!.jsonPrimitive.content
    }

    @Test
    fun `projection type equals wire discriminator for every part kind`() {
        val samples: List<Pair<MessagePart, ModelInputRole>> = listOf(
            MessagePart.Text("p0", "hi") to ModelInputRole.USER,
            MessagePart.Reasoning("p0", "思考") to ModelInputRole.ASSISTANT,
            MessagePart.Chart("p0", "<svg/>") to ModelInputRole.ASSISTANT,
            MessagePart.HtmlCard("p0", "<html/>") to ModelInputRole.ASSISTANT,
            MessagePart.TaskCard("p0", "t1", ToolPartState.OUTPUT_AVAILABLE, engineerTask()) to ModelInputRole.ASSISTANT,
            MessagePart.Image("p0", "file://img") to ModelInputRole.USER,
            MessagePart.EditResult("p0", "file://e", "已提亮") to ModelInputRole.ASSISTANT,
            MessagePart.BrowserLive("p0", "s1") to ModelInputRole.ASSISTANT,
            MessagePart.OptimizeCandidates("p0", candidateGroup()) to ModelInputRole.ASSISTANT,
            MessagePart.OpenUiCard("p0", "program", "summary") to ModelInputRole.ASSISTANT,
            MessagePart.SourceUrl("p0", "s1", "https://a.com") to ModelInputRole.ASSISTANT,
            MessagePart.SourceDocument("p0", "s1", "text/html", "文档") to ModelInputRole.ASSISTANT,
            MessagePart.CleanupReport("p0", "plan-1", 10L, 2, 3, completedAt = 1L) to ModelInputRole.ASSISTANT,
            MessagePart.CleanupPlan("p0", "plan-1") to ModelInputRole.ASSISTANT,
            MessagePart.ArtifactRef("p0", "a1", "r1", "摘要") to ModelInputRole.ASSISTANT,
            MessagePart.Tombstone("p0", "data_future_x") to ModelInputRole.ASSISTANT,
        )
        samples.forEach { (part, role) ->
            val projection = projectChatRow(listOf(part), role)
            if (part.category != PartCategory.REASONING &&
                part.category != PartCategory.SOURCE &&
                part !is MessagePart.Tombstone
            ) {
                assertEquals(wireTypeOf(part), projection.type, "part=${part::class.simpleName}")
            }
        }
    }

    @Test
    fun `primaryPartOf and companion parts never dominate projection`() {
        assertEquals(
            MessagePart.Chart("p1", "<svg/>"),
            primaryPartOf(listOf(MessagePart.Reasoning("p0", "思考"), MessagePart.Chart("p1", "<svg/>"))),
        )
        assertEquals(
            MessagePart.Text("p2", "正文"),
            primaryPartOf(
                listOf(
                    MessagePart.SourceUrl("p0", "s1", "https://a.com"),
                    MessagePart.Tombstone("p1", "data_future_x"),
                    MessagePart.Text("p2", "正文"),
                ),
            ),
        )
        assertNull(primaryPartOf(listOf(MessagePart.Reasoning("p0", "思考"))))
        assertNull(
            primaryPartOf(
                listOf(
                    MessagePart.SourceUrl("p0", "s1", "https://a.com"),
                    MessagePart.SourceDocument("p1", "s2", "text/html", "文档"),
                    MessagePart.Tombstone("p2", "data_future_x"),
                ),
            ),
        )
        assertNull(primaryPartOf(emptyList()))

        val emptyFallbackCases = listOf(
            emptyList(),
            listOf(MessagePart.Reasoning("p0", "思考链")),
            listOf(MessagePart.SourceUrl("p0", "s1", "https://a.com", "A")),
            listOf(MessagePart.Tombstone("p0", "data_future_x")),
        )
        for (parts in emptyFallbackCases) {
            assertEquals(ChatRowProjection("text", "", null), projectChatRow(parts, ModelInputRole.ASSISTANT))
        }

        assertEquals(
            ChatRowProjection("text", "后答", null),
            projectChatRow(listOf(MessagePart.Reasoning("p0", "先想"), MessagePart.Text("p1", "后答")), ModelInputRole.ASSISTANT),
        )
        assertEquals(
            ChatRowProjection("tool_chart", "<svg/>", null),
            projectChatRow(listOf(MessagePart.Reasoning("p0", "先想"), MessagePart.Chart("p1", "<svg/>")), ModelInputRole.ASSISTANT),
        )
        assertEquals(
            ChatRowProjection("tool_chart", "<svg/>", null),
            projectChatRow(listOf(MessagePart.Chart("p0", "<svg/>"), MessagePart.Text("p1", "说明")), ModelInputRole.ASSISTANT),
        )
    }

    @Test
    fun `text and image parts project content and metadata by role`() {
        assertEquals(
            ChatRowProjection("text", "你好", null),
            projectChatRow(listOf(MessagePart.Text("p0", "你好", PartState.DONE)), ModelInputRole.USER),
        )
        assertEquals(
            ChatRowProjection("image", "file://img", null),
            projectChatRow(listOf(MessagePart.Image("p0", "file://img")), ModelInputRole.USER),
        )

        val userImageText = projectChatRow(
            listOf(MessagePart.Image("p0", "file://img"), MessagePart.Text("p1", "看这张", PartState.DONE)),
            ModelInputRole.USER,
        )
        assertEquals("image", userImageText.type)
        assertEquals("看这张", userImageText.content)
        assertTrue(userImageText.metadata!!.contains("\"imageUri\":\"file://img\""))

        val agentImage = projectChatRow(listOf(MessagePart.Image("p0", "file://img", saved = true)), ModelInputRole.ASSISTANT)
        assertEquals("image", agentImage.type)
        assertEquals("file://img", agentImage.content)
        assertTrue(agentImage.metadata!!.contains("\"imageUri\":\"file://img\""))
        assertTrue(agentImage.metadata.contains("\"saved\":true"))
    }

    @Test
    fun `tool parts project content and metadata shapes`() {
        assertEquals(
            ChatRowProjection("tool_chart", "<svg/>", null),
            projectChatRow(listOf(MessagePart.Chart("p0", "<svg/>")), ModelInputRole.ASSISTANT),
        )

        val htmlMeta = HtmlCardMeta("inline", HtmlCardDisplayMode.INLINE, 320, "周报")
        val html = projectChatRow(listOf(MessagePart.HtmlCard("p0", "<html/>", htmlMeta)), ModelInputRole.ASSISTANT)
        assertEquals("tool_html", html.type)
        assertEquals("<html/>", html.content)
        assertTrue(html.metadata!!.contains("\"html_card\"") && html.metadata.contains("\"displayMode\":\"INLINE\"") && html.metadata.contains("\"measuredHeightPx\":320"))
        assertTrue(html.metadata.contains("\"summary\":\"周报\""))

        val task = engineerTask()
        val taskProj = projectChatRow(listOf(MessagePart.TaskCard("p0", task.taskId, task.status.toToolPartState(), task)), ModelInputRole.ASSISTANT)
        assertEquals("tool_task", taskProj.type)
        assertEquals("", taskProj.content)
        assertTrue(taskProj.metadata!!.contains("\"engineer_task\"") && taskProj.metadata.contains("\"status\":\"RUNNING\""))
        assertTrue(taskProj.metadata.contains("\"taskId\":\"t1\""))

        val edit = projectChatRow(
            listOf(MessagePart.EditResult("p0", "file://out", "已提亮", listOf("再亮一点"), saved = true)),
            ModelInputRole.ASSISTANT,
        )
        assertEquals("tool_image_edit", edit.type)
        assertEquals("已提亮", edit.content)
        assertTrue(edit.metadata!!.contains("\"imageUri\":\"file://out\"") && edit.metadata.contains("\"saved\":true") && edit.metadata.contains("\"suggestions\""))
        assertNull(projectChatRow(listOf(MessagePart.EditResult("p0", ref = null, description = "说明")), ModelInputRole.ASSISTANT).metadata)

        val browser = MessagePart.BrowserLive("p0", "s1", ToolPartState.OUTPUT_AVAILABLE, "https://a.com", "A", resultSummary = "完成")
        assertEquals(
            ChatRowProjection("tool_browser", MessagePartsCodec.encodePart(browser), null),
            projectChatRow(listOf(browser), ModelInputRole.ASSISTANT),
        )
    }

    @Test
    fun `artifact ref anchors mixed turn projection without reordering parts`() {
        val text = MessagePart.Text("p0", "导语")
        val artifact = MessagePart.ArtifactRef("p1", "a1", "r1", "照片")
        val parts = listOf(text, artifact)

        assertEquals(artifact, primaryPartOf(parts))
        assertEquals("data_artifact", projectChatRow(parts, ModelInputRole.ASSISTANT).type)
        assertEquals(parts, MessagePartsCodec.decode(MessagePartsCodec.encode(parts)))
    }

    @Test
    fun `data parts project discriminators json content and metadata`() {
        assertEquals("data_cleanup_report", CleanupReportPartType)
        assertEquals(
            ChatRowProjection(CleanupReportPartType, "", null),
            projectChatRow(listOf(MessagePart.CleanupReport("p0", "plan-1", 10L, 2, 3, completedAt = 1L)), ModelInputRole.ASSISTANT),
        )
        assertEquals("data_cleanup_plan", CleanupPlanPartType)
        assertEquals(
            ChatRowProjection(CleanupPlanPartType, "", null),
            projectChatRow(listOf(MessagePart.CleanupPlan("p0", "plan-1")), ModelInputRole.ASSISTANT),
        )
        assertEquals("data_cleanup_reminder", CleanupReminderPartType)
        assertEquals(
            ChatRowProjection(CleanupReminderPartType, "", null),
            projectChatRow(listOf(MessagePart.CleanupReminder("p0", "2026-W51", 12, 1024L, analyzedAt = 2L)), ModelInputRole.ASSISTANT),
        )

        val openui = MessagePart.OpenUiCard("p0", program = "Page{}", fallbackSummary = "摘要", viewState = "selected=a")
        assertEquals(
            ChatRowProjection("data_genui_program", MessagePartsCodec.encodePart(openui), null),
            projectChatRow(listOf(openui), ModelInputRole.ASSISTANT),
        )

        val opt = projectChatRow(listOf(MessagePart.OptimizeCandidates("p0", candidateGroup())), ModelInputRole.ASSISTANT)
        assertEquals("data_optimize_candidates", opt.type)
        assertEquals("", opt.content)
        assertTrue(opt.metadata!!.contains("\"sourceImageUri\":\"content://media/1\"") && opt.metadata.contains("\"recommendedIndex\":1"))
    }

    @Test
    fun `artifact ref projects semantic type and is stripped from model input`() {
        val part = MessagePart.ArtifactRef("p0", "a1", "r1", "103 张照片")
        assertEquals("data_artifact", projectChatRow(listOf(part), ModelInputRole.ASSISTANT).type)
        assertEquals(PartCategory.DATA, part.category)
        assertTrue(listOf(part).toModelInput(ModelInputRole.ASSISTANT, "m1").isEmpty())
    }

    private fun engineerTask(): EngineerTaskState = EngineerTaskState(
        taskId = "t1",
        sourceText = "修一下崩溃",
        status = EngineerTaskStatus.RUNNING,
        startedAtMs = 1L,
        updatedAtMs = 2L,
    )

    private fun candidateGroup(): OptimizeCandidateGroup = OptimizeCandidateGroup(
        sourceImageUri = "content://media/1",
        scene = "GENERAL",
        recommendedIndex = 1,
        candidates = listOf(
            OptimizeCandidateGroup.Candidate("base", "file:///a.jpg", 6.0f, false),
            OptimizeCandidateGroup.Candidate("warm", "file:///b.jpg", 6.5f, false),
        ),
        usedFingerprints = listOf("fp1"),
        drawIndex = 1,
    )
}
