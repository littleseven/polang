package com.mamba.picme.core.agenttools

import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.toModelInputItems
import com.mamba.picme.domain.backup.BackupChatRestoreMapper
import com.mamba.picme.domain.backup.model.BackupChatMessage
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputItem
import com.mamba.picme.domain.chat.ModelInputRole
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatHistoryModelInputTest {

    private fun newPairs(entities: List<ChatMessageEntity>): List<Pair<String, String>> =
        entities.flatMap { it.toModelInputItems() }.map { it.toHistoryPair() }

    private fun entity(
        type: String,
        content: String,
        metadata: String? = null,
        role: String = "agent",
        id: String = "m-$type",
        parts: List<MessagePart>? = null,
    ) = ChatMessageEntity(
        id = id, sessionId = "s", type = type, role = role, content = content,
        timestamp = 1L, metadata = metadata,
        partsJson = MessagePartsCodec.encode(parts ?: materializedParts(id, type, content, metadata, role)),
    )

    private fun materializedParts(id: String, type: String, content: String, metadata: String?, role: String): List<MessagePart> =
        BackupChatRestoreMapper.mapRow(
            BackupChatMessage(id = id, sessionId = "s", type = type, content = content, timestamp = 1L, metadata = metadata, role = role),
            v6OrLater = false,
        )?.parts ?: error("fixture row not materializable: $type")

    @Test
    fun `text, legacy stray types, and card messages replay with expected role and tool pairs`() {
        val textPairs = newPairs(
            listOf(
                entity("text", "帮我找海边的照片", role = "user", id = "m1"),
                entity("text", "找到了 3 张", id = "m2"),
                entity("command", "search:猫", id = "r1"),
                entity("plan_preview", "计划预览", id = "r2"),
            ),
        )
        assertEquals(
            listOf("user" to "帮我找海边的照片", "agent" to "找到了 3 张", "agent" to "search:猫", "agent" to "计划预览"),
            textPairs,
        )

        val cardPairs = newPairs(
            listOf(
                entity("tool_chart", "<svg/>", id = "c1"),
                entity("tool_html", "<html/>", """{"html_card":{"summary":"周报"}}""", id = "c2"),
                entity(
                    "tool_task",
                    "修复编译",
                    """{"engineer_task":{"taskId":"t1","sourceText":"修复编译","status":"FAILED","errorSummary":"编译失败","startedAtMs":1,"updatedAtMs":2}}""",
                    id = "c3",
                ),
            ),
        )
        assertEquals(
            listOf(
                "tool_call" to "draw_chart",
                "tool_result" to "draw_chart → Chart card (SVG, 6 chars)",
                "tool_call" to "render_html",
                "tool_result" to "render_html → 周报",
                "tool_call" to "engineer_task(修复编译)",
                "tool_result" to "engineer_task → 编译失败 (failed)",
            ),
            cardPairs,
        )
    }

    @Test
    fun `tombstone data parts are omitted, images and edits replay as text, and toHistoryPair formats items`() {
        val pairs = newPairs(
            listOf(
                entity("text", "看图", role = "user", id = "d1"),
                entity("image", "/data/img.jpg", role = "user", id = "d2"),
                entity(
                    "data_future_blob",
                    """{"type":"data_future_blob","partId":"p0","fallbackSummary":"未来卡"}""",
                    id = "d3",
                    parts = listOf(MessagePart.Tombstone("p0", originalType = "data_future_blob", summary = "未来卡")),
                ),
                entity("tool_image_edit", "已提亮", """{"imageUri":"/i.jpg"}""", id = "d4"),
            ),
        )
        assertEquals(listOf("user" to "看图", "user" to "[user sent an image]", "agent" to "已提亮"), pairs)

        assertEquals("tool_call" to "draw_chart", ModelInputItem.ToolCall("p0", "draw_chart", "").toHistoryPair())
        assertEquals("tool_result" to "draw_chart → done", ModelInputItem.ToolResult("p0", "draw_chart", "done", isError = false).toHistoryPair())
        assertEquals("user" to "hi", ModelInputItem.TextMessage(ModelInputRole.USER, "hi").toHistoryPair())
    }
}
