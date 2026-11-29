package com.mamba.picme.features.gallery.dedup

import com.mamba.picme.domain.organize.CleanupSuggestion
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage

/**
 * 整理首页 hub 的点击路由（纯函数，无 Compose 依赖，路由表由 DedupHubRoutingTest 钉死）：
 * [suggestionRowOpener] / [suggestionTargetOpener] = 清理建议行点击出口，[tileOpener] = 「自己整理」瓷贴点击出口。
 */

/**
 * 清理建议行点击 → 出口回调（每一行只展示并操作自己这一类；AI 清理入口开关不影响行去向——
 * 用户 2026-11-29 真机反馈：入口开启后行点击被改成整份方案页，点「完全重复」却看到全部类目）。
 * 整份 AI 清理方案只从 Hero 主按钮与区块头「方案详情 ›」进。聊天转存行 = 展开来源列表并滚到空间卡来源列表块
 * （[expandSources]，由调用方组合实现）。
 */
internal fun suggestionTargetOpener(
    onOpenDedupSheet: () -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    expandSources: () -> Unit,
): (CleanupSuggestionTarget) -> Unit = { target ->
    when (target) {
        CleanupSuggestionTarget.DedupSheet -> onOpenDedupSheet()
        is CleanupSuggestionTarget.Category -> onOpenCategory(target.category)
        CleanupSuggestionTarget.SourceList -> expandSources()
    }
}

/**
 * 清理建议行的点击分流：AI 清理入口开启时，点哪一行就进**只含这一类**的方案页（[onOpenPlan] 带上行类目；
 * 批准也只清理这一类——用户 2026-11-29 真机反馈）；入口关闭时走 [onOpenTarget] 的逐类旧去向。
 * 整份方案（类目 = null）只从 Hero 主按钮与区块头「方案详情 ›」进，不经这里。
 */
internal fun suggestionRowOpener(
    aiEntryEnabled: Boolean,
    onOpenTarget: (CleanupSuggestionTarget) -> Unit,
    onOpenPlan: (CleanupSuggestionKind?) -> Unit,
): (CleanupSuggestion) -> Unit = { suggestion ->
    if (aiEntryEnabled) onOpenPlan(suggestion.kind) else onOpenTarget(suggestion.target)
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
