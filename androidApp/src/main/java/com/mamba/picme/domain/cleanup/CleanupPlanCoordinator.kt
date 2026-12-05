package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 批准结果（拒绝原因供界面提示）。 */
sealed interface CleanupApproveResult {
    data object Started : CleanupApproveResult
    data class Rejected(val reason: CleanupRejectReason) : CleanupApproveResult
}

enum class CleanupRejectReason { NOT_FOUND, NOT_DRAFT, EXPIRED, NOTHING_SELECTED, UNSUPPORTED, BUSY }

/**
 * AI 清理方案的用例层：生成草稿、批准、放弃、停止、续跑。批准是唯一闸门——
 * 这里之前的任何操作都不写媒体库；执行交给 [CleanupPlanExecutor]。
 *
 * 无快照冷启动：生成 / 复用草稿前经 [dedupHook] 把过旧的去重分析跑起来，
 * 分析完成后 [rebuild] 把新结果并进**同一份**草稿（观察者 = `CleanupDedupRefresher`）。
 *
 * 对方案行的改动一律经 [edits] 串行（改勾选 / 原地重建的落笔 / 补保护信号 / 批准 / 续跑）：方案页与应用级观察者
 * 共用本协调器，两边都是读整行、写整行，不串行就是 last-writer-wins。重建与重新生成读媒体库都在锁外（[rebuild] / [openPlan]）。
 */
