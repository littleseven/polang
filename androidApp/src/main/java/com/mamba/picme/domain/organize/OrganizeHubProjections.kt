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

    /** 「滑动整理」封面优先取的低质量类目（滑动队列的「废片」桶）：模糊照片优先，其次低质量人像。 */
    private val QUICK_TIDY_COVER_CATEGORIES = listOf(
        OrganizeCategory.LOW_QUALITY_PHOTOS,
        OrganizeCategory.LOW_QUALITY_PORTRAITS,
    )

    /** 进首页「最近」区块的任务类型：扫描与 AI 清理执行都属于整理域（非编译器强制，新增 kind 时同步）。 */
    private val ORGANIZE_TASK_KINDS = setOf(UserTaskKind.TAG_SCAN, UserTaskKind.DEDUP_SCAN, UserTaskKind.CLEANUP_EXECUTE)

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
     * 最新一张非截图照片的 uri（「滑动整理」封面的兜底，亦为 `SwipeMonths` 月份封面的来源；
     * 真正的队列头需整套分类，P1 不做）。
     * 只看照片、[OrganizeItem.captureDate] > 0，且**忽略截图**（`appSourceOf(relativePath) == SCREENSHOTS`
     * 不是候选：最新一张常是应用自身的暗色截图，当封面像空白，且两张瓷贴封面撞成同一张）；
     * 拍摄时间相同按 uri 字典序最小者；无候选 → null。
     */
    fun newestPhotoUri(items: List<OrganizeItem>): String? = items
        .asSequence()
        .filter { item ->
            !item.isVideo &&
                item.captureDate > 0L &&
                appSourceOf(item.relativePath) != AppSource.SCREENSHOTS
        }
        .minWithOrNull(
            compareByDescending<OrganizeItem> { item -> item.captureDate }
                .thenBy { item -> item.uri },
        )
        ?.uri

    /**
     * 「滑动整理」瓷贴封面：低质量照片（模糊）卡、其次低质量人像卡的首张预览 uri；两类都没有预览 → null
     * （调用方回退 [newestPhotoUri]）。
     * 这是滑动队列内容的**近似**，不是队列头：真实队列（`SwipeQueueBuilder`）按桶顺序出队——截图桶排最前，
     * 其次才是模糊 / 低质人像桶，且废片桶只收 HIGH/MEDIUM 且非 protected 项；而类目卡的 [CategoryBoard.previewUris]
     * 是该类目按 uri 排序的前 4 张，可能含受保护 / 低置信项。取低质量类目预览只为比「最新一张照片」
     * 更贴近滑动整理的实际内容，真正的队列头需整套建队，不在本投影内做。
     */
    fun quickTidyCoverOf(board: OrganizeBoard): String? =
        QUICK_TIDY_COVER_CATEGORIES.firstNotNullOfOrNull { category ->
            board.categories
                .firstOrNull { candidate -> candidate.category == category }
                ?.previewUris
                ?.firstOrNull()
        }

    /**
     * 瓷贴清单：滑动整理 → 按月回顾（[hasMonths] 为真才有）→ 固定三类目 → 更多类目。
     * 类目零命中且信号 READY 不出格；NEEDS_SCAN 保留（引导去扫描）。
     * 滑动整理封面 = [quickTidyCoverOf]（低质量类目预览），没有则回退 [quickTidyCover]（[newestPhotoUri]）；
     * [monthReviewCover] = 最近可回顾月份的封面 uri。
     */
    fun organizeTilesOf(
        board: OrganizeBoard,
        quickTidyCover: String?,
        monthReviewCover: String?,
        hasMonths: Boolean,
    ): List<OrganizeTile> {
        val tiles = mutableListOf<OrganizeTile>(
            OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, quickTidyCoverOf(board) ?: quickTidyCover),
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
