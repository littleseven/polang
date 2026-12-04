package com.mamba.picme.domain.chat.hybrid

import com.mamba.picme.domain.chat.ModelInputItem
import com.mamba.picme.domain.chat.ModelInputRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HandoffCheckpointFactoryTest {

    private val lease = RunLease("s1", "t1", 1, RuntimeOwner.LOCAL, ControlState.ACTIVE, since = 0)

    @Test
    fun `history plus input plus local tool calls yields a valid checkpoint`() {
        val history = listOf(
            ModelInputItem.TextMessage(ModelInputRole.USER, "上次的问题"),
            ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "上次的回答"),
        )
        val cp = HandoffCheckpointFactory.build(
            sessionId = "s1", turnId = "t1", history = history, userInput = "找照片",
            toolCalls = listOf(HandoffCheckpointFactory.LocalToolCall("lc1", "search_media", "{\"query\":\"猫\"}")),
            stepsUsed = 3, elapsedMs = 1_200,
        )
        assertTrue(cp.validate(lease).isEmpty(), cp.validate(lease).toString())
        assertEquals(listOf("lc1"), cp.completedToolCallIds)
        assertEquals(3, cp.budget.stepsUsed)
        val roles = cp.modelMessages.map { it.role }
        assertEquals(listOf(CheckpointRole.USER, CheckpointRole.ASSISTANT, CheckpointRole.USER, CheckpointRole.ASSISTANT, CheckpointRole.TOOL), roles)
        assertEquals(HandoffCheckpointFactory.LOCAL_RESULT_PLACEHOLDER, cp.modelMessages.last().content)
    }

    @Test
    fun `orphan results and leading assistant messages are dropped so validation passes`() {
        val history = listOf(
            ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "开场白"),
            ModelInputItem.ToolResult("ghost", "x", "孤儿结果"),
            ModelInputItem.TextMessage(ModelInputRole.USER, "上次的问题"),
            ModelInputItem.ToolCall("c9", "get_gallery_summary", "{}"),
            ModelInputItem.ToolResult("c9", "get_gallery_summary", "42 张"),
            ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, ""),
        )
        val cp = HandoffCheckpointFactory.build("s1", "t1", history, "继续", emptyList(), 0, 0)
        assertTrue(cp.validate(lease).isEmpty(), cp.validate(lease).toString())
        assertEquals("上次的问题", cp.modelMessages.first().content)
        assertTrue(cp.modelMessages.none { it.content == "孤儿结果" })
        assertEquals("42 张", cp.modelMessages.first { it.role == CheckpointRole.TOOL }.content)
        assertEquals("继续", cp.modelMessages.last().content)
    }

    @Test
    fun `history with local references is omitted instead of blocking the handoff`() {
        // 2026-12-04 真机：旧版本把含 local:// 的程序当文本落库 → 进历史 → 出端闸拒绝整份检查点（projection_blocked）
        val history = listOf(
            ModelInputItem.TextMessage(ModelInputRole.USER, "找去年夏天的照片"),
            ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "photos = Query(\"local_handle\", { handle: \"local://scan/02ee93abb032#photos\" }, [])"),
            ModelInputItem.ToolCall("c1", "run_gallery_script", "bridge.callAsync('gallery.query', {path: '/storage/emulated/0/a.jpg'})"),
            ModelInputItem.ToolResult("c1", "run_gallery_script", "共 9 张"),
            // Room 投影只留调用侧（无 result）的孤儿调用：必须剔除，否则检查点带 pending 调用被安全点规则拒绝
            ModelInputItem.ToolCall("c2", "search_media", "{}"),
        )
        val cp = HandoffCheckpointFactory.build("s1", "t1", history, "做相册", emptyList(), 0, 0)
        assertTrue(cp.validate(lease).isEmpty(), cp.validate(lease).toString())
        assertTrue(cp.modelMessages.none { it.content.contains("local://") })
        assertEquals(HandoffCheckpointFactory.OMITTED_HISTORY_TEXT, cp.modelMessages[1].content)
        assertEquals(HandoffCheckpointFactory.OMITTED_ARGS, cp.modelMessages[2].toolCalls.single().argsJson)
        assertTrue(cp.modelMessages.flatMap { it.toolCalls }.none { it.id == "c2" }, "unanswered call must be dropped")
        assertTrue(CloudContextProjectionGate.evaluate(cp) is CloudContextProjectionGate.Verdict.Ok)
    }

    @Test
    fun `system prompt is never part of the checkpoint`() {
        val cp = HandoffCheckpointFactory.build("s1", "t1", emptyList(), "你好", emptyList(), 0, 0)
        assertTrue(cp.modelMessages.none { it.role == CheckpointRole.SYSTEM })
    }

    @Test
    fun `real local tool result enters the checkpoint and skips the cloud re-query`() {
        val cp = HandoffCheckpointFactory.build(
            "s1", "t1", emptyList(), "找照片",
            toolCalls = listOf(HandoffCheckpointFactory.LocalToolCall("lc1", "get_gallery_summary", "{}", resultText = "共 42 张照片")),
            stepsUsed = 3, elapsedMs = 0,
        )
        assertTrue(cp.validate(lease).isEmpty())
        assertEquals("共 42 张照片", cp.modelMessages.last { it.role == CheckpointRole.TOOL }.content)
    }

    @Test
    fun `forbidden local result falls back to placeholder instead of leaving the device`() {
        val cp = HandoffCheckpointFactory.build(
            "s1", "t1", emptyList(), "找照片",
            toolCalls = listOf(HandoffCheckpointFactory.LocalToolCall("lc1", "search_media", "{}", resultText = "file:///storage/emulated/0/a.jpg")),
            stepsUsed = 3, elapsedMs = 0,
        )
        val tool = cp.modelMessages.last { it.role == CheckpointRole.TOOL }
        assertEquals(HandoffCheckpointFactory.LOCAL_RESULT_PLACEHOLDER, tool.content)
        assertTrue(CloudContextProjectionGate.evaluate(cp) is CloudContextProjectionGate.Verdict.Ok)
    }

    @Test
    fun `oversized local result is truncated to the checkpoint budget`() {
        val cp = HandoffCheckpointFactory.build(
            "s1", "t1", emptyList(), "找照片",
            toolCalls = listOf(HandoffCheckpointFactory.LocalToolCall("lc1", "search_media", "{}", resultText = "x".repeat(5_000))),
            stepsUsed = 3, elapsedMs = 0,
        )
        assertEquals(HandoffCheckpointFactory.MAX_RESULT_CHARS, cp.modelMessages.last { it.role == CheckpointRole.TOOL }.content.length)
    }
}
