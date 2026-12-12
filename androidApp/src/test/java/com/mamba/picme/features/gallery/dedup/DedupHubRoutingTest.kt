package com.mamba.picme.features.gallery.dedup

import com.mamba.picme.domain.organize.CategoryBoard
import com.mamba.picme.domain.organize.CleanupSuggestion
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupHubRoutingTest {

    private class Recorder {
        val calls = mutableListOf<String>()
        fun unit(name: String): () -> Unit = { calls += name }
        fun category(name: String): (OrganizeCategory) -> Unit = { category -> calls += "$name:${category.name}" }
    }

    private fun suggestion(kind: CleanupSuggestionKind) = CleanupSuggestion(
        kind = kind,
        count = 1,
        bytes = 0L,
        potentialBytes = 0L,
        preselected = false,
        coverUri = null,
        target = CleanupSuggestionTarget.DedupSheet,
    )

    private fun card(category: OrganizeCategory, coverage: SignalCoverage): CategoryBoard = CategoryBoard(
        category = category,
        totalCount = 1,
        totalBytes = 0L,
        highCount = 0,
        highBytes = 0L,
        reviewCount = 0,
        protectedCount = 0,
        previewUris = emptyList(),
        coverage = coverage,
    )

    @Test
    fun `suggestion row and target openers dispatch to expected callbacks`() {
        val planCalls = mutableListOf<String>()
        val openAi = suggestionRowOpener(
            aiEntryEnabled = true,
            onOpenTarget = { planCalls += "old" },
            onOpenPlan = { category -> planCalls += "plan:${category?.name}" },
        )
        CleanupSuggestionKind.entries.forEach { openAi(suggestion(it)) }
        assertEquals(CleanupSuggestionKind.entries.map { "plan:${it.name}" }, planCalls)

        val targets = mutableListOf<CleanupSuggestionTarget>()
        val plans = mutableListOf<CleanupSuggestionKind?>()
        val openLegacy = suggestionRowOpener(
            aiEntryEnabled = false,
            onOpenTarget = { targets += it },
            onOpenPlan = { plans += it },
        )
        val categoryTarget = CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT)
        openLegacy(suggestion(CleanupSuggestionKind.EXACT_DUP))
        openLegacy(suggestion(CleanupSuggestionKind.STALE_SCREENSHOT).copy(target = categoryTarget))
        assertEquals(listOf(CleanupSuggestionTarget.DedupSheet, categoryTarget), targets)
        assertTrue(plans.isEmpty())

        val recorder = Recorder()
        val targetOpener = suggestionTargetOpener(
            onOpenDedupSheet = recorder.unit("dedupSheet"),
            onOpenCategory = recorder.category("category"),
            expandSources = recorder.unit("expandSources"),
        )
        targetOpener(CleanupSuggestionTarget.DedupSheet)
        targetOpener(CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES))
        targetOpener(CleanupSuggestionTarget.SourceList)
        assertEquals(listOf("dedupSheet", "category:LARGE_FILES", "expandSources"), recorder.calls)
    }

    @Test
    fun `tile opener dispatches actions ready categories needs-scan and more`() {
        val recorder = Recorder()
        val open = tileOpener(
            onQuickTidy = recorder.unit("quickTidy"),
            onOpenDedupSheet = recorder.unit("dedupSheet"),
            onOpenCategory = recorder.category("category"),
            onOpenScan = recorder.unit("scan"),
            onOpenAllCategories = recorder.unit("allCategories"),
            requestMonthPicker = recorder.unit("monthPicker"),
        )
        open(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "cover"))
        open(OrganizeTile.Action(OrganizeTileAction.MONTH_REVIEW, null))
        open(OrganizeTile.Category(card(OrganizeCategory.DUPLICATES, SignalCoverage.READY)))
        open(OrganizeTile.Category(card(OrganizeCategory.SCREEN_CONTENT, SignalCoverage.READY)))
        open(OrganizeTile.Category(card(OrganizeCategory.DUPLICATES, SignalCoverage.NEEDS_SCAN)))
        open(OrganizeTile.Category(card(OrganizeCategory.LARGE_FILES, SignalCoverage.NEEDS_SCAN)))
        open(OrganizeTile.More)

        assertEquals(
            listOf("quickTidy", "monthPicker", "dedupSheet", "category:SCREEN_CONTENT", "scan", "scan", "allCategories"),
            recorder.calls,
        )
    }
}
