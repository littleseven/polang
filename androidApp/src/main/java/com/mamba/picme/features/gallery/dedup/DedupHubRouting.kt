package com.mamba.picme.features.gallery.dedup

import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage

/**
 * 整理首页 hub 的点击路由（纯函数，无 Compose 依赖，路由表由 DedupHubRoutingTest 钉死）：
 * [suggestionTargetOpener] = 清理建议行点击出口，[tileOpener] = 「自己整理」瓷贴点击出口。
 */

/**
 * 清理建议行点击 → 出口回调。[planEnabled] = AI 清理入口开启：行点击一律进方案详情
 * （spec《2026-11-28-organize-home-redesign-design》§8「行点击改进方案详情」）；
 * 关闭时沿用旧去向（聊天转存行 = 展开来源列表并滚到空间卡来源列表块，[expandSources] 由调用方组合实现）。
 */
internal fun suggestionTargetOpener(
    onOpenDedupSheet: () -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    expandSources: () -> Unit,
    onOpenPlan: () -> Unit,
    planEnabled: Boolean,
): (CleanupSuggestionTarget) -> Unit = { target ->
    if (planEnabled) {
        onOpenPlan()
    } else {
        when (target) {
            CleanupSuggestionTarget.DedupSheet -> onOpenDedupSheet()
            is CleanupSuggestionTarget.Category -> onOpenCategory(target.category)
            CleanupSuggestionTarget.SourceList -> expandSources()
        }
    }
}

/** 瓷贴点击 → 出口回调（重复类目与清理建议的重复行同去向：去重配置底部弹层）。 */
internal fun tileOpener(
    onQuickTidy: () -> Unit,
    onOpenDedupSheet: () -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    onOpenScan: () -> Unit,
    onOpenAllCategories: () -> Unit,
    requestMonthPicker: () -> Unit,
): (OrganizeTile) -> Unit = { tile ->
    when (tile) {
        is OrganizeTile.Action -> {
            if (tile.kind == OrganizeTileAction.QUICK_TIDY) onQuickTidy() else requestMonthPicker()
        }
        is OrganizeTile.Category -> when (tile.card.coverage) {
            SignalCoverage.NEEDS_SCAN -> onOpenScan()
            SignalCoverage.READY -> if (tile.card.category == OrganizeCategory.DUPLICATES) {
                onOpenDedupSheet()
            } else {
                onOpenCategory(tile.card.category)
            }
        }
        OrganizeTile.More -> onOpenAllCategories()
    }
}
