package com.mamba.picme.domain.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * [toModelInput] 回灌转换（spec §6 双层分离）：文本/工具配对/隐私占位/非回灌 part 剥离。
 */
class ChatModelInputTest {

    private fun legacyMessage(type: String, content: String, metadata: String? = null): ChatMessage {
        val role = if (type.startsWith("user_")) ModelInputRole.USER else ModelInputRole.ASSISTANT
        fun meta(): kotlinx.serialization.json.JsonObject? = metadata
            ?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        fun metaImageUri(): String? = meta()?.get("imageUri")?.jsonPrimitive?.content
        val parts = when (type) {
            "user_image" -> listOf(MessagePart.Image("p0", ref = content))
            "user_image_text" -> listOf(
                MessagePart.Image("p0", ref = metaImageUri() ?: content),
                MessagePart.Text("p1", content, PartState.DONE),
            )
            "agent_image" -> listOf(MessagePart.Image("p0", ref = metaImageUri() ?: content))
            "chart" -> listOf(MessagePart.Chart("p0", svg = content))
            "html_card" -> {
                val sub = meta()?.get("html_card")?.jsonObject
                listOf(
                    MessagePart.HtmlCard(
                        "p0",
                        html = content,
                        meta = HtmlCardMeta(
                            display = sub?.get("display")?.jsonPrimitive?.content,
                            summary = sub?.get("summary")?.jsonPrimitive?.content,
                        ),
                    ),
                )
            }
            "task_card" -> {
                val task = taskFixture(metadata)
                listOf(MessagePart.TaskCard("p0", toolCallId = task.taskId, state = task.status.toToolPartState(), task = task))
            }
            "agent_edit_result" -> listOf(MessagePart.EditResult("p0", ref = metaImageUri(), description = content))
            "optimize_candidates" -> listOf(
                MessagePart.OptimizeCandidates(
                    "p0",
                    OptimizeCandidateGroup("u", "s", 0, emptyList(), emptyList(), drawIndex = 1),
                ),
            )
            else -> listOf(MessagePart.Text("p0", content, PartState.DONE))
        }
        val uiType = when (type) {
            "user_image" -> ChatMessageType.IMAGE
            "user_image_text" -> ChatMessageType.IMAGE_TEXT
            else -> ChatMessageType.TEXT
        }
        return ChatMessage(id = "m-$type", type = uiType, content = content, role = role, parts = parts)
    }

    private fun taskFixture(metadata: String?): EngineerTaskState {
        val root = metadata
            ?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?.get("engineer_task")?.jsonObject
        return EngineerTaskState(
            taskId = root?.get("taskId")?.jsonPrimitive?.content ?: "t-x",
            sourceText = root?.get("sourceText")?.jsonPrimitive?.content ?: "",
            status = root?.get("status")?.jsonPrimitive?.content
                ?.let { name -> runCatching { EngineerTaskStatus.valueOf(name) }.getOrDefault(EngineerTaskStatus.FAILED) }
                ?: EngineerTaskStatus.FAILED,
            errorSummary = root?.get("errorSummary")?.jsonPrimitive?.content,
            resultSummary = root?.get("resultSummary")?.jsonPrimitive?.content,
            startedAtMs = 1L,
            updatedAtMs = 2L,
        )
    }

