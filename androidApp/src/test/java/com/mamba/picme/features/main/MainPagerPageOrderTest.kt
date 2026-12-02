package com.mamba.picme.features.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 主页面 Pager 页序守卫：相册(0) / 回忆+人物合并页(1) / 聊天(2) / 整理+扫描(3)。
 *
 * 页序是跨文件契约（MainActivity 切页、返回键回相册、底 bar 四项与页序 1:1、OpenUI 导航目标），
 * 相机已路由化（Screen.Camera）不在 Pager 内——此测试防页序被无意改回。
 * 2026-12-03 Ardot 定稿：五页（相册/整理/聊天/人物/回忆）收敛为四页，人物并入回忆页分段。
 */
class MainPagerPageOrderTest {

    @Test
    fun pagerOrderIsGalleryMemoriesChatOrganize() {
        assertEquals(0, MAIN_PAGE_GALLERY)
        assertEquals(1, MAIN_PAGE_MEMORY)
        assertEquals(2, MAIN_PAGE_CHAT)
        assertEquals(3, MAIN_PAGE_DEDUP)
        assertEquals(4, MAIN_PAGE_COUNT)
    }

    @Test
    fun pageIndexesAreDistinctAndContiguous() {
        val indexes = listOf(
            MAIN_PAGE_GALLERY,
            MAIN_PAGE_MEMORY,
            MAIN_PAGE_CHAT,
            MAIN_PAGE_DEDUP,
        )
        assertEquals(indexes.size, indexes.distinct().size)
        assertTrue(indexes.all { index -> index in 0 until MAIN_PAGE_COUNT })
    }
}
