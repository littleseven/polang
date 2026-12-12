package com.mamba.picme.agent.core.inference.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [RemoteChatEngine.resolveToolSubset] 契约测试：命中/缺失阈值、load_skill 并入、key 排序确定性。
 */
class RemoteChatEngineToolSubsetTest {

    @Test
    fun `resolveToolSubset enforces missing-ratio fallback and deterministic key ordering`() {
        val fullHit = RemoteChatEngine.resolveToolSubset(
            available = setOf("run_gallery_script", "draw_chart", "finish", "delay"),
            toolNames = setOf("run_gallery_script", "draw_chart", "finish", "delay"),
        )
        requireNotNull(fullHit)
        assertEquals(setOf("run_gallery_script", "draw_chart", "finish", "delay"), fullHit.names)
        assertTrue(fullHit.missing.isEmpty())

        // 少数缺失（3 缺 1）与恰好半数缺失（2 缺 1）均放行并记录 missing
        val minority = RemoteChatEngine.resolveToolSubset(
            available = setOf("run_gallery_script", "get_gallery_summary"),
            toolNames = setOf("run_gallery_script", "get_gallery_summary", "finish"),
        )
        requireNotNull(minority)
        assertEquals(setOf("run_gallery_script", "get_gallery_summary"), minority.names)
        assertEquals(setOf("finish"), minority.missing)

        val half = RemoteChatEngine.resolveToolSubset(
            available = setOf("adjust_image"),
            toolNames = setOf("adjust_image", "finish"),
        )
        requireNotNull(half)
        assertEquals(setOf("adjust_image"), half.names)
        assertEquals(setOf("finish"), half.missing)

        // 缺失过半（4 缺 3）或空交集 → null 保守全量
        assertNull(
            RemoteChatEngine.resolveToolSubset(
                available = setOf("get_gallery_summary"),
                toolNames = setOf("get_gallery_summary", "run_gallery_script", "draw_chart", "finish"),
            ),
        )
        assertNull(
            RemoteChatEngine.resolveToolSubset(
                available = setOf("search_media"),
                toolNames = setOf("finish", "delay"),
            ),
        )

        // key 排序与输入顺序无关
        val a = RemoteChatEngine.resolveToolSubset(setOf("b_tool", "a_tool", "c_tool"), setOf("b_tool", "a_tool", "c_tool"))
        val b = RemoteChatEngine.resolveToolSubset(setOf("c_tool", "b_tool", "a_tool"), setOf("c_tool", "a_tool", "b_tool"))
        assertEquals("a_tool,b_tool,c_tool", a!!.key)
        assertEquals(a.key, b!!.key)
    }

    @Test
    fun `resolveToolSubset unions load_skill only when available and after empty-intersection check`() {
        val withSkill = RemoteChatEngine.resolveToolSubset(
            available = setOf("search_media", "refine_media_search", "load_skill"),
            toolNames = setOf("search_media", "refine_media_search"),
        )
        requireNotNull(withSkill)
        assertEquals(setOf("search_media", "refine_media_search", "load_skill"), withSkill.names)
        assertTrue(withSkill.key.contains("load_skill"))

        val withoutSkill = RemoteChatEngine.resolveToolSubset(
            available = setOf("search_media", "refine_media_search"),
            toolNames = setOf("search_media", "refine_media_search"),
        )
        requireNotNull(withoutSkill)
        assertEquals(setOf("search_media", "refine_media_search"), withoutSkill.names)

        // 空交集判定在 union 之前：load_skill 不构成命中
        assertNull(
            RemoteChatEngine.resolveToolSubset(
                available = setOf("load_skill", "search_media"),
                toolNames = setOf("finish", "delay"),
            ),
        )
    }

    @Test
    fun `only framework tools available - fallback to full registry`() {
        val resolution = RemoteChatEngine.resolveToolSubset(
            available = setOf("finish", "delay", "load_skill"),
            toolNames = setOf("mcp_polang__show_photo_map", "finish", "delay"),
        )
        assertNull(resolution)
    }
}