    @Test
    fun `text conversation mixed turns blank text and role mapping`() {
        val rows = listOf(
            "user_text" to "帮我找海边的照片",
            "agent_text" to "找到了 3 张",
            "user_text" to "只要有人脸的",
            "agent_text" to "还剩 1 张",
        )
        val items = rows.flatMap { (type, content) -> legacyMessage(type, content).toModelInput() }
        assertEquals(rows.size, items.size)
        rows.zip(items).forEach { (pair, item) ->
            assertIs<ModelInputItem.TextMessage>(item)
            assertEquals(if (pair.first == "user_text") ModelInputRole.USER else ModelInputRole.ASSISTANT, item.role)
            assertEquals(pair.second, item.text)
        }

        val mixed = ChatMessage(
            id = "m",
            type = ChatMessageType.TEXT,
            content = "前",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.Text("p0", "前段", PartState.DONE),
                MessagePart.Chart("p1", "<svg/>"),
                MessagePart.Text("p2", "后段", PartState.DONE),
            ),
        ).toModelInput()
        assertEquals(4, mixed.size)
        assertEquals(ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "前段"), mixed[0])
        assertEquals((mixed[1] as ModelInputItem.ToolCall).toolCallId, (mixed[2] as ModelInputItem.ToolResult).toolCallId)
        assertEquals(ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "后段"), mixed[3])

        val blank = ChatMessage(
            id = "m",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Text("p0", "  ", PartState.DONE)),
        )
        assertEquals(emptyList(), blank.toModelInput())
        assertEquals(ModelInputRole.USER, roleOf("user"))
        assertEquals(ModelInputRole.ASSISTANT, roleOf("agent"))
    }

    @Test
    fun `tool cards replay as paired tool calls with namespaced ids and error flags`() {
        val chart = legacyMessage("chart", "<svg>big</svg>").toModelInput()
        val chartCall = assertIs<ModelInputItem.ToolCall>(chart[0])
        val chartRes = assertIs<ModelInputItem.ToolResult>(chart[1])
        assertEquals("draw_chart", chartCall.toolName)
        assertEquals("m-chart:p0", chartCall.toolCallId)
        assertEquals("m-chart:p0", chartRes.toolCallId)
        assertEquals(false, chartRes.isError)

        val htmlMeta = """{"html_card":{"display":"inline","summary":"相册周报"}}"""
        val html = legacyMessage("html_card", "<html></html>", htmlMeta).toModelInput()
        val htmlCall = assertIs<ModelInputItem.ToolCall>(html[0])
        val htmlRes = assertIs<ModelInputItem.ToolResult>(html[1])
        assertEquals("render_html", htmlCall.toolName)
        assertEquals("m-html_card:p0", htmlCall.toolCallId)
        assertEquals("display=inline", htmlCall.argsSummary)
        assertEquals("相册周报", htmlRes.resultSummary)

        val chartErr = ChatMessage(
            id = "m-err",
            type = ChatMessageType.CHART,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart("p0", "", state = ToolPartState.OUTPUT_ERROR)),
        ).toModelInput()
        assertEquals(true, assertIs<ModelInputItem.ToolResult>(chartErr[1]).isError)
        assertEquals("m-err:p0", (chartErr[1] as ModelInputItem.ToolResult).toolCallId)

        val htmlErr = ChatMessage(
            id = "m-herr",
            type = ChatMessageType.HTML_CARD,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.HtmlCard("p0", "", state = ToolPartState.OUTPUT_ERROR)),
        ).toModelInput()
        assertEquals(true, assertIs<ModelInputItem.ToolResult>(htmlErr[1]).isError)

        val failedTask = legacyMessage(
            "task_card",
            "修复编译",
            """{"engineer_task":{"taskId":"t-9","sourceText":"修复编译","status":"FAILED","errorSummary":"编译失败：缺符号","startedAtMs":1,"updatedAtMs":2}}""",
        ).toModelInput()
        assertEquals("t-9", (failedTask[0] as ModelInputItem.ToolCall).toolCallId)
        assertEquals("engineer_task", (failedTask[0] as ModelInputItem.ToolCall).toolName)
        assertEquals("编译失败：缺符号", (failedTask[1] as ModelInputItem.ToolResult).resultSummary)
        assertEquals(true, (failedTask[1] as ModelInputItem.ToolResult).isError)

        val doneTask = legacyMessage(
            "task_card",
            "做功能",
            """{"engineer_task":{"taskId":"t-1","sourceText":"做功能","status":"COMPLETED","resultSummary":"已交付","startedAtMs":1,"updatedAtMs":2}}""",
        ).toModelInput()
        assertEquals("已交付", (doneTask[1] as ModelInputItem.ToolResult).resultSummary)
        assertEquals(false, (doneTask[1] as ModelInputItem.ToolResult).isError)
    }

    @Test
    fun `data reasoning source and tombstone parts never enter model context`() {
        val droppedMessages = listOf(
            legacyMessage(
                "optimize_candidates",
                "挑一张",
                """{"sourceImageUri":"u","scene":"s","recommendedIndex":0,"drawIndex":1,"candidates":[],"usedFingerprints":[]}""",
            ),
            ChatMessage(
                id = "m-openui",
                type = ChatMessageType.OPENUI_CARD,
                content = "",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.OpenUiCard("p0", "root = Card([Text(\"hi\")])", "327 张")),
            ),
            ChatMessage(
                id = "m-tombstone",
                type = ChatMessageType.TEXT,
                content = "",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.Tombstone("p0", "tool_video_edit", "视频结果")),
            ),
            ChatMessage(
                id = "m-cleanup-report",
                type = ChatMessageType.TEXT,
                content = "",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.CleanupReport("p0", "plan-1", 10L, 2, 3, mapOf("EXACT_DUP" to 2), 1L)),
            ),
            ChatMessage(
                id = "m-cleanup-plan",
                type = ChatMessageType.TEXT,
                content = "",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.CleanupPlan("p0", "plan-1"), MessagePart.CleanupPlan("p1", "", CleanupPlanNotice.FAILED)),
            ),
            ChatMessage(
                id = "m-cleanup-reminder",
                type = ChatMessageType.TEXT,
                content = "",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.CleanupReminder("p0", "2026-W51", 12, 1024L, analyzedAt = 2L)),
            ),
        )
        for (msg in droppedMessages) {
            assertEquals(emptyList(), msg.toModelInput(), msg.id)
        }

        val reasoningAndSources = ChatMessage(
            id = "m-strip",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.Reasoning("p0", "先按月份分组再统计", PartState.DONE),
                MessagePart.Text("p1", "3 月共 42 张", PartState.DONE),
                MessagePart.SourceUrl("p2", "s1", "https://a.com", "A"),
                MessagePart.SourceDocument("p3", "d1", "application/pdf", "报告", "r.pdf"),
            ),
        )
        assertEquals(
            listOf(ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "3 月共 42 张")),
            reasoningAndSources.toModelInput(),
        )
    }

    @Test
    fun `images replay as neutral placeholders and edit result keeps description`() {
        assertEquals(
            listOf(ModelInputItem.TextMessage(ModelInputRole.USER, "[user sent an image]")),
            legacyMessage("user_image", "/data/img.jpg").toModelInput(),
        )
        assertEquals(
            listOf(ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "[assistant generated an image]")),
            legacyMessage("agent_image", "说明", """{"imageUri":"/i.jpg"}""").toModelInput(),
        )
        assertEquals(
            listOf(
                ModelInputItem.TextMessage(ModelInputRole.USER, "[user sent an image]"),
                ModelInputItem.TextMessage(ModelInputRole.USER, "文字"),
            ),
            legacyMessage("user_image_text", "文字", """{"imageUri":"/i.jpg"}""").toModelInput(),
        )
        assertEquals(
            listOf(ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "已提亮")),
            legacyMessage("agent_edit_result", "已提亮", """{"imageUri":"/i.jpg"}""").toModelInput(),
        )
    }

    @Test
    fun `browser live replays as tool pair without leaking frame base64 and surfaces error reason`() {
        val okItems = ChatMessage(
            id = "m-b",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.BrowserLive(
                    partId = "p0",
                    sessionId = "s-1",
                    state = ToolPartState.OUTPUT_AVAILABLE,
                    currentUrl = "https://a.com",
                    pageTitle = "A",
                    frameJpegBase64 = "QUJDREVGRw==",
                    actionCount = 5,
                    resultSummary = "已订好机票",
                ),
            ),
        ).toModelInput()
        assertEquals(2, okItems.size)
        val call = assertIs<ModelInputItem.ToolCall>(okItems[0])
        val result = assertIs<ModelInputItem.ToolResult>(okItems[1])
        assertEquals("browser_session", call.toolName)
        assertEquals(call.toolCallId, result.toolCallId)
        assertEquals("已订好机票", result.resultSummary)
        assertEquals(false, result.isError)
        okItems.forEach { item ->
            val text = when (item) {
                is ModelInputItem.TextMessage -> item.text
                is ModelInputItem.ToolCall -> item.argsSummary
                is ModelInputItem.ToolResult -> item.resultSummary
            }
            assertFalse(text.contains("QUJDREVGRw=="))
            assertFalse(text.contains("frameJpegBase64"))
        }

        val errItems = ChatMessage(
            id = "m-berr",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.BrowserLive(
                    partId = "p0",
                    sessionId = "s-2",
                    state = ToolPartState.OUTPUT_ERROR,
                    errorReason = "会话超时",
                ),
            ),
        ).toModelInput()
        val errRes = assertIs<ModelInputItem.ToolResult>(errItems[1])
        assertEquals("浏览器会话失败：会话超时", errRes.resultSummary)
        assertEquals(true, errRes.isError)
    }
}
