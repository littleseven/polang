package com.mamba.picme.features.gallery.dedup

import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.CategoryBoard
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage
import org.junit.Assert.assertEquals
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

    /**
     * 组装清理建议 opener：回调全部进记录器（expandSources = 生产里展开来源列表并滚入视口的那一路）。
     * [planEnabled] 默认 false = 方案入口关闭时的旧去向，原用例零改动；[onOpenPlan] = 方案详情出口。
     */
    private fun Recorder.suggestionOpener(
        onOpenPlan: () -> Unit = unit("plan"),
        planEnabled: Boolean = false,
    ): (CleanupSuggestionTarget) -> Unit = suggestionTargetOpener(
        onOpenDedupSheet = unit("dedupSheet"),
        onOpenCategory = category("category"),
        expandSources = unit("expandSources"),
        onOpenPlan = onOpenPlan,
        planEnabled = planEnabled,
    )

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
    fun `plan enabled sends every suggestion target to the plan and never to the old exits`() {
        val recorder = Recorder()
        val open = recorder.suggestionOpener(planEnabled = true)
        // 五种建议行落到的全部 target 形态：重复 → 去重弹层；旧截图 / 大文件 → 类目；转存 → 来源列表
        open(CleanupSuggestionTarget.DedupSheet)
        open(CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT))
        open(CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES))
        open(CleanupSuggestionTarget.SourceList)

        assertEquals(listOf("plan", "plan", "plan", "plan"), recorder.calls)
    }

    @Test
    fun `plan disabled keeps the old exits and never calls the plan`() {
        val recorder = Recorder()
        val open = recorder.suggestionOpener(planEnabled = false)
        open(CleanupSuggestionTarget.DedupSheet)
        open(CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES))
        open(CleanupSuggestionTarget.SourceList)

        assertEquals(listOf("dedupSheet", "category:LARGE_FILES", "expandSources"), recorder.calls)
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
