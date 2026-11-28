package com.mamba.picme.domain.organize

import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskMapping

/** 索引就绪度状态带的三态；索引完成或库为空 → 投影返回 null（不渲染）。 */
sealed interface IndexReadiness {
    /** 库级加权完成度百分比（0..99——100% 即完成，不渲染）。 */
    val percent: Int

    /** 索引进行中：文案「索引中 X%」+ 动作「查看」。 */
    data class Running(override val percent: Int) : IndexReadiness

    /** 未完成且空闲：文案「索引就绪 X%」+ 动作「继续扫描」。 */
    data class Idle(override val percent: Int) : IndexReadiness
}

/** 「自己整理」网格的一格。 */
sealed interface OrganizeTile {
    data class Action(val kind: OrganizeTileAction, val coverUri: String?) : OrganizeTile

    data class Category(val card: CategoryBoard) : OrganizeTile

    data object More : OrganizeTile
}

enum class OrganizeTileAction { QUICK_TIDY, MONTH_REVIEW }

/** 整理首页 v3 的展示投影（spec §5）：纯函数，UI 只做渲染。 */
object OrganizeHubProjections {

    /** 「最近」区块最多展示的任务数。 */
    const val RECENT_TASK_LIMIT = 3

    /** 完成度百分比满值。 */
    const val COMPLETE_PERCENT = 100

    /** 首页固定出瓷贴的三个类目（声明序 = 瓷贴序）；其余类目进「更多类目」。 */
    val TILE_CATEGORIES = listOf(
        OrganizeCategory.DUPLICATES,
        OrganizeCategory.SCREEN_CONTENT,
        OrganizeCategory.LARGE_FILES,
    )

    /** 「更多类目」瓷贴副文列出的类目。 */
    val MORE_TILE_CATEGORIES = listOf(
        OrganizeCategory.DOCUMENTS,
        OrganizeCategory.LOW_QUALITY_PORTRAITS,
        OrganizeCategory.LOW_QUALITY_PHOTOS,
    )

    private val ORGANIZE_TASK_KINDS = setOf(UserTaskKind.TAG_SCAN, UserTaskKind.DEDUP_SCAN)

    fun indexReadinessOf(percent: Int, scanning: Boolean, totalPhotos: Int): IndexReadiness? {
        if (totalPhotos <= 0 || percent >= COMPLETE_PERCENT) return null
        return if (scanning) {
            IndexReadiness.Running(percent)
        } else {
            IndexReadiness.Idle(percent)
        }
    }

    /** 整理相关任务：进行中优先，其余按更新时间降序，最多 [RECENT_TASK_LIMIT] 条。 */
    fun recentOrganizeTasks(tasks: List<UserTask>): List<UserTask> =
        tasks
            .filter { task -> task.kind in ORGANIZE_TASK_KINDS }
            .sortedWith(
                compareByDescending<UserTask> { task -> UserTaskMapping.isActive(task.status) }
                    .thenByDescending { task -> task.updatedAt },
            )
            .take(RECENT_TASK_LIMIT)

    /** 占比：各值占总和；总和 ≤ 0 → 空列表。 */
    fun sharesOf(values: List<Long>): List<Float> {
        val total = values.sumOf { value -> value }
        if (total <= 0L) return emptyList()
        return values.map { value -> value.coerceAtLeast(0L).toFloat() / total }
    }

    /**
     * 最新一张照片的 uri（「滑动整理」封面；真正的队列头需整套分类，P1 不做）。
     * 只看照片且 [OrganizeItem.captureDate] > 0；拍摄时间相同按 uri 字典序最小者；无候选 → null。
     */
    fun newestPhotoUri(items: List<OrganizeItem>): String? = items
        .asSequence()
        .filter { item -> !item.isVideo && item.captureDate > 0L }
        .minWithOrNull(
            compareByDescending<OrganizeItem> { item -> item.captureDate }
                .thenBy { item -> item.uri },
        )
        ?.uri

    /**
     * 瓷贴清单：滑动整理 → 按月回顾（[hasMonths] 为真才有）→ 固定三类目 → 更多类目。
     * 类目零命中且信号 READY 不出格；NEEDS_SCAN 保留（引导去扫描）。
     * [quickTidyCover] = 滑动整理封面（[newestPhotoUri]）；[monthReviewCover] = 最近可回顾月份的封面 uri。
     */
    fun organizeTilesOf(
        board: OrganizeBoard,
        quickTidyCover: String?,
        monthReviewCover: String?,
        hasMonths: Boolean,
    ): List<OrganizeTile> {
        val tiles = mutableListOf<OrganizeTile>(
            OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, quickTidyCover),
        )
        if (hasMonths) {
            tiles += OrganizeTile.Action(OrganizeTileAction.MONTH_REVIEW, monthReviewCover)
        }
        TILE_CATEGORIES.forEach { category ->
            val card = board.categories.firstOrNull { candidate -> candidate.category == category }
            if (card == null || (card.totalCount == 0 && card.coverage == SignalCoverage.READY)) {
                return@forEach
            }
            tiles += OrganizeTile.Category(card)
        }
        tiles += OrganizeTile.More
        return tiles
    }
}
