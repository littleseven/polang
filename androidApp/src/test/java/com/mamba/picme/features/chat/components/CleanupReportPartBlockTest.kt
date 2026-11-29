package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [categoryRows] 单元测试（CLEANUP_REPORT item 的类目行数据装配）：
 * `byCategory`（键 = `CleanupCategory.name`）→ 类目 + 已回收张数；未识别的键与 ≤0 的计数跳过。
 */
class CleanupReportPartBlockTest {

    @Test
    fun `category rows resolve byCategory names to kinds and keep insertion order`() {
        val part = report(linkedMapOf("EXACT_DUP" to 4, "APP_NOISE" to 1))

        assertEquals(
            listOf(
                CleanupReportCategoryRow(kind = CleanupSuggestionKind.EXACT_DUP, count = 4),
                CleanupReportCategoryRow(kind = CleanupSuggestionKind.APP_NOISE, count = 1),
            ),
            part.categoryRows(),
        )
    }

    @Test
    fun `unknown category names and non positive counts are skipped`() {
        // FUTURE_KIND = 未来版本新增的类目名（本版本枚举不识）
        val part = report(linkedMapOf("FUTURE_KIND" to 3, "STALE_SCREENSHOT" to 0, "LARGE_PHOTO" to 2))

        assertEquals(
            listOf(CleanupReportCategoryRow(kind = CleanupSuggestionKind.LARGE_PHOTO, count = 2)),
            part.categoryRows(),
        )
    }

    @Test
    fun `empty byCategory yields no rows`() {
        assertEquals(emptyList<CleanupReportCategoryRow>(), report(emptyMap()).categoryRows())
    }

    private fun report(byCategory: Map<String, Int>) = MessagePart.CleanupReport(
        partId = "p0",
        planId = "plan-1",
        freedBytes = 10L,
        trashedCount = 6,
        selectedCount = 7,
        byCategory = byCategory,
        completedAt = 1L,
    )
}
