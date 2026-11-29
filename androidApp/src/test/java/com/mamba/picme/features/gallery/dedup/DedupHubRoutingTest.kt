package com.mamba.picme.features.gallery.dedup

import com.mamba.picme.domain.organize.CleanupSuggestion
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.CategoryBoard
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 整理首页 hub 点击路由表（DedupHubRouting.kt）：每个清理建议行种类 / 瓷贴种类恰好命中且只命中预期回调。
 * 回调用记录器代替，按调用顺序断言。
 */
class DedupHubRoutingTest {

    /** 回调记录器：每个回调只在被调时追加自己的名字（类目回调带上类目名）。 */
    private class Recorder {
        val calls = mutableListOf<String>()

        fun unit(name: String): () -> Unit = {
            calls += name
        }

        fun category(name: String): (OrganizeCategory) -> Unit = { category ->
            calls += "$name:${category.name}"
        }
    }

    /** 组装清理建议 opener：五路回调全部进记录器（expandSources = 生产里展开来源列表并滚入视口的那一路）。 */
    private fun Recorder.suggestionOpener(): (CleanupSuggestionTarget) -> Unit = suggestionTargetOpener(
        onOpenDedupSheet = unit("dedupSheet"),
        onOpenCategory = category("category"),
        expandSources = unit("expandSources"),
    )

    private fun suggestion(kind: CleanupSuggestionKind) = CleanupSuggestion(
        kind = kind,
        count = 1,
        bytes = 0L,
        potentialBytes = 0L,
        preselected = false,
        coverUri = null,
        target = CleanupSuggestionTarget.DedupSheet,
    )

    @Test
    fun `ai entry on sends the tapped row's own kind to the plan and never to the old exits`() {
        // 用户 2026-11-29：点哪行就进只含那一类的方案页，批准也只清理这一类
        val calls = mutableListOf<String>()
        val open = suggestionRowOpener(
            aiEntryEnabled = true,
            onOpenTarget = { calls += "old" },
            onOpenPlan = { category -> calls += "plan:${category?.name}" },
        )
        CleanupSuggestionKind.entries.forEach { kind -> open(suggestion(kind)) }

        assertEquals(CleanupSuggestionKind.entries.map { kind -> "plan:${kind.name}" }, calls)
    }

    @Test
    fun `ai entry off keeps the per-kind exits and never opens the plan`() {
        val targets = mutableListOf<CleanupSuggestionTarget>()
        val plans = mutableListOf<CleanupSuggestionKind?>()
        val open = suggestionRowOpener(
            aiEntryEnabled = false,
            onOpenTarget = { target -> targets += target },
            onOpenPlan = { category -> plans += category },
        )
        val categoryTarget = CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT)
        open(suggestion(CleanupSuggestionKind.EXACT_DUP))
        open(suggestion(CleanupSuggestionKind.STALE_SCREENSHOT).copy(target = categoryTarget))

        assertEquals(listOf(CleanupSuggestionTarget.DedupSheet, categoryTarget), targets)
        assertTrue(plans.isEmpty())
    }

    /** 组装瓷贴 opener：六路回调全部进记录器。 */
    private fun Recorder.tileOpener(): (OrganizeTile) -> Unit = tileOpener(
        onQuickTidy = unit("quickTidy"),
        onOpenDedupSheet = unit("dedupSheet"),
        onOpenCategory = category("category"),
        onOpenScan = unit("scan"),
        onOpenAllCategories = unit("allCategories"),
        requestMonthPicker = unit("monthPicker"),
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
    fun `dedup sheet suggestion opens only the dedup sheet`() {
        val recorder = Recorder()
        recorder.suggestionOpener()(CleanupSuggestionTarget.DedupSheet)
        assertEquals(listOf("dedupSheet"), recorder.calls)
    }

    @Test
    fun `category suggestion opens exactly that category`() {
        val recorder = Recorder()
        recorder.suggestionOpener()(
            CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES),
        )
        assertEquals(listOf("category:LARGE_FILES"), recorder.calls)
    }

    @Test
    fun `source list suggestion only expands the sources list`() {
        val recorder = Recorder()
        recorder.suggestionOpener()(CleanupSuggestionTarget.SourceList)
        assertEquals(listOf("expandSources"), recorder.calls)
    }

    @Test
    fun `quick tidy tile opens quick tidy and month review tile requests the month picker`() {
        val recorder = Recorder()
        val open = recorder.tileOpener()
        open(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "cover"))
        assertEquals(listOf("quickTidy"), recorder.calls)
        open(OrganizeTile.Action(OrganizeTileAction.MONTH_REVIEW, null))
        assertEquals(listOf("quickTidy", "monthPicker"), recorder.calls)
    }

    @Test
    fun `ready duplicates tile opens the dedup sheet while other ready categories open the category`() {
        val recorder = Recorder()
        val open = recorder.tileOpener()
        open(OrganizeTile.Category(card(OrganizeCategory.DUPLICATES, SignalCoverage.READY)))
        open(OrganizeTile.Category(card(OrganizeCategory.SCREEN_CONTENT, SignalCoverage.READY)))
        assertEquals(listOf("dedupSheet", "category:SCREEN_CONTENT"), recorder.calls)
    }

    @Test
    fun `needs scan tile opens scan even for duplicates and more tile opens all categories`() {
        val recorder = Recorder()
        val open = recorder.tileOpener()
        open(OrganizeTile.Category(card(OrganizeCategory.DUPLICATES, SignalCoverage.NEEDS_SCAN)))
        open(OrganizeTile.Category(card(OrganizeCategory.LARGE_FILES, SignalCoverage.NEEDS_SCAN)))
        open(OrganizeTile.More)
        assertEquals(listOf("scan", "scan", "allCategories"), recorder.calls)
    }
}
