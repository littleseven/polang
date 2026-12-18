package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupCandidateGroup
import com.mamba.picme.domain.organize.CleanupCandidateGrouper
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.AppOrigin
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
    val origin: AppOrigin? = null,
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
    /** 批准凭据 = 用户在方案页点「批准清理」的时刻（[CleanupPlanOps.isResumable] 只认它）；作废的草稿永远没有。 */
    val approvedAt: Long? = null,
    /**
     * 只含某一类的方案（整理首页点某条清理建议行进来）；null = 整份方案。
     * 批准只清理本方案里的内容——所以单类方案的清单里绝不含其它类目。
     */
    val scopeCategory: CleanupCategory? = null,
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

    /** 可续跑 = 用户批准过（凭据在）且已离开草稿态；作废的草稿、仍是草稿的方案都不算。 */
    fun isResumable(plan: CleanupPlan): Boolean =
        plan.approvedAt != null && plan.status != CleanupPlanStatus.DRAFT

    /**
     * 用新快照更新草稿时带上用户改过的勾选：取消的仍取消、加选的仍选中，新出现的候选按新默认。
     * 结果恒 ⊆ 新方案的可勾选集（keeper / mustKeep 带不进来）。
     */
    fun carryOverSelection(old: CleanupPlan, fresh: CleanupPlan): CleanupPlan {
        val freshSelectable = fresh.groups.flatMapTo(mutableSetOf()) { group -> group.selectableUris }
        val cancelled = old.groups
            .flatMap { group -> group.selectableUris }
            .filter { uri -> uri !in old.selectedUris }
            .toSet()
        val kept = old.selectedUris intersect freshSelectable
        return fresh.copy(selectedUris = (fresh.selectedUris + kept) - cancelled)
    }

    /**
     * 把**现在**的保护信号补到一份已有方案上：生成之后才变成「必须保留」的成员（去重结果里改了保留项 / 滑动整理
     * 点了 KEEP / 人物被命名）标记为 [CleanupPlanMember.mustKeep]，并移出默认勾选集与勾选集——从此不可勾选。
     * 只看 uri 集合的三条规则（KEEP 抑制、用户保留项、已命名 /「我」人物聚类——最后一条只作用于 App 转存与过期截图，
     * 同 [CleanupProtections.isProtected]）；只看 item 自带信号的规则（收藏 / 稀缺人物 / 老照片）这里没有 item 可算，
     * 仍以生成时为准。[CleanupPlan.protectedCount] 加上本次新排除的成员数。没有变化时返回同一实例。
     */
    fun applyLateProtections(plan: CleanupPlan, protections: CleanupProtections): CleanupPlan {
        val lateByGroup = plan.groups.map { group -> lateProtectedUris(group, protections) }
        val lateCount = lateByGroup.sumOf { uris -> uris.size }
        if (lateCount == 0) return plan
        val groups = plan.groups.mapIndexed { index, group ->
            val late = lateByGroup[index]
            group.copy(
                members = group.members.map { member -> if (member.uri in late) member.copy(mustKeep = true) else member },
                preselectedUris = group.preselectedUris - late,
            )
        }
        val selectable = groups.flatMapTo(mutableSetOf()) { group -> group.selectableUris }
        return plan.copy(
            groups = groups,
            selectedUris = plan.selectedUris intersect selectable,
            protectedCount = plan.protectedCount + lateCount,
        )
    }

    /** 组里现在才满足「必须保留」的成员 uri：不是 keeper、尚未 mustKeep，且命中 KEEP 抑制 / 用户保留项 /（仅 App 转存与过期截图）人物保护。 */
    private fun lateProtectedUris(group: CleanupPlanGroup, protections: CleanupProtections): Set<String> = group.members
        .asSequence()
        .filter { member -> !member.keeper && !member.mustKeep }
        .filter { member ->
            member.uri in protections.keepSuppressedUris ||
                member.uri in protections.userKeptUris ||
                (group.category in PERSON_PROTECTED_CATEGORIES && member.uri in protections.protectedPersonUris)
        }
        .mapTo(mutableSetOf()) { member -> member.uri }

    /** 人物保护只作用于这两个类目（重复是客观冗余；大文件只列出），同 [CleanupProtections.isProtected]。 */
    private val PERSON_PROTECTED_CATEGORIES = setOf(CleanupCategory.APP_NOISE, CleanupCategory.STALE_SCREENSHOT)

    private fun members(plan: CleanupPlan) = plan.groups.flatMap { group -> group.members }
}

object CleanupPlanBuilder {