// 第 10、11 个构造参数带默认值（D5 的去重分析钩子 / 去重结果页用户保留项的读取口）；其余 9 个是方案页 / 对话路径
// 共用的既有依赖，不为凑数分组
class CleanupPlanCoordinator @Suppress("LongParameterList") constructor(
    private val plans: CleanupPlanRepository,
    private val organizeRepository: OrganizeRepository,
    private val protectionSource: CleanupProtectionSource,
    private val executor: CleanupPlanExecutor,
    private val silentTrash: suspend () -> Boolean,
    private val supported: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** 去重结果过旧时起后台分析的钩子；默认什么都不做（单测 / 预览）。 */
    private val dedupHook: CleanupDedupHook = CleanupDedupHook.NONE,
    /** 去重结果页里用户改过的保留项的读取口（容器镜像 `AppContainer.dedupUserKeptUris`）：每次建方案、
     *  每次补保护信号（[recheckProtections]）都取一次，调用方不传也不会丢（原地重建、后台观察者都没有界面 VM 可问）。 */
    private val userKeptUris: suspend () -> Set<String> = { emptySet() },
) {

    /**
     * 串行化对方案行的改动：改勾选 / 原地重建（D5）的落笔 / 补保护信号 / 批准，以及续跑的状态流转。
     * 去重分析在应用级作用域里重建草稿，方案页同一时刻可能在改勾选——两边都是读整行、写整行
     * （last-writer-wins），不串行就会把用户刚取消的勾选冲回去。页面与后台观察者共用协调器，锁只能放在这里；
     * 重建 / 重新生成读媒体库的那 1–3 s 不在锁里（见 [rebuild] / [openPlan]），锁只罩住落笔。
     */
    private val edits = Mutex()

    fun observePlan(planId: String): Flow<CleanupPlan?> = plans.observePlan(planId)

    /**
     * 在串行区里读最新草稿 → 变换 → 落库：行不存在 / 不是草稿 / 变换返回同一实例时不写。
     * 先取锁再切 IO 调度器：锁是公平（FIFO）的，锁的申请顺序 = 调用方（主线程）发起调用的顺序。若先切调度器再取锁，
     * 申请会被推迟到 IO 线程上，紧接着的 [approve] 会先拿到空闲的锁、读到改动之前的勾选集去批准，这笔迟到的改动
     * 再因「行已不是草稿」被丢弃——用户刚取消勾选的照片照样被回收。
     */
    suspend fun editDraft(planId: String, transform: (CleanupPlan) -> CleanupPlan) = edits.withLock {
        withContext(ioDispatcher) {
            val current = plans.getPlan(planId) ?: return@withContext
            if (current.status != CleanupPlanStatus.DRAFT) return@withContext
            val next = transform(current)
            if (next !== current) plans.save(next)
        }
    }

    /**
     * 按当前媒体库快照生成待审方案。每个范围各留一份草稿：只作废**同范围**的其它草稿，
     * 别的范围（整份 / 别的类目）的草稿连同用户的勾选原样保留，各自 30 分钟后过期。
     * [userKeptUris] = 调用方额外给的去重结果页用户保留项，叠加在注入的读取口与数据源自带的保护信号之上
     * （三者都并进保护信号，永不默认勾选）。
     * [category] 非 null = 只含这一类的方案（整理首页点某条清理建议行进来；批准只清理这一类）。
     * [itemsSnapshot] = 整理首页 hub 保鲜期内刚算过的媒体清单：非 null 时不再读媒体库（hub 的 observeItems 与
     * loadItems 走同一条 mergeRows 管线，方案与首页 Hero 数字同源）；null = 自己加载（对话路径等无界面调用方）。
     * 方案始终即时出：去重结果过旧时先起后台分析，不等它——完成后由观察者原地更新这份草稿。
     */
    suspend fun prepareDraft(
        userKeptUris: Set<String> = emptySet(),
        category: CleanupCategory? = null,
        itemsSnapshot: List<OrganizeItem>? = null,
    ): CleanupPlan = withContext(ioDispatcher) {
        val started = clock()
        // D5：去重结果缺失 / 过旧且没在跑 → 先把后台去重分析跑起来；方案本身照常即时生成，不等分析
        dedupHook.ensureAnalysis()
        val hookedAt = clock()
        val now = hookedAt
        val built = buildPlan(userKeptUris, newId(), now, category, itemsSnapshot)
        val plan = built.plan
        val builtAt = clock()
        plans.save(plan)
        val savedAt = clock()
        // 先存新草稿再作废同范围的旧草稿：两步之间进程死掉只会多出一份同范围草稿，取数时按最近更新优先。
        // 作废走 discardDraft（单语句、只对仍是草稿的行生效）：读到旧草稿与落笔之间它若已被用户批准，
        // 不会被改成 CANCELLED 而打断正在执行的清理。终态带完成时间，批准凭据随离开草稿态一并作废。
        plans.openPlans()
            .filter { other ->
                other.status == CleanupPlanStatus.DRAFT && other.scopeCategory == category && other.id != plan.id
            }
            .forEach { other -> plans.discardDraft(other.id) }
        // 分段耗时：真机上从点「让 AI 整理」到方案页出来要好几秒，逐段量出慢在哪一段。
        // hook= 起后台分析的钩子 / protections= 读保护信号 / items= 取清单（复用快照时≈0）/ build= 分组 /
        // save= 新草稿落库 / cancelOtherDrafts= 作废同范围旧草稿；snapshot= 清单是否来自首页 hub（false = 自己读了媒体库）
        Logger.i(
            TAG,
            "plan prepared scope=${plan.scopeCategory?.name ?: "all"} groups=${plan.groups.size} " +
                "selected=${plan.selectedUris.size} hook=${hookedAt - started}ms protections=${built.protectionsMs}ms " +
                "items=${built.itemsMs}ms build=${built.buildMs}ms " +
                "save=${savedAt - builtAt}ms cancelOtherDrafts=${clock() - savedAt}ms " +
                "snapshot=${itemsSnapshot != null}",
        )
        plan
    }

    /**
     * 首页入口：30 分钟内已有**同一范围**的草稿则复用，否则重新生成。
     * 整份方案（主按钮 /「方案详情」）与每个类目的单类方案（点建议行）各留一份草稿、互不顶替；
     * 绝不把只含一类的草稿当成整份方案给用户。[itemsSnapshot] 只在重新生成时用上（见 [prepareDraft]），
     * 复用草稿的分支不取数、也不看它。
     * [userKeptUris] 同 [prepareDraft]：调用方额外给的保留项，只在重新生成时用上；复用草稿时保护信号由
     * [recheckProtections] 按**现在**的信号补（含注入读取口的用户保留项）。
     */
    suspend fun openPlan(
        userKeptUris: Set<String> = emptySet(),
        category: CleanupCategory? = null,
        itemsSnapshot: List<OrganizeItem>? = null,
    ): CleanupPlan {
        val now = clock()
        val draft = plans.openPlans().firstOrNull { plan ->
            plan.status == CleanupPlanStatus.DRAFT && plan.scopeCategory == category
        }
        return if (draft != null && now - draft.createdAt <= DRAFT_TTL_MS) {
            // D5：复用草稿同样先看去重结果——这份草稿可能就是在没有去重结果时生成的
            dedupHook.ensureAnalysis()
            // 这份草稿开着期间用户可能又保留了别的照片（滑动整理 KEEP / 去重结果改保留项）：按现在的信号补一次。
            // 锁里只做「重读 → 补信号 → 返回」；重读到行已不存在 / 已不是草稿就返回 null，重新生成放到锁外
            val reused = edits.withLock {
                // 行在锁内重读：等锁期间（如 D5 重建正握着锁落笔）它可能已被整份改写，拿锁外读到的旧行补信号
                // 再写回会把重建结果冲掉；已不存在 / 已不是草稿（被批准、被放弃）就按重新生成处理
                val latest = plans.getPlan(draft.id)
                if (latest == null || latest.status != CleanupPlanStatus.DRAFT) null else recheckProtections(latest)
            }
            // 重新生成要读媒体库（大库 1–3 s），不能握着串行锁读：别的方案的改勾选与「批准清理」会排在这一个生成后面
            reused ?: prepareDraft(userKeptUris, category, itemsSnapshot)
        } else {
            prepareDraft(userKeptUris, category, itemsSnapshot)
        }
    }

    /**
     * 用当前快照重建一份草稿（同一个 id）：去重分析完成后把新结果并进来。
     * 用户改过的勾选原样带过去（[CleanupPlanOps.carryOverSelection]）；范围（整份 / 单类）原样带过去，
     * 单类方案重建后仍只含这一类。已不是草稿（或行不存在）返回 null 且不写库。
     *
     * 读媒体库（大库 1–3 s）在 [edits] **外**：握着锁读库会让任何方案页的改勾选与「批准清理」都排在这一个重建后面
     * （D5 观察者把保鲜期内的草稿一个接一个地重建），界面上没有任何反馈。只有「锁内重读 → 带上勾选 → 落库」在锁里：
     * 读库期间落下的勾选改动立刻生效，重建落笔时在锁内重读到它、照常带过去；读库期间用户批准 / 放弃了这份草稿，
     * 重建的落笔因行已不是草稿被丢弃——用户批准的是他看到的那份清单。
     * `createdAt` 取「开始读库」与行里现有值的较大者：排在另一个重建后面的重建不把时钟拨回去（否则方案页会重新提示
     * 「分析有了新结果」）。保护信号（含注入读取口的用户保留项）在读库前按当时重新取。
     */
    suspend fun rebuild(current: CleanupPlan): CleanupPlan? = withContext(ioDispatcher) {
        // 锁外：确认仍是草稿，再读保护信号与媒体库
        val latest = plans.getPlan(current.id) ?: return@withContext null
        if (latest.status != CleanupPlanStatus.DRAFT) return@withContext null
        val builtAt = clock()
        val built = buildPlan(emptySet(), latest.id, builtAt, latest.scopeCategory, itemsSnapshot = null)
        edits.withLock {
            // 锁内重读：读媒体库期间用户可能改了勾选 / 批准 / 放弃，或另一份重建先落了笔
            val row = plans.getPlan(current.id) ?: return@withLock null
            if (row.status != CleanupPlanStatus.DRAFT) return@withLock null
            val freshPlan = built.plan.copy(createdAt = maxOf(builtAt, row.createdAt))
            val fresh = CleanupPlanOps.carryOverSelection(row, freshPlan)
            plans.save(fresh)
            fresh
        }
    }

    /** [buildPlan] 的产物与各段耗时（毫秒）：[prepareDraft] 的分段日志用，[rebuild] 不看。 */
    private data class BuiltPlan(
        val plan: CleanupPlan,
        val protectionsMs: Long,
        val itemsMs: Long,
        val buildMs: Long,
    )

    /**
     * 从保护信号 + 媒体库快照建方案（[prepareDraft] 与 [rebuild] 共用）。
     * 保护信号 = [currentProtections]（数据源快照 ∪ 注入读取口的用户保留项）∪ 调用方给的 [kept]
     * （去重结果里的保留项永不默认勾选）。
     * [itemsSnapshot] 非 null = 整理首页 hub 保鲜期内刚算过的清单，不再读媒体库；null = 自己加载。
     */
    private suspend fun buildPlan(
        kept: Set<String>,
        id: String,
        createdAt: Long,
        category: CleanupCategory?,
        itemsSnapshot: List<OrganizeItem>?,
    ): BuiltPlan {
        val started = clock()
        val base = currentProtections()
        val protectedAt = clock()
        // 首页 hub 刚算过同一份清单就直接复用：省掉一次全量 mergeRows（大库 1–2 s、几十 MB 临时垃圾）
        val items = itemsSnapshot ?: organizeRepository.loadItems()
        val loadedAt = clock()
        val plan = CleanupPlanBuilder.build(
            items = items,
            now = createdAt,
            protections = base.copy(userKeptUris = base.userKeptUris + kept),
            id = id,
            createdAt = createdAt,
            category = category,
        )
        return BuiltPlan(
            plan = plan,
            protectionsMs = protectedAt - started,
            itemsMs = loadedAt - protectedAt,
            buildMs = clock() - loadedAt,
        )
    }

    /**
     * 现在的全量保护信号：数据源快照 ∪ 注入读取口的用户保留项。
     * 建方案（[buildPlan]）与补保护信号（[recheckProtections]）都从这里取——生成之后用户在去重结果里改的保留项，
     * 复用草稿与批准之前同样算数，不能只在建方案时并入。
     */
    private suspend fun currentProtections(): CleanupProtections {
        val base = protectionSource.snapshot()
        return base.copy(userKeptUris = base.userKeptUris + userKeptUris())
    }

    /**
     * 把现在的保护信号补到一份草稿上并落库（没有变化不写）：草稿生成之后才变成「必须保留」的成员从这里起
     * 不可勾选，也不再在勾选集里。信号同建方案（[currentProtections]，含注入读取口的用户保留项）；
     * [openPlan] 复用草稿与 [approve] 之前都走这里。调用方须已持有 [edits]。
     */
    private suspend fun recheckProtections(draft: CleanupPlan): CleanupPlan {
        val rechecked = CleanupPlanOps.applyLateProtections(draft, currentProtections())
        if (rechecked !== draft) {
            Logger.i(
                TAG,
                "late protections applied plan=${draft.id} dropped=${draft.selectedUris.size - rechecked.selectedUris.size}",
            )
            plans.save(rechecked)
        }
        return rechecked
    }

    /**
     * 唯一的写闸门：只有没过期的草稿、勾选非空、平台支持回收站、且没有别的方案在跑才会启动执行。
     * 批准前先把**现在**的保护信号补到草稿上（[recheckProtections]）：生成之后才变成「必须保留」的照片
     * （滑动整理 KEEP / 去重结果改保留项 / 人物被命名）不进执行清单，补完勾选为空同样按「未勾选」拒绝。
     * 超过 [DRAFT_TTL_MS] 的草稿按 [CleanupRejectReason.EXPIRED] 拒绝：从聊天卡「查看方案」进来、或页面开着没动的
     * 草稿，媒体库大概率已经变了，要重新打开生成。
     * [seen] = 用户点「批准清理」时页面显示的方案（方案页传 `plan.value`）：执行清单只取它的成员 ∩ 行里的勾选集——
     * 等锁期间方案若被原地重建，并进来的新候选用户没看过，不执行；[seen] 里的成员仍以行里的勾选为准，不能用
     * [CleanupPlan.selectedUris] 整份覆盖回去（排在批准前面的勾选改动已经落库）。不传（null）按行里的勾选集。
     * 批准 = 盖批准凭据（[CleanupPlanRepository.approve]，单语句、只对草稿行生效）；续跑与执行器都只认这张凭据。
     * 启动失败（执行器被占）时把方案退回草稿，用户稍后可再试；退回草稿的那一笔同时作废批准凭据
     * （[CleanupPlanRepository.updateStatus] 的规则）——之后哪怕被放弃，它也不会变成一份「可续跑」的清单。
     */
    suspend fun approve(planId: String, seen: CleanupPlan? = null): CleanupApproveResult = edits.withLock {
        val plan = plans.getPlan(planId)
            ?: return@withLock CleanupApproveResult.Rejected(CleanupRejectReason.NOT_FOUND)
        // 闸门按序检查：第一条不满足的原因即拒绝原因
        val refused = when {
            plan.status != CleanupPlanStatus.DRAFT -> CleanupRejectReason.NOT_DRAFT
            clock() - plan.createdAt > DRAFT_TTL_MS -> CleanupRejectReason.EXPIRED
            else -> null
        }
        if (refused != null) return@withLock CleanupApproveResult.Rejected(refused)
        // 用户点「批准清理」时看到的是 seen：等锁期间方案若被原地重建（D5 并进来的新重复组按默认勾上），
        // 那些用户没看过的候选不进执行清单。seen 里的成员照旧行里的勾选为准——排在批准前面的勾选改动已经落库
        // （取消勾选后立刻点批准，见 ViewModel），不能用 seen.selectedUris 整份覆盖回去。
        val seenUris = seen?.groups?.flatMapTo(mutableSetOf()) { group -> group.members.map { member -> member.uri } }
        val reviewed = if (seenUris == null) plan else plan.copy(selectedUris = plan.selectedUris intersect seenUris)
        // copy 恒为新实例：按勾选集内容比较，有候选被挡下才记日志、落库
        if (reviewed.selectedUris != plan.selectedUris) {
            Logger.i(
                TAG,
                "approve restricted to reviewed members plan=$planId dropped=${plan.selectedUris.size - reviewed.selectedUris.size}",
            )
            plans.save(reviewed)
        }
        val effective = recheckProtections(reviewed)
        val reason = when {
            effective.selectedUris.isEmpty() -> CleanupRejectReason.NOTHING_SELECTED
            !supported() -> CleanupRejectReason.UNSUPPORTED
            executor.isRunning -> CleanupRejectReason.BUSY
            else -> null
        }
        if (reason != null) return@withLock CleanupApproveResult.Rejected(reason)
        // 读方案与批准之间行可能已变（如被作废）：批准没落上同样按「不是草稿」拒绝
        if (!plans.approve(planId, clock())) {
            return@withLock CleanupApproveResult.Rejected(CleanupRejectReason.NOT_DRAFT)
        }
        if (executor.start(planId)) {
            CleanupApproveResult.Started
        } else {
            plans.updateStatus(planId, CleanupPlanStatus.DRAFT)
            CleanupApproveResult.Rejected(CleanupRejectReason.BUSY)
        }
    }

    /** 放弃草稿：置 CANCELLED（带完成时间）并作废批准凭据；写本身以「仍是草稿」为条件，非草稿行不动。 */
    suspend fun discard(planId: String) {
        plans.discardDraft(planId)
    }

    fun cancel(planId: String) = executor.cancel(planId)

    /** 撤销恢复（2026-12-05 战报卡「撤销」）：委托执行器走同一条回收站授权通道，语义见 [CleanupPlanExecutor.restoreExecuted]。 */
    suspend fun restoreExecuted(planId: String): CleanupRestoreResult = executor.restoreExecuted(planId)

    /**
     * 续跑：用户批准过、被停止或被中断的方案，从剩余项继续。只认批准凭据（[CleanupPlanOps.isResumable]）：
     * 作废的草稿同为 CANCELLED，绝不能续跑——那等于替用户执行一份他没批准（甚至明确放弃过）的清单。
     * 批准后没来得及启动（进程死在中间）的方案也算，用户批准过正是这份清单。
     * 没有剩余项也照常启动（已完成的除外）：执行器对空清单直接补成 COMPLETED 并发战报——停在「中途停止、
     * 其实已全部回收」的方案由此自愈，不会永远留在 CANCELLED / EXECUTING。平台不支持回收站时拒绝（同 [approve]）。
     * 启动抛异常（执行器读方案失败）时把状态复原、异常不漏给调用方。
     * 整段在 [edits] 里跑：两个调用方不能同时通过「执行器空闲」的检查、再由输家把赢家正在跑的行改回去。
     */
    @Suppress("TooGenericExceptionCaught") // 删除路径兜底：启动失败与复原写失败都只能记日志 + 复原，不得漏回作用域
    suspend fun retry(planId: String): Boolean = edits.withLock {
        val plan = plans.getPlan(planId) ?: return@withLock false
        val refused = plan.status == CleanupPlanStatus.COMPLETED || !CleanupPlanOps.isResumable(plan) ||
            !supported() || executor.isRunning
        if (refused) return@withLock false
        val previous = plan.status
        plans.updateStatus(planId, CleanupPlanStatus.EXECUTING)
        try {
            if (executor.start(planId)) return@withLock true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // 执行器把读方案的非取消异常原样抛出：行不能停在「EXECUTING 却没有任何东西在跑」
            Logger.e(TAG, "retry start failed, restoring status plan=$planId", error)
        }
        // 没抢到执行器 / 启动失败：状态复原（批准凭据保留，之后还能再试）；复原写失败只记日志——
        // 行留在 EXECUTING 仍可续跑，比把「没启动成」这个结论盖掉要好
        try {
            plans.updateStatus(planId, previous)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Logger.e(TAG, "cannot restore plan status plan=$planId status=$previous", error)
        }
        false
    }

    /** 任务适配器的控制口。 */
    suspend fun control(action: String, planId: String) {
        when (action) {
            CleanupExecuteTaskAdapter.ACTION_CANCEL -> cancel(planId)
            CleanupExecuteTaskAdapter.ACTION_RETRY -> retry(planId)
            else -> Logger.w(TAG, "unknown cleanup control action: $action")
        }
    }

    /** 静默回收当前是否可用（方案页「去开启」提示用）。 */
    suspend fun silentTrashAvailable(): Boolean = silentTrash()

    companion object {
        /** 草稿保鲜期：媒体库在这期间大概率已变，超时重新生成。 */
        const val DRAFT_TTL_MS: Long = 30L * 60 * 1000
        private const val TAG = "CleanupPlan"
    }
}
