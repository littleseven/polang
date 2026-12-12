package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.context.AgentAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchOutcomeTest {

    @Test
    fun `toTextReply formats search refine truncated zero-hit and error outcomes`() {
        assertEquals(
            "找到 3 张「海边」的照片，媒体 id：11,22,33",
            (SearchOutcome("海边", listOf(11L, 22L, 33L), 3, isRefinement = false).toTextReply(1).getOrThrow() as AgentAction.TextReply).message,
        )
        assertEquals(
            "在上一轮结果内找到 1 张「夜景」的照片，媒体 id：44",
            (SearchOutcome("夜景", listOf(44L), 1, isRefinement = true).toTextReply(1).getOrThrow() as AgentAction.TextReply).message,
        )
        val expectedIds = (1L..24L).joinToString(",")
        assertEquals(
            "找到 30 张「全部」的照片，前 24 个媒体 id：$expectedIds（共 30 个，更多 id 用 run_gallery_script 的 gallery.query 获取）",
            (SearchOutcome("全部", (1L..30L).toList(), 30, isRefinement = false).toTextReply(1).getOrThrow() as AgentAction.TextReply).message,
        )
        assertEquals(
            "找到 0 张「zzz」的照片",
            (SearchOutcome("zzz", emptyList(), 0, isRefinement = false).toTextReply(1).getOrThrow() as AgentAction.TextReply).message,
        )
        val err = SearchOutcome("x", emptyList(), 0, isRefinement = true, errorMessage = "没有上一轮搜索结果可细化").toTextReply(1).getOrThrow()
        assertTrue(err is AgentAction.Error)
        assertEquals("没有上一轮搜索结果可细化", (err as AgentAction.Error).message)
    }
}
