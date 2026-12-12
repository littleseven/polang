package com.mamba.picme.features.main

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 主页面 Pager 页序守卫：相册(0) / 故事+人物合并页(1) / 聊天(2) / 整理+扫描(3)。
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
}
