package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import org.junit.Assert.assertEquals
import org.junit.Test

class CleanupReportPartBlockTest {

    @Test
    fun `categoryRows resolves known kinds skips unknown or non-positive counts and handles empty`() {
        assertEquals(
            listOf(
                CleanupReportCategoryRow(kind = CleanupSuggestionKind.EXACT_DUP, count = 4),
                CleanupReportCategoryRow(kind = CleanupSuggestionKind.APP_NOISE, count = 1),
            ),
            report(linkedMapOf("EXACT_DUP" to 4, "APP_NOISE" to 1)).categoryRows(),
        )
        assertEquals(
            listOf(CleanupReportCategoryRow(kind = CleanupSuggestionKind.LARGE_PHOTO, count = 2)),
            report(linkedMapOf("FUTURE_KIND" to 3, "STALE_SCREENSHOT" to 0, "LARGE_PHOTO" to 2)).categoryRows(),
        )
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
