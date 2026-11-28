package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * PhotoGrid 展示 id 过滤（filterLiveGridIds）回归钉住（2026-11-28 缩略图黑洞修复）：
 * chat 预览上滑删除等通路成功后，静态 program id 列表中的死 uri 必须从网格剔除重排，
 * 不得残留占位格渲染成黑洞；加载中的未解析格保留占位、加载结束仍未解析的死格剔除。
 */
class OpenUiPhotoGridFilterTest {

    private fun photo(uri: String) = OpenUiPhoto(uri = uri, faceFocusY = null)

    @Test
    fun `deleted uri is removed from grid while other cells keep order`() {
        val ids = listOf(1L, 2L, 3L)
        val resolved = mapOf(
            1L to photo("content://media/1"),
            2L to photo("content://media/2"),
            3L to photo("content://media/3"),
        )
        val display = filterLiveGridIds(ids, resolved, setOf("content://media/2"), resolveDone = true)
        assertEquals(listOf(1L, 3L), display)
    }

    @Test
    fun `unresolved cells stay while loading and drop after resolve completes`() {
        val ids = listOf(1L, 2L, 3L)
        val resolved = mapOf(1L to photo("content://media/1"))
        // 加载中：未解析格保留（占位格等待渐进填补）
        assertEquals(
            listOf(1L, 2L, 3L),
            filterLiveGridIds(ids, resolved, emptySet(), resolveDone = false),
        )
        // 加载结束：仍未解析（已删除/未索引）死格剔除
        assertEquals(
            listOf(1L),
            filterLiveGridIds(ids, resolved, emptySet(), resolveDone = true),
        )
    }

    @Test
    fun `resolved but not deleted cells survive deletion events`() {
        val ids = listOf(1L, 2L)
        val resolved = mapOf(
            1L to photo("content://media/1"),
            2L to photo("content://media/2"),
        )
        val display = filterLiveGridIds(ids, resolved, setOf("content://media/999"), resolveDone = true)
        assertEquals(listOf(1L, 2L), display)
    }

    @Test
    fun `all cells deleted collapses grid to empty`() {
        val ids = listOf(1L, 2L)
        val resolved = mapOf(
            1L to photo("content://media/1"),
            2L to photo("content://media/2"),
        )
        val display = filterLiveGridIds(
            ids,
            resolved,
            setOf("content://media/1", "content://media/2"),
            resolveDone = true,
        )
        assertEquals(emptyList<Long>(), display)
    }
}
