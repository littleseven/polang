package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupCandidateGroup
import com.mamba.picme.domain.organize.CleanupCandidateGrouper
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeItem

/** 方案分组类目，与首页清理建议行一一对应（同一个枚举，免二次映射）。 */
typealias CleanupCategory = CleanupSuggestionKind

enum class CleanupPlanStatus { DRAFT, APPROVED, EXECUTING, COMPLETED, CANCELLED }

/**
 * 方案成员：组内一张照片；`keeper` = 该组保留的那一张，永不进勾选集；
 * `mustKeep` = 用户明确保留过的成员，与 keeper 同样永不进勾选集（删除红线）。
 */
data class CleanupPlanMember(
    val uri: String,
    val sizeBytes: Long,
    val captureDate: Long,
    val keeper: Boolean,
    val mustKeep: Boolean = false,
)

data class CleanupPlanGroup(
    val category: CleanupCategory,
    /** 来源维度（App 转存按来源分组）；其余为 null。 */
    val sourceApp: AppSource?,
    val members: List<CleanupPlanMember>,
    /** 默认勾选集；keeper 与受保护成员不在其中。 */
    val preselectedUris: Set<String>,
) {
    /** 可被勾选的成员 = 全体 − keeper − mustKeep；实例算一次存住，UI 组合期反复读不重建集合。 */
    val selectableUris: Set<String> =
        members
            .filter { member -> !member.keeper && !member.mustKeep }
            .mapTo(mutableSetOf()) { member -> member.uri }

    /** 建议删除；大文件照片只列出。 */
    val suggested: Boolean get() = category != CleanupCategory.LARGE_PHOTO
}

data class CleanupPlan(
    val id: String,
    val createdAt: Long,
    val groups: List<CleanupPlanGroup>,
    /** 用户当前勾选的删除候选；DRAFT 下可增删，批准后冻结为执行清单。 */
    val selectedUris: Set<String>,
    /** 已移入回收站的 uri（执行期逐批追加；进程重启后据此续跑）。 */
    val executedUris: List<String> = emptyList(),
    /** 因保护规则被排除出默认勾选的照片数（方案页提示用）= 完全无保护的默认勾选数 − 当前默认勾选数。 */
    val protectedCount: Int = 0,
    val status: CleanupPlanStatus = CleanupPlanStatus.DRAFT,
    val completedAt: Long? = null,
) {
    /** 预计释放 = 勾选成员字节和；实例算一次存住。 */
    val totalReclaimBytes: Long = bytesOf(selectedUris)

    /** 实际释放 = 已回收成员字节和；实例算一次存住。 */
    val freedBytes: Long = bytesOf(executedUris.toSet())

    private fun bytesOf(uris: Set<String>): Long = groups
        .flatMap { group -> group.members }
        .filter { member -> member.uri in uris }
        .sumOf { member -> member.sizeBytes }
}

/** 方案的纯操作：全部返回新实例，不校验状态（状态机由 Coordinator 管）。 */
object CleanupPlanOps {

    /** keeper 与 mustKeep 成员都不在 [CleanupPlanGroup.selectableUris] 里：勾它们原样返回。 */
    fun toggleMember(plan: CleanupPlan, uri: String): CleanupPlan {
        val selectable = plan.groups.any { group -> uri in group.selectableUris }
        if (!selectable) return plan
        val selected = if (uri in plan.selectedUris) plan.selectedUris - uri else plan.selectedUris + uri
        return plan.copy(selectedUris = selected)
    }

    /** 只认方案里的那个组实例：外部传入的组（如旧版本方案的）不得把 uri 混进勾选集。 */
    fun setGroupSelected(plan: CleanupPlan, group: CleanupPlanGroup, selected: Boolean): CleanupPlan {
        val target = plan.groups.firstOrNull { candidate -> candidate == group } ?: return plan
        val uris = target.selectableUris
        val next = if (selected) plan.selectedUris + uris else plan.selectedUris - uris
        return plan.copy(selectedUris = next)
    }

    fun selectedCount(plan: CleanupPlan, group: CleanupPlanGroup): Int =
        group.selectableUris.count { uri -> uri in plan.selectedUris }

    /** 执行清单 = 勾选集 − 已执行集，按方案内成员顺序。 */
    fun remainingUris(plan: CleanupPlan): List<String> {
        val executed = plan.executedUris.toSet()
        return members(plan)
            .map { member -> member.uri }
            .filter { uri -> uri in plan.selectedUris && uri !in executed }
    }

    fun isTerminal(status: CleanupPlanStatus): Boolean =
        status == CleanupPlanStatus.COMPLETED || status == CleanupPlanStatus.CANCELLED

    private fun members(plan: CleanupPlan) = plan.groups.flatMap { group -> group.members }
}

object CleanupPlanBuilder {

    /**
     * 由当前媒体库快照建方案；[CleanupPlan.protectedCount] = 完全无保护 与 给定保护信号 两次默认勾选数之差。
     * 基线连收藏 / 稀缺人物 / 老照片三条只看 item 自带信号的规则也关掉，方案页「已自动排除 N 张」才是全口径。
     */
    fun build(
        items: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        id: String,
        createdAt: Long,
    ): CleanupPlan {
        val groups = planGroups(items, now, protections)
        val selected = defaultSelection(groups)
        val baseline = defaultSelectionSize(items, now, CleanupProtections(intrinsicRules = false))
        return CleanupPlan(
            id = id,
            createdAt = createdAt,
            groups = groups,
            selectedUris = selected,
            protectedCount = baseline - selected.size,
        )
    }

    private fun planGroups(items: List<OrganizeItem>, now: Long, protections: CleanupProtections): List<CleanupPlanGroup> =
        CleanupCandidateGrouper.group(items, now, protections).map { group -> toPlanGroup(group) }

    private fun toPlanGroup(group: CleanupCandidateGroup): CleanupPlanGroup = CleanupPlanGroup(
        category = group.kind,
        sourceApp = group.source,
        members = group.members.map { member ->
            CleanupPlanMember(
                uri = member.uri,
                sizeBytes = member.sizeBytes,
                captureDate = member.captureDate,
                keeper = member.uri == group.keeperUri,
                mustKeep = member.uri in group.mustKeepUris,
            )
        },
        preselectedUris = group.preselectedUris,
    )

    private fun defaultSelection(groups: List<CleanupPlanGroup>): Set<String> = groups
        .asSequence()
        .filter { group -> group.suggested }
        .flatMapTo(mutableSetOf()) { group -> group.preselectedUris }

    /** 给定保护信号下的默认勾选数（基线统计用，不建方案实例）。 */
    private fun defaultSelectionSize(items: List<OrganizeItem>, now: Long, protections: CleanupProtections): Int =
        defaultSelection(planGroups(items, now, protections)).size
}