    /**
     * 单个方案最多收录的成员数：明细整体存进一个 TEXT 列，须远低于 Android CursorWindow 单行 2 MB 的上限
     * （上万候选时读取会抛 SQLiteBlobTooBigException）。
     */
    const val MAX_MEMBERS_PER_PLAN = 2500

    /** 大文件照片只列出不预选，单独给个更小的上限。 */
    const val MAX_LISTED_ONLY_MEMBERS = 200

    private val DUPLICATE_CATEGORIES = setOf(CleanupCategory.EXACT_DUP, CleanupCategory.VISUAL_DUP)

    /**
     * 由当前媒体库快照建方案；[CleanupPlan.protectedCount] = 完全无保护 与 给定保护信号 两次默认勾选数之差。
     * 基线连收藏 / 稀缺人物 / 老照片三条只看 item 自带信号的规则也关掉，方案页「已自动排除 N 张」才是全口径。
     * 两次分组用同一个 [maxMembers] 预算：差值恒不为负、也不会虚高（每组至多计入被保护规则剔出默认勾选的成员数），
     * 但在成员上限边界上会少算——基线那一遍成员更多、先被预算截断，被剔除成员腾出的名额又被后面的成员补上。
     *
     * [category] 非 null = 只含这一类的方案：分组先按类目过滤再吃成员预算（预算不被别的类目占掉），
     * 保护计数同样只算这一类；null = 整份方案。
     */
    fun build(
        items: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        id: String,
        createdAt: Long,
        maxMembers: Int = MAX_MEMBERS_PER_PLAN,
        category: CleanupCategory? = null,
    ): CleanupPlan {
        val groups = planGroups(items, now, protections, maxMembers, category)
        val selected = defaultSelection(groups)
        val baseline = defaultSelectionSize(items, now, maxMembers, category)
        return CleanupPlan(
            id = id,
            createdAt = createdAt,
            groups = groups,
            selectedUris = selected,
            protectedCount = baseline - selected.size,
            scopeCategory = category,
        )
    }

    private fun planGroups(
        items: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        maxMembers: Int,
        category: CleanupCategory?,
    ): List<CleanupPlanGroup> = capMembers(
        CleanupCandidateGrouper.group(items, now, protections).filter { group -> category == null || group.kind == category },
        maxMembers,
    ).map { group -> toPlanGroup(group) }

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
        origin = group.origin,
    )

    private fun defaultSelection(groups: List<CleanupPlanGroup>): Set<String> = groups
        .asSequence()
        .filter { group -> group.suggested }
        .flatMapTo(mutableSetOf()) { group -> group.preselectedUris }

    /** 给定保护信号下的默认勾选数（基线统计用，不建方案实例）；预算与方案一致。 */
    private fun defaultSelectionSize(
        items: List<OrganizeItem>,
        now: Long,
        maxMembers: Int,
        category: CleanupCategory?,
    ): Int = defaultSelection(planGroups(items, now, CleanupProtections(intrinsicRules = false), maxMembers, category)).size

    /** 按预算沿分组器产出顺序截断成员；方案分组与基线分组都走这里。 */
    private fun capMembers(groups: List<CleanupCandidateGroup>, maxMembers: Int): List<CleanupCandidateGroup> {
        var budget = maxMembers
        val kept = mutableListOf<CleanupCandidateGroup>()
        for (group in groups) {
            val fitted = fit(group, budget)
            if (fitted != null) {
                budget -= fitted.members.size
                kept += fitted
            }
        }
        return kept
    }

    /**
     * 把一个组装进剩余预算：返回保留后的组（占用预算 = 其成员数），放不下或已无预算返回 null。
     * 重复组（EXACT_DUP / VISUAL_DUP）整组收录，放不下就整组跳过——绝不存没有 keeper 的组；
     * 非重复组按成员顺序取到预算为止（大文件照片另有 [MAX_LISTED_ONLY_MEMBERS] 上限），
     * 预选集与留下的成员求交，一个成员都不剩视为丢弃。
     */
    private fun fit(group: CleanupCandidateGroup, budget: Int): CleanupCandidateGroup? {
        if (budget <= 0) return null
        if (group.kind in DUPLICATE_CATEGORIES) {
            return group.takeIf { candidate -> candidate.members.size <= budget }
        }
        val cap = if (group.kind == CleanupCategory.LARGE_PHOTO) MAX_LISTED_ONLY_MEMBERS else budget
        val members = group.members.take(minOf(budget, cap))
        if (members.isEmpty()) return null
        return group.copy(
            members = members,
            preselectedUris = group.preselectedUris intersect members.mapTo(mutableSetOf()) { member -> member.uri },
        )
    }
}
