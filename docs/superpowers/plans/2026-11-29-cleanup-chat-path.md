# AI 整理对话路径（CleanupPlan M2 · 对话路径）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让「对助手说一句话」也能走完 AI 清理闭环——用户在聊天里说「帮我清理相册」→ 路由到清理意图 → 助手调用 `prepare_cleanup_plan` → 聊天里出现方案摘要卡 → 点卡进方案页批准 → 执行 → 战报卡回联。

**Architecture:** 上游 spec《2026-11-22-agent-cleanup-design》§4 / §10 的对话路径半边，接在页面路径（计划《2026-11-29-cleanup-plan-m2》）已经落地的 `CleanupPlanCoordinator` / `CleanupPlanExecutor` 之上，不新造任何清理或删除通路。协议层在 shared commonMain（意图 `CLEANUP_PHOTOS`、三个 `AgentCommand`、三个 `@Tool`）；执行面是 app 层 `ChatCleanupTools`（只产出给 LLM 的文字结论，方案卡由端侧插入，uri 永不进 observation）；经 `ChatCleanupCapability` 注册进 `CapabilityRegistry`（CHAT 场景）。

**Tech Stack:** Kotlin / kotlinx.coroutines / Room / Jetpack Compose；shared commonMain 改意图契约、命令与工具面。

**范围边界**

- 做：本地 chat 链路（Koog `tool_calls`）的意图 + 三工具 + 能力 + 方案摘要卡；上游 spec §15 D5「无快照冷启动」（去重结果缺失 / 过旧 → 后台分析 → 更新草稿 → 回联，两个入口共用）；文档（文档并入页面路径计划的 Task 11）。
- 不做：云端 Agent 会话的设备工具（`CloudAgentToolContract`。云端会话至今只读，「写类工具入云端」是 ADR-018 决策 1a 层面的产品决定，另行决策；在 `IOS_TASK_STATUS.md` 记一行）；OpenUI `@Navigate("cleanup_plan")` 目标（原生方案卡已带入口，且要同步 server 提示词资产）；iOS 实现。

**工作区**：worktree `.worktrees/organize-home-v3`，分支 `feat/cleanup-plan-m2`。所有命令在 worktree 根执行。**前置**：页面路径 Task 1–10 与修复轮 R5 / R6 已提交（本计划依赖 `CleanupPlan.approvedAt`、`ChatScreen(onOpenCleanupPlan = …)`、`ChatCleanupReportPublisher` 的接线先例）。

**执行顺序**：C1（方案摘要卡）→ C2（shared 协议层）→ C3（执行面 + Capability + 装配）→ C4（D5 领域层 + 装配）→ C5（D5 界面）→ 页面路径 Task 11（文档）/ Task 12（门禁）。

---

## 硬规则（每个任务都适用）

- **删除红线**：对话路径永远不替用户批准。`execute_cleanup_plan` 只对「带批准凭据（`approvedAt != null`）」的方案续跑；草稿、作废的草稿一律拒绝并回引导文字。批准只发生在方案详情页的「批准清理」按钮。
- **[PRIVACY]**：给 LLM 的 observation 只含计数、字节、类目名与 planId；uri / 文件路径 / 缩略图不进 LLM 上下文。
- **失败可见**：后台生成方案的任何结局（成功 / 失败 / 没有可清理内容）都必须在聊天里留下一条可见消息；不许「说在生成」然后没有下文。
- **代码规范**：lambda 参数显式命名（禁隐式 `it`）、无通配 import、`com.mamba.picme.*` 不写全限定名；detekt 零新增；`@Composable` 函数 ≤ 80 行；object 内函数 ≤ 11、类内 ≤ 15。
- **[I18N]**：新增用户可见文案五语同步（附录 B）；给 LLM 的中文文案（`CleanupToolTexts`）不是用户可见文案，不入 strings。
- 提交信息用 Conventional Commits，结尾加 `Co-Authored-By: Claude Code <noreply@anthropic.com>`。
- 门禁命令：
  - `./gradlew :shared:jvmTest --console=plain`
  - `./gradlew :androidApp:testDebugUnitTest --tests "<包通配>" --console=plain`
  - detekt 条数不增（`grep -c -E "\.kt:[0-9]+:[0-9]+: " <日志>`）。

## 文件总览

| 文件 | 职责 | 任务 |
|------|------|------|
| shared `domain/chat/MessagePart.kt`、`ChatListFlattener.kt`、`ChatMessageProjection.kt`（改） | `data_cleanup_plan` part | C1 |
| `androidApp/.../domain/cleanup/CleanupPlanCardPublisher.kt`（新）+ `data/local/cleanup/ChatCleanupPlanCardPublisher.kt`（新） | 把方案卡 / 通知卡写进会话 | C1 |
| `androidApp/.../features/chat/components/CleanupPlanCardUi.kt`、`CleanupPlanPartBlock.kt`（新） | 卡片展示态映射 + 原生渲染 | C1 |
| `features/chat/ChatScreen.kt`、`features/main/MainPagerHost.kt`、`MainActivity.kt`、`di/AppContainer.kt`（改） | 卡片接线 | C1 |
| shared `intent/ChatIntentContract.kt`、`IntentRouter.kt`、`model/command/AgentCommands.kt`、`CommandRisk.kt`、`inference/remote/tool/ChatToolService.kt`（改） | 意图 / 命令 / 工具面 | C2 |
| `androidApp/.../domain/cleanup/CleanupToolTexts.kt`、`ChatCleanupTools.kt`（新） | 给 LLM 的文案 + 执行面 | C3 |
| `androidApp/.../features/chat/capability/ChatCleanupCapability.kt`（新）+ 注册 / 装配 / 命令展示名 | Capability | C3 |
| `androidApp/.../domain/cleanup/DedupCoverage.kt`、`CleanupDedupRefresher.kt`、`data/local/cleanup/DataDedupSignalsSource.kt`（新） | D5：覆盖状态、后台分析触发、草稿更新与回联观察者 | C4 |
| 方案页横幅 / 聊天方案卡更新态 / 聊天文案 | D5 界面 | C5 |

---

## Task C1: 方案摘要卡（聊天）

**目标**：`prepare_cleanup_plan` 执行后，聊天里出现一张原生方案卡（默认勾选 N 项、预计释放、分类明细、「查看方案」入口）。卡片只存 planId，数字实时读方案——用户在方案页改勾选、执行完成，卡片同步变化。

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/MessagePart.kt`、`ChatListFlattener.kt`、`ChatMessageProjection.kt`
- Modify: `shared/src/commonTest/.../domain/chat/MessagePartsCodecTest.kt`、`ChatListFlattenerTest.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlanCardPublisher.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/ChatCleanupPlanCardPublisher.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/components/CleanupPlanCardUi.kt`、`CleanupPlanPartBlock.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt`、`features/chat/ChatViewModel.kt`（`toUiModel` 穷尽分支）、`features/main/MainPagerHost.kt`、`MainActivity.kt`、`di/AppContainer.kt`
- Modify: 五个 `strings.xml`（附录 B 的 `cleanup_plan_card_*`、`cleanup_chat_*`）
- Test: `androidApp/src/test/java/com/mamba/picme/data/local/cleanup/ChatCleanupPlanCardPublisherTest.kt`、`features/chat/components/CleanupPlanCardUiTest.kt`

- [ ] **Step 1: 写失败测试**

shared：
- `MessagePartsCodecTest`：分类法锁 14 → 15（加 `data_cleanup_plan`）；新增 `cleanup plan part round trips with plan id and notice`。
- `ChatListFlattenerTest`：新增 `cleanup plan part flattens to its own content type`（断言 `TYPE_CLEANUP_PLAN`、key `c1:p0`）。

```kotlin
    @Test
    fun `cleanup plan part round trips with plan id and notice`() {
        val parts = listOf(
            MessagePart.CleanupPlan(partId = "p0", planId = "plan-1"),
            MessagePart.CleanupPlan(partId = "p0", planId = "", notice = CleanupPlanNotice.FAILED),
        )
        assertEquals(parts, decode(encode(parts)))
        assertEquals(PartCategory.DATA, parts.first().category)
    }
```

`ChatCleanupPlanCardPublisherTest`（Robolectric in-memory `AppDatabase`，照 `ChatHistoryRecallCapabilityTest` 的搭法；会话用 `chatSessionDao().insertSession(ChatSessionEntity(sessionId = "s1", title = "t"))` 建）：
1. `方案卡写进指定会话`——`chatMessageDao().getMessagesBySession("s1").first()` 多一行，`decodeParts()[0]` 等于 `MessagePart.CleanupPlan("p0", "plan-1")`，行 `type == "data_cleanup_plan"`。
2. `会话不存在时不写`——行数不变。
3. `通知卡带 notice 且 planId 为空串`。
4. `同一方案出两次卡是两行`（id 不重复，不被 REPLACE 覆盖）。

`CleanupPlanCardUiTest`（纯 JVM）：
1. `草稿按类目汇总已勾选项`——两组同类目分组合并成一行（count / bytes 相加）。
2. `没有勾选的类目不出行；大文件照片只在被勾选时出行`。
3. `已停止且批准过的方案保留入口，作废的草稿没有入口`（`canOpen`）。
4. `通知卡与缺失方案`——`notice != null` → `Notice`；读到 null → `Missing`；未读到 → `Loading`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

shared `MessagePart.kt`（文件末尾 `MessagePart` 之外加枚举；part 放在 Task 10 的 `CleanupReport` 之后）：

```kotlin
/** 方案摘要卡的通知态（后台慢路径的结局；此时 part 的 planId 为空串）。 */
@Serializable
enum class CleanupPlanNotice { FAILED, NOTHING_TO_CLEAN }
```

```kotlin
    /**
     * AI 清理方案摘要卡（Agent 清理 spec §10）：`prepare_cleanup_plan` 执行后由端侧插入。
     * 只存 [planId]——数字由卡片实时读方案（勾选 / 状态变化同步），不经 LLM；
     * [notice] 非空 = 通知卡（后台生成方案的结局），此时 [planId] 为空串。
     */
    @Serializable
    @SerialName("data_cleanup_plan")
    data class CleanupPlan(
        override val partId: String,
        val planId: String,
        val notice: CleanupPlanNotice? = null,
    ) : MessagePart {
        override val category: PartCategory get() = PartCategory.DATA
    }
```

`ChatListFlattener.kt`：`contentTypeOf` 加 `is MessagePart.CleanupPlan -> ChatListItem.TYPE_CLEANUP_PLAN`；`ChatListItem.Companion` 加

```kotlin
        /** AI 清理方案摘要卡（data_cleanup_plan，Agent 清理 M2 对话路径）。 */
        const val TYPE_CLEANUP_PLAN = "cleanup_plan"
```

`ChatMessageProjection.kt`：`projectChatRow` 加 `is MessagePart.CleanupPlan -> ChatRowProjection(CleanupPlanPartType, "", null)`，companion 加 `const val CleanupPlanPartType = "data_cleanup_plan"`（照 Task 10 的 `CleanupReportPartType` 写）。

`CleanupPlanCardPublisher.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.chat.CleanupPlanNotice

/**
 * 把 AI 清理的进展写进聊天会话（实现见 data/local/cleanup 的 `ChatCleanupPlanCardPublisher`）。
 * 只负责「插卡」，不含任何清理动作。
 */
interface CleanupPlanCardPublisher {
    /** 方案摘要卡：插进发起请求的会话 [sessionId]。part 只存 planId，卡片渲染时实时读方案。 */
    suspend fun publishPlanCard(sessionId: String, planId: String)

    /** 通知卡：后台生成方案的结局（失败 / 没有可清理内容）——快路径的结局直接回给 LLM。 */
    suspend fun publishNotice(sessionId: String, notice: CleanupPlanNotice)
}
```

`ChatCleanupPlanCardPublisher.kt`：

```kotlin
package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.insertPartsMessage
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.cleanup.CleanupPlanCardPublisher
import java.util.concurrent.atomic.AtomicInteger

/** [CleanupPlanCardPublisher] 的聊天落库实现：一条 assistant 消息、一个 `data_cleanup_plan` part。 */
class ChatCleanupPlanCardPublisher(
    private val chatMessageDao: ChatMessageDao,
    private val chatSessionDao: ChatSessionDao,
) : CleanupPlanCardPublisher {

    override suspend fun publishPlanCard(sessionId: String, planId: String) {
        insert(sessionId, MessagePart.CleanupPlan(partId = "p0", planId = planId), MODEL_PLAN)
    }

    override suspend fun publishNotice(sessionId: String, notice: CleanupPlanNotice) {
        insert(sessionId, MessagePart.CleanupPlan(partId = "p0", planId = "", notice = notice), MODEL_NOTICE)
    }

    /** 会话不存在就不写（不凭空建会话）；写入后刷新会话时间。 */
    private suspend fun insert(sessionId: String, part: MessagePart, modelUsed: String) {
        if (chatSessionDao.getSession(sessionId) == null) return
        chatMessageDao.insertPartsMessage(
            sessionId = sessionId,
            role = ModelInputRole.ASSISTANT,
            parts = listOf(part),
            // 同毫秒连发防主键碰撞被 REPLACE 覆盖（同 emitHtmlCardMessage 的序号兜底）
            id = "$MESSAGE_ID_PREFIX${System.currentTimeMillis()}_${seq.incrementAndGet()}",
            modelUsed = modelUsed,
        )
        chatSessionDao.touchSession(sessionId)
    }

    private companion object {
        val seq = AtomicInteger(0)
        const val MESSAGE_ID_PREFIX = "cleanup_plan_"
        const val MODEL_PLAN = "cleanup_plan"
        const val MODEL_NOTICE = "cleanup_notice"
    }
}
```

`CleanupPlanCardUi.kt`（纯映射）：

```kotlin
package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanStatus

/** 方案摘要卡里的一行：类目 + 已勾选张数 + 已勾选字节。 */
internal data class CleanupPlanCardRow(val category: CleanupCategory, val count: Int, val bytes: Long)

/** 方案摘要卡的展示态（纯映射，Compose 只读）。 */
internal sealed interface CleanupPlanCardState {
    /** 方案还在读（Room 首帧未到）。 */
    data object Loading : CleanupPlanCardState
    /** 后台生成方案的结局通知。 */
    data class Notice(val notice: CleanupPlanNotice) : CleanupPlanCardState
    /** 方案行已不存在。 */
    data object Missing : CleanupPlanCardState
    data class Ready(
        val status: CleanupPlanStatus,
        val selectedCount: Int,
        val reclaimBytes: Long,
        val protectedCount: Int,
        val rows: List<CleanupPlanCardRow>,
        /** 只列出来、没被勾选的大文件照片数（草稿态的说明行用）。 */
        val listedOnlyCount: Int,
        /** 已移入回收站 / 执行清单总数。 */
        val processedCount: Int,
        val freedBytes: Long,
        /** 用户批准过：被停止的方案还能从卡进方案页续跑；作废的草稿没有下一屏可去。 */
        val everApproved: Boolean,
    ) : CleanupPlanCardState {
        val canOpen: Boolean get() = status != CleanupPlanStatus.CANCELLED || everApproved
    }
}

internal object CleanupPlanCardUi {
    fun stateOf(notice: CleanupPlanNotice?, loaded: Boolean, plan: CleanupPlan?): CleanupPlanCardState = when {
        notice != null -> CleanupPlanCardState.Notice(notice)
        !loaded -> CleanupPlanCardState.Loading
        plan == null -> CleanupPlanCardState.Missing
        else -> ready(plan)
    }

    private fun ready(plan: CleanupPlan): CleanupPlanCardState.Ready {
        val rows = CleanupCategory.entries.mapNotNull { category ->
            val chosen = plan.groups
                .filter { group -> group.category == category }
                .flatMap { group -> group.members }
                .filter { member -> member.uri in plan.selectedUris }
            if (chosen.isEmpty()) {
                null
            } else {
                CleanupPlanCardRow(category, chosen.size, chosen.sumOf { member -> member.sizeBytes })
            }
        }
        return CleanupPlanCardState.Ready(
            status = plan.status,
            selectedCount = plan.selectedUris.size,
            reclaimBytes = plan.totalReclaimBytes,
            protectedCount = plan.protectedCount,
            rows = rows,
            listedOnlyCount = listedOnly(plan),
            processedCount = plan.executedUris.size,
            freedBytes = plan.freedBytes,
            everApproved = plan.approvedAt != null,
        )
    }

    private fun listedOnly(plan: CleanupPlan): Int = plan.groups
        .asSequence()
        .filter { group -> group.category == CleanupCategory.LARGE_PHOTO }
        .flatMap { group -> group.members.asSequence() }
        .count { member -> member.uri !in plan.selectedUris }
}
```

`CleanupPlanPartBlock.kt`：

```kotlin
package com.mamba.picme.features.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.features.gallery.dedup.cleanupCategoryLabelRes
import com.mamba.picme.features.gallery.dedup.formatBytes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/** 方案是否已读到：Room 首帧前是 [Loading]，读到 null 才算「方案不存在」。 */
private sealed interface PlanLoad {
    data object Loading : PlanLoad
    data class Read(val plan: CleanupPlan?) : PlanLoad
}

/**
 * AI 清理方案摘要卡（Agent 清理 M2 对话路径）：`data_cleanup_plan` part 的原生渲染。
 * 数字不落 part——按 planId 实时读方案，用户在方案页改勾选、执行完成，卡片同步。
 */
@Composable
fun CleanupPlanPartBlock(
    part: MessagePart.CleanupPlan,
    planFlow: (String) -> Flow<CleanupPlan?>,
    onOpenPlan: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val load by remember(part.planId) {
        planFlow(part.planId)
            .map<CleanupPlan?, PlanLoad> { plan -> PlanLoad.Read(plan) }
            .onStart { emit(PlanLoad.Loading) }
            .catch { emit(PlanLoad.Read(null)) }
    }.collectAsStateWithLifecycle(initialValue = PlanLoad.Loading)
    val state = remember(part.notice, load) {
        CleanupPlanCardUi.stateOf(
            notice = part.notice,
            loaded = load is PlanLoad.Read,
            plan = (load as? PlanLoad.Read)?.plan,
        )
    }
    CleanupPlanCard(planId = part.planId, state = state, onOpenPlan = onOpenPlan, modifier = modifier)
}

@Composable
private fun CleanupPlanCard(
    planId: String,
    state: CleanupPlanCardState,
    onOpenPlan: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.CleaningServices,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.cleanup_plan_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        when (state) {
            CleanupPlanCardState.Loading -> CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
            is CleanupPlanCardState.Notice -> NoticeLine(noticeText(state.notice))
            CleanupPlanCardState.Missing -> NoticeLine(stringResource(R.string.cleanup_plan_not_found))
            is CleanupPlanCardState.Ready -> {
                CleanupPlanCardHeadline(state)
                CleanupPlanCardRows(state)
                if (state.canOpen) {
                    TextButton(onClick = { onOpenPlan(planId) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cleanup_report_open_plan))
                    }
                }
            }
        }
    }
}

@Composable
private fun noticeText(notice: CleanupPlanNotice): String = when (notice) {
    CleanupPlanNotice.FAILED -> stringResource(R.string.cleanup_chat_prepare_failed)
    CleanupPlanNotice.NOTHING_TO_CLEAN -> stringResource(R.string.cleanup_chat_nothing_to_clean)
}

@Composable
private fun CleanupPlanCardHeadline(state: CleanupPlanCardState.Ready) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    when (state.status) {
        CleanupPlanStatus.DRAFT -> {
            NoticeLine(stringResource(R.string.cleanup_plan_reclaim_label))
            Text(
                text = formatBytes(state.reclaimBytes),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            NoticeLine(stringResource(R.string.cleanup_plan_summary, state.selectedCount))
        }
        CleanupPlanStatus.APPROVED, CleanupPlanStatus.EXECUTING -> {
            Text(
                text = stringResource(R.string.cleanup_plan_running, state.processedCount, state.selectedCount),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            NoticeLine(stringResource(R.string.cleanup_plan_reclaim_label) + " " + formatBytes(state.reclaimBytes))
        }
        CleanupPlanStatus.COMPLETED -> {
            Text(
                text = stringResource(R.string.cleanup_plan_done_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = formatBytes(state.freedBytes),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            NoticeLine(stringResource(R.string.cleanup_plan_done_sub, formatBytes(state.freedBytes), state.processedCount))
        }
        CleanupPlanStatus.CANCELLED -> NoticeLine(stringResource(R.string.cleanup_plan_card_closed))
    }
}

@Composable
private fun CleanupPlanCardRows(state: CleanupPlanCardState.Ready) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    state.rows.forEach { row ->
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(cleanupCategoryLabelRes(row.category)),
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.cleanup_plan_card_row, row.count, formatBytes(row.bytes)),
                fontSize = 13.sp,
                color = secondary,
            )
        }
    }
    if (state.protectedCount > 0) {
        NoticeLine(stringResource(R.string.cleanup_plan_protected_note, state.protectedCount))
    }
    if (state.listedOnlyCount > 0 && state.status == CleanupPlanStatus.DRAFT) {
        NoticeLine(stringResource(R.string.cleanup_plan_listed_hint))
    }
}

@Composable
private fun NoticeLine(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
```

接线：
- `ChatViewModel.toUiModel()` 的 `when (primary)` 加 `is MessagePart.CleanupPlan -> ChatMessageType.TEXT`（同 Task 10 的 `CleanupReport` 分支：数据卡由拍平 item 渲染，判型防御性落文本）。
- `ChatScreen` 参数追加（放在 Task 10 的 `onOpenCleanupPlan` 后面）：

```kotlin
    /** AI 清理方案卡的数据源：planId → 方案实时流（null = 方案不存在）。默认空流仅供预览 / 测试。 */
    cleanupPlanFlow: (String) -> Flow<CleanupPlan?> = { flowOf(null) },
```

  `when (item.contentType)` 加分支（紧跟 Task 10 的 `TYPE_CLEANUP_REPORT`）：

```kotlin
                                ChatListItem.TYPE_CLEANUP_PLAN -> {
                                    val part = item.part as? MessagePart.CleanupPlan ?: return@itemsIndexed
                                    CleanupPlanPartBlock(
                                        part = part,
                                        planFlow = cleanupPlanFlow,
                                        onOpenPlan = onOpenCleanupPlan,
                                    )
                                }
```

- `MainPagerHost` 参数追加同名 `cleanupPlanFlow: (String) -> Flow<CleanupPlan?> = { flowOf(null) }`，在 `MAIN_PAGE_CHAT -> ChatScreen(…)` 处透传。
- `MainActivity` 的 `MainPagerHost(…)` 调用处传 `cleanupPlanFlow = { planId -> app.container.cleanupPlanCoordinator.observePlan(planId) }`。
- `AppContainer`：接口 + 实现加 `val cleanupPlanCardPublisher: CleanupPlanCardPublisher`（`by lazy { ChatCleanupPlanCardPublisher(chatMessageDao, chatSessionDao) }`，DAO 取法照 Task 10 的 `ChatCleanupReportPublisher`）。

- [ ] **Step 4: 跑测试**：`./gradlew :shared:jvmTest --console=plain`；`./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.data.local.cleanup.*" --tests "com.mamba.picme.features.chat.components.*" --console=plain`；`./gradlew :androidApp:compileDebugKotlin --console=plain`；detekt 条数不增。
- [ ] **Step 5: 提交** `feat(chat): AI 清理方案摘要卡 data_cleanup_plan`

---

## Task C2: 协议层（意图 / 命令 / 工具面，shared commonMain）

**目标**：路由器认识「清理相册」；`ChatToolService` 多出三个工具；命令与风险分级登记到位。

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/ChatIntentContract.kt`、`IntentRouter.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/model/command/AgentCommands.kt`、`CommandRisk.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/tool/ChatToolService.kt`
- Modify（测试）: `shared/src/commonTest/.../intent/ChatIntentContractTest.kt`、`ChatRoutingPolicyTest.kt`、`IntentRouterTest.kt`、`.../model/command/CommandRiskTest.kt`、`.../runtime/capability/CommandTimeoutLayeringTest.kt`
- Modify（golden 重生）: `shared/src/jvmTest/resources/golden/chat_tool_inventory_golden.txt`、`chat_system_prompt_golden.txt`

- [ ] **Step 1: 写失败测试**

`ChatIntentContractTest`：

```kotlin
    @Test
    fun `cleanup photos allows only the cleanup tools and never approves for the user`() {
        // Agent 清理 spec §10：交付物 = 端侧方案卡 + 文字引导；批准与执行在方案页
        val def = ChatIntentContract.of(IntentId.CLEANUP_PHOTOS)
        assertEquals(
            setOf("prepare_cleanup_plan", "execute_cleanup_plan", "get_storage_story"),
            def.allowedTools.toSet(),
        )
        assertEquals(UiArtifact.TEXT_ONLY, def.uiContract)
    }
```

`ChatRoutingPolicyTest` 的 `single-intent fallbacks carry contract subset`：`expected` 映射加一行

```kotlin
            IntentId.CLEANUP_PHOTOS to setOf("prepare_cleanup_plan", "execute_cleanup_plan", "get_storage_story"),
```

并在 `non-gallery intents fall back to full agent loop` 的列表里加 `IntentId.CLEANUP_PHOTOS`。

`IntentRouterTest` 加一条门控用例：`router.route("清理一下", state, "2026-11-29", traceId = null)` 的 `path != RoutePath.GATED_PASSTHROUGH`（“清理”进强信号表；该文件的 `router` / `state` 夹具照既有用例抄）。

`CommandRiskTest`：`assertEquals(CommandRisk.DESTRUCTIVE, CommandRisk.ofMethod("execute_cleanup_plan"))`。

`CommandTimeoutLayeringTest` 加一条：

```kotlin
    @Test
    fun `cleanup dispatch timeout must be tighter than registry inner timeout`() {
        assertTrue(
            ChatToolService.CLEANUP_DISPATCH_TIMEOUT_MS < CommandExecutor.REGISTRY_COMMAND_TIMEOUT_MS,
            "层叠不变式破坏：清理 dispatch 超时 ${ChatToolService.CLEANUP_DISPATCH_TIMEOUT_MS}ms >= " +
                "registry 内层 ${CommandExecutor.REGISTRY_COMMAND_TIMEOUT_MS}ms"
        )
    }
```

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

`ChatIntentContract.kt`：`IntentId` 在 `SETTINGS` 之后加

```kotlin
    /** 清理 / 整理相册、腾空间（交付物 = 端侧方案卡 + 文字引导；批准与执行在方案页）。 */
    CLEANUP_PHOTOS,
```

`intents` 列表在 `SETTINGS` 与 `OPEN_QA` 之间加：

```kotlin
        IntentDef(
            id = IntentId.CLEANUP_PHOTOS,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = listOf("prepare_cleanup_plan", "execute_cleanup_plan", "get_storage_story"),
            ruleText = "清理相册 = prepare_cleanup_plan 出方案卡（端侧插卡，数字引擎算）→ 引导用户进方案页批准；" +
                "execute_cleanup_plan 只续跑已批准 / 被中断的方案，绝不代替用户批准",
        ),
```

`IntentRouter.kt`：
- `ROUTER_SYSTEM_PROMPT` 意图闭集在 `RENDER_RICH_HTML` 行后加一行

```
- CLEANUP_PHOTOS：清理/整理相册、腾出空间（"帮我清理相册""相册太乱了""删掉重复照片""空间不够了"），交付物=清理方案卡（端侧生成，助手不直接删除）
```

  示例段末尾加一行

```
用户"帮我清理相册腾点空间" → {"deliverable":"CLEANUP_PHOTOS","confidence":0.95,"isRefinement":false,"secondary":null,"person":null,"fromMs":null,"toMs":null,"label":null,"constraint":null,"hasFace":null}
```

- `GALLERY_STRONG_SIGNALS` 加 `"清理", "空间"`（“清理一下”“空间不够了”不带「相册」二字，否则被门控直通、进不了闭集分类）。

`AgentCommands.kt`：`LoadSkill` 之后加三个命令

```kotlin
    // ==================== AI 清理（Agent 清理 M2 对话路径） ====================

    /** 生成（或复用 30 分钟内的）AI 清理方案并把方案卡插入聊天。不写媒体库。 */
    data class PrepareCleanupPlan(
        override val commandId: Int = AgentIdGenerator.nextId()
    ) : AgentCommand()

    /**
     * 续跑一份清理方案：只对带批准凭据（用户在方案页点过「批准清理」）的方案生效；
     * 草稿 / 作废的草稿一律拒绝——这个命令永远不替用户批准。
     */
    data class ExecuteCleanupPlan(
        override val commandId: Int = AgentIdGenerator.nextId(),
        val planId: String
    ) : AgentCommand()

    /** 存储空间叙事（Agent 清理 M1 账本）：照片 / 视频 / 截图占用、来源账本、预计可释放。 */
    data class GetStorageStory(
        override val commandId: Int = AgentIdGenerator.nextId()
    ) : AgentCommand()
```

`getMethodName` 在 `is LoadSkill -> "load_skill"` 后加

```kotlin
            is PrepareCleanupPlan -> "prepare_cleanup_plan"
            is ExecuteCleanupPlan -> "execute_cleanup_plan"
            is GetStorageStory -> "get_storage_story"
```

`CommandRisk.ofMethod`：

```kotlin
            "delete_media", "share_media",
            // AI 清理执行 = 移入系统回收站（删除类）。只对已批准的方案续跑；不进 JS capability.dispatch 白名单
            "execute_cleanup_plan",
            -> DESTRUCTIVE
```

`ChatToolService.kt`：companion 加

```kotlin
        /**
         * AI 清理三工具（prepare_cleanup_plan / execute_cleanup_plan / get_storage_story）的外层 dispatch
         * 等待超时（毫秒）。大库冷读全量媒体行可到十几秒：取 24s，仍 < registry 内层 25s（层叠不变式，
         * `CommandTimeoutLayeringTest` 钉住）。方案生成另有自己的快路径预算，见 `ChatCleanupTools`。
         */
        internal const val CLEANUP_DISPATCH_TIMEOUT_MS = 24_000L
```

工具方法放在 `loadSkill` 之后（「AI 清理（Agent 清理 M2）」小节）：

```kotlin
    @Tool(customName = "prepare_cleanup_plan")
    @LLMDescription("按当前相册生成 AI 清理方案（重复照片、过期截图、社交 App 转存、大文件照片），端侧会把方案卡插入聊天。用户想清理/整理相册、腾出空间、删除重复或旧截图时调用。不会删除任何照片——清理只会在用户于方案页亲自批准后执行。无需参数。")
    suspend fun prepareCleanupPlan(): String =
        dispatchCommand(AgentCommand.PrepareCleanupPlan(), timeoutMillis = CLEANUP_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "execute_cleanup_plan")
    @LLMDescription("执行一份清理方案：只对用户已在方案页批准、或被中断/停止的方案续跑；方案未批准时不会删除任何内容并返回引导。用户说「执行/继续/开始清理」且已有方案时调用。planId 传 prepare_cleanup_plan 返回的方案 id，空串 = 最近一份未结束的方案。")
    suspend fun executeCleanupPlan(
        @LLMDescription("方案 id（prepare_cleanup_plan 返回的 planId）；空串 = 最近一份未结束的方案") planId: String
    ): String = dispatchCommand(
        AgentCommand.ExecuteCleanupPlan(planId = planId),
        timeoutMillis = CLEANUP_DISPATCH_TIMEOUT_MS
    )

    @Tool(customName = "get_storage_story")
    @LLMDescription("查询存储空间叙事：照片/视频/截图各占多少、一年以上旧截图数量、占用最多的来源 App、AI 清理口径的预计可释放空间。用户问空间不够、存储被什么占了、空间去哪了时调用；只问空间情况时用它，不要生成清理方案。无需参数。")
    suspend fun getStorageStory(): String =
        dispatchCommand(AgentCommand.GetStorageStory(), timeoutMillis = CLEANUP_DISPATCH_TIMEOUT_MS)
```

- [ ] **Step 4: 跑测试 + 重生 golden**：`./gradlew :shared:jvmTest --console=plain` 会因两个 golden 变红（工具清单多了三行）。按测试注释的约定重生：`POLANG_WRITE_GOLDEN=1 ./gradlew :shared:jvmTest --tests "*ToolPromptDeterminismTest*" --tests "*ChatSystemPromptGoldenTest*" --console=plain`，然后 `git diff shared/src/jvmTest/resources/golden/` 人工核对——**只应多出三行工具（字典序插入的 `execute_cleanup_plan` / `get_storage_story` / `prepare_cleanup_plan`）**，出现别的差异说明描述抄错了，改回去再跑。最后 `./gradlew :shared:jvmTest --console=plain` 全绿。
- [ ] **Step 5: 提交** `feat(chat): AI 清理对话协议——CLEANUP_PHOTOS 意图与三工具`

---

## Task C3: 执行面 + Capability + 装配

**目标**：三个工具真正落到 `CleanupPlanCoordinator` 上；注册进 `CapabilityRegistry`；聊天里的命令状态条显示本地化名称。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupToolTexts.kt`、`ChatCleanupTools.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/capability/ChatCleanupCapability.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`、`PoLangApplication.kt`（注册）、`domain/usecase/AiAgentUseCase.kt`（`mapAgentCommandToLegacy` 三个分支）、`features/common/chat/AgentChatComponents.kt`（显示名 + 图标）
- Modify: 五个 `strings.xml`（附录 B 的 `chat_cmd_*`）
- Test: `androidApp/src/test/java/com/mamba/picme/domain/cleanup/CleanupToolTextsTest.kt`、`ChatCleanupToolsTest.kt`、`features/chat/capability/ChatCleanupCapabilityTest.kt`；`features/chat/capability/ChatToolCapabilityCoverageTest.kt`（例外表 +3）

- [ ] **Step 1: 写失败测试**

`ChatCleanupToolsTest`（coroutines-test；夹具复用 `domain/cleanup/` 测试目录里 Task 7 的 `InMemoryCleanupPlanRepository` / `FakeOrganizeRepository` / `FakeCleanupTrashBackend`，协调器与执行器都用真实现，搭建方式照 `CleanupPlanCoordinatorTest`；发布器用一个记录调用的 fake；`scope = backgroundScope`，`prepareBudgetMs = 1_000`）：

1. `prepare 在预算内完成：先出卡再回带数字的结论`——结论含 `planId`、勾选数、类目名；`publishPlanCard` 被调一次；会话 id 透传。
2. `prepare 超预算：先回正在生成，完成后才出卡`（`loadItems()` 挂在一个闸门上；`advanceTimeBy(1_001)` 后返回 `PREPARING`、发布器零调用；开闸 `runCurrent()` 后恰好一张卡）。
3. `prepare 超预算且失败：补一张失败通知卡`。
4. `prepare 超预算且方案为空：放弃草稿并补「没有可清理内容」通知卡`。
5. `prepare 进行中再次调用：不重复生成、不出第二张卡`。
6. `prepare 平台不支持：回不支持文案，不触达协调器`。
7. `prepare 把去重里用户改过的保留项并进保护信号`（`userKeptUris` 返回 `{b}` → 方案默认勾选不含 b）。
8. `execute 对草稿拒绝且执行器零调用`（删除红线）。
9. `execute 对作废的草稿拒绝`（`status = CANCELLED`、`approvedAt == null`）。
10. `execute 对被停止且批准过的方案续跑`；`execute 对已批准但没启动的方案续跑`。
11. `execute 空串取最近一份未结束的方案`；`execute 已完成的方案回完成数字、不启动`；`execute 执行中回进行中、不重复启动`。
12. `storageStory 文本含三段占用、旧截图数、来源与预计可释放`。

`ChatCleanupCapabilityTest`（纯 JVM，fake gateway）：三条命令各路由到 gateway 的对应方法；`prepare 透传 context.memorySessionId、execute 透传 planId`；`Reply 映射 TextReply`；`Failure 映射 Error`；`不支持的命令回 METHOD_NOT_FOUND`；`执行面抛异常映射 INTERNAL_ERROR`；`CancellationException 原样上抛`。

`ChatToolCapabilityCoverageTest`：`exceptions` 加三项

```kotlin
        "prepare_cleanup_plan" to "ChatCleanupCapability（ChatCleanupTools 容器注入，2026-11-29 AI 清理对话路径）",
        "execute_cleanup_plan" to "ChatCleanupCapability（ChatCleanupTools 容器注入，2026-11-29 AI 清理对话路径）",
        "get_storage_story" to "ChatCleanupCapability（ChatCleanupTools 容器注入，2026-11-29 AI 清理对话路径）",
```

`CleanupToolTextsTest`：`summary 不含任何 uri`（方案成员 uri 取 `content://x/1` 之类，断言结论里不出现）；`summary 列出有勾选的类目与字节数`；`story 含三段互斥账目与来源`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

`CleanupToolTexts.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.StorageStory
import java.util.Locale

/**
 * 聊天清理工具给 LLM 的结论文案（中文；模型按用户语言转述）。只含计数、字节与引导，
 * 不含任何 uri / 文件路径（[PRIVACY]：方案明细不进 LLM 上下文）。
 */
internal object CleanupToolTexts {
    const val UNSUPPORTED =
        "当前设备不支持系统回收站（需要 Android 11 及以上），无法在这里清理。请如实告诉用户，并建议在系统相册里手动整理。"
    const val PREPARING =
        "清理方案正在后台生成，完成后方案卡会自动出现在聊天里。请告诉用户稍等片刻；不要重复调用本工具，也不要自己编造数字。"
    const val NOTHING_TO_CLEAN =
        "没有找到可以清理的内容：相册里没有重复照片、过期截图、低价值应用转存或大文件照片。请如实告诉用户，相册已经很干净。"
    const val NOT_APPROVED =
        "方案还没有被批准，所以没有执行任何清理。清理只会在用户亲自确认后进行：请用户点聊天里方案卡上的「查看方案」，" +
            "在方案页核对明细后点「批准清理」。不要替用户批准，也不要说已经开始清理。"
    const val DISCARDED =
        "这份方案已经作废（用户放弃了它，且从未批准），不能执行。用户想清理的话，请重新调用 prepare_cleanup_plan 生成新方案。"
    const val NO_PLAN = "还没有清理方案。请先调用 prepare_cleanup_plan 生成方案。"
    const val BUSY = "已有清理任务正在进行，完成后会自动发送战报。请用户等它结束，不要重复发起。"
    const val NOTHING_LEFT = "这份方案没有剩余可清理的内容。"
    const val STARTED =
        "已开始执行清理方案（用户此前已批准），进度可以在任务中心查看，完成后会自动发送战报。请简短告知用户即可。"

    private const val KB: Long = 1L shl 10
    private const val MB: Long = 1L shl 20
    private const val GB: Long = 1L shl 30
    private const val SOURCE_TOP_N = 5

    fun summary(plan: CleanupPlan): String {
        val categories = CleanupCategory.entries.mapNotNull { category -> categorySummary(plan, category) }
        val listed = plan.groups
            .filter { group -> group.category == CleanupCategory.LARGE_PHOTO }
            .sumOf { group -> group.members.size } - selected(plan, CleanupCategory.LARGE_PHOTO).size
        return "清理方案已生成，方案卡已由端侧插入聊天（planId: ${plan.id}）。" +
            "默认勾选 ${plan.selectedUris.size} 项，预计释放 ${bytes(plan.totalReclaimBytes)}。" +
            (if (categories.isEmpty()) "当前没有勾选任何内容。" else "分类：${categories.joinToString("、")}。") +
            (if (listed > 0) "另有 $listed 张大文件照片只是列出来供参考、默认不勾选。" else "") +
            (if (plan.protectedCount > 0) "已自动排除 ${plan.protectedCount} 张受保护的照片。" else "") +
            "下一步：请用户点方案卡上的「查看方案」，在方案页核对后点「批准清理」——清理只在用户批准后执行。" +
            "用一两句对话文字说明并引导即可，不要再画卡片重复展示这些数字；不要替用户批准，也不要说已经开始清理。"
    }

    fun done(plan: CleanupPlan): String =
        "这份方案已经清理完成：移入回收站 ${plan.executedUris.size} 项，释放 ${bytes(plan.freedBytes)}。" +
            "战报卡已发在聊天里。请简短告知用户，不需要再做任何操作。"

    fun story(story: StorageStory): String {
        val sources = story.sourceLedgers.take(SOURCE_TOP_N)
            .joinToString("、") { ledger -> "${label(ledger.source)} ${bytes(ledger.bytes)}" }
        return "存储概况（端侧统计）：相册共 ${bytes(story.totalBytes)}；" +
            "照片 ${bytes(story.photoPartBytes)}（不含截图）、视频 ${bytes(story.videoPartBytes)}（不含录屏）、" +
            "截图 ${bytes(story.screenshotPartBytes)}（含录屏）。" +
            "一年以上的旧截图 ${story.staleScreenshotCount} 张（${bytes(story.staleScreenshotBytes)}）。" +
            "占用最多的来源：$sources。" +
            "AI 清理口径预计可释放 ${bytes(story.reclaimBytes)}" +
            "（只含重复照片、过期截图、低价值应用转存，不含低质量照片）。" +
            if (story.reclaimBytes > 0) "用户想清理时调用 prepare_cleanup_plan 生成方案。" else ""
    }

    internal fun bytes(bytes: Long): String = when {
        bytes >= GB -> String.format(Locale.US, "%.2f GB", bytes.toDouble() / GB)
        bytes >= MB -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / MB)
        bytes >= KB -> String.format(Locale.US, "%.0f KB", bytes.toDouble() / KB)
        else -> "$bytes B"
    }

    private fun categorySummary(plan: CleanupPlan, category: CleanupCategory): String? {
        val chosen = selected(plan, category)
        if (chosen.isEmpty()) return null
        val total = chosen.sumOf { member -> member.sizeBytes }
        return "${label(category)} ${chosen.size} 项（${bytes(total)}）"
    }

    private fun selected(plan: CleanupPlan, category: CleanupCategory): List<CleanupPlanMember> = plan.groups
        .filter { group -> group.category == category }
        .flatMap { group -> group.members }
        .filter { member -> member.uri in plan.selectedUris }

    private fun label(category: CleanupCategory): String = when (category) {
        CleanupCategory.EXACT_DUP -> "完全重复的照片"
        CleanupCategory.VISUAL_DUP -> "相似的照片"
        CleanupCategory.STALE_SCREENSHOT -> "过期截图"
        CleanupCategory.APP_NOISE -> "低价值应用转存"
        CleanupCategory.LARGE_PHOTO -> "大文件照片"
    }

    private fun label(source: AppSource): String = when (source) {
        AppSource.CAMERA -> "相机"
        AppSource.WECHAT -> "微信"
        AppSource.QQ -> "QQ"
        AppSource.WHATSAPP -> "WhatsApp"
        AppSource.TELEGRAM -> "Telegram"
        AppSource.INSTAGRAM -> "Instagram"
        AppSource.MESSENGER -> "Messenger"
        AppSource.DOWNLOAD -> "下载"
        AppSource.SCREENSHOTS -> "截图"
        AppSource.OTHER -> "其他"
    }
}
```

（`bytes` 里 `bytes.toDouble() / GB` 的 `GB` 是 Long，`Double / Long` 合法。）

`ChatCleanupTools.kt`：

```kotlin
@file:Suppress("TooGenericExceptionCaught") // 删除类功能的兜底：catch(Exception) 只记日志并把失败落成可见结局

package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.organize.OrganizeCategorizer
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.repository.OrganizeRepository
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** 聊天清理工具的结论：[Reply] 是给 LLM 的事实与引导；[Failure] 由 Capability 映射成 `Error:` observation。 */
sealed interface CleanupToolResult {
    data class Reply(val text: String) : CleanupToolResult
    data class Failure(val message: String) : CleanupToolResult
}

/** 聊天清理工具的执行面（实现 [ChatCleanupTools]；Capability 经它解耦，单测用 fake）。 */
interface ChatCleanupGateway {
    suspend fun prepare(sessionId: String): CleanupToolResult
    suspend fun execute(planId: String): CleanupToolResult
    suspend fun storageStory(): CleanupToolResult
}

/**
 * 聊天里的 AI 清理工具面（Agent 清理 spec §10 三能力的执行点）。
 * - `prepare`：走 [CleanupPlanCoordinator.openPlan]（复用 30 分钟内的草稿），方案卡由端侧插进发起请求的会话。
 *   工具调用有 20s 级的超时，大库冷读可能更慢——所以只等 [prepareBudgetMs]：没好就先回「正在生成」，
 *   结局（卡 / 失败 / 没有可清理内容）由后台补进会话，绝不出现「说在生成然后没下文」。
 * - `execute`：**永不批准**。只对 `CleanupPlanOps.isResumable(plan)`（带批准凭据且已离开草稿态）的方案续跑；草稿、作废的草稿一律拒绝。
 * - `storageStory`：同步算账本，只回计数与字节。
 */
class ChatCleanupTools(
    private val coordinator: CleanupPlanCoordinator,
    private val executor: CleanupPlanExecutor,
    private val plans: CleanupPlanRepository,
    private val organizeRepository: OrganizeRepository,
    private val publisher: CleanupPlanCardPublisher,
    /** 去重结果页里用户改过的保留项（保护信号，永不默认勾选）。 */
    private val userKeptUris: suspend () -> Set<String>,
    private val supported: () -> Boolean,
    private val scope: CoroutineScope,
    private val prepareBudgetMs: Long = PREPARE_BUDGET_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ChatCleanupGateway {

    /** 进行中的方案生成（同一时刻只起一个；后来的调用直接回「正在生成」）。 */
    private val preparing = AtomicReference<Deferred<Result<CleanupPlan>>?>()
    private val prepareMutex = Mutex()

    override suspend fun prepare(sessionId: String): CleanupToolResult {
        if (!supported()) return CleanupToolResult.Reply(CleanupToolTexts.UNSUPPORTED)
        return prepareMutex.withLock {
            if (preparing.get()?.isCompleted == false) {
                return@withLock CleanupToolResult.Reply(CleanupToolTexts.PREPARING)
            }
            val deferred = launchPreparation(sessionId)
            preparing.set(deferred)
            val outcome = withTimeoutOrNull(prepareBudgetMs) { deferred.await() }
            if (outcome == null) return@withLock watchSlowPath(deferred, sessionId)
            outcome.fold(
                onSuccess = { plan -> settlePrepared(plan) },
                onFailure = { error -> CleanupToolResult.Failure(error.message ?: error.javaClass.simpleName) },
            )
        }
    }

    override suspend fun execute(planId: String): CleanupToolResult {
        if (!supported()) return CleanupToolResult.Reply(CleanupToolTexts.UNSUPPORTED)
        val plan = resolvePlan(planId) ?: return CleanupToolResult.Reply(CleanupToolTexts.NO_PLAN)
        return when {
            plan.status == CleanupPlanStatus.COMPLETED -> CleanupToolResult.Reply(CleanupToolTexts.done(plan))
            // 删除红线：没有批准凭据（草稿 / 作废的草稿）一律不执行
            !CleanupPlanOps.isResumable(plan) -> unapproved(plan)
            executor.isRunning -> CleanupToolResult.Reply(CleanupToolTexts.BUSY)
            CleanupPlanOps.remainingUris(plan).isEmpty() -> CleanupToolResult.Reply(CleanupToolTexts.NOTHING_LEFT)
            coordinator.retry(plan.id) -> CleanupToolResult.Reply(CleanupToolTexts.STARTED)
            else -> CleanupToolResult.Reply(CleanupToolTexts.BUSY)
        }
    }

    override suspend fun storageStory(): CleanupToolResult {
        val now = clock()
        val items = organizeRepository.loadItems()
        val story = StorageStory.of(items, OrganizeCategorizer.board(items, now), now)
        return CleanupToolResult.Reply(CleanupToolTexts.story(story))
    }

    /** 空串 = 最近一份未结束的方案（用户说「执行吧」时模型不一定带着 planId）。 */
    private suspend fun resolvePlan(planId: String): CleanupPlan? {
        val id = planId.ifBlank { plans.latestOpenPlan()?.id ?: return null }
        return plans.getPlan(id)
    }

    private fun unapproved(plan: CleanupPlan): CleanupToolResult.Reply = CleanupToolResult.Reply(
        if (plan.status == CleanupPlanStatus.DRAFT) CleanupToolTexts.NOT_APPROVED else CleanupToolTexts.DISCARDED,
    )

    /** 后台生成永不抛（取消除外）：失败也落成 `Result.failure`，不让异常漏进 applicationScope。 */
    private fun launchPreparation(sessionId: String): Deferred<Result<CleanupPlan>> = scope.async {
        val outcome: Result<CleanupPlan> = try {
            Result.success(coordinator.openPlan(userKeptUris()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        outcome.getOrNull()?.takeIf { plan -> plan.groups.isNotEmpty() }?.let { plan -> publishCard(sessionId, plan) }
        outcome
    }

    private suspend fun settlePrepared(plan: CleanupPlan): CleanupToolResult {
        if (plan.groups.isNotEmpty()) return CleanupToolResult.Reply(CleanupToolTexts.summary(plan))
        coordinator.discard(plan.id) // 没有可清理内容：不留一份空草稿
        return CleanupToolResult.Reply(CleanupToolTexts.NOTHING_TO_CLEAN)
    }

    private fun watchSlowPath(deferred: Deferred<Result<CleanupPlan>>, sessionId: String): CleanupToolResult {
        scope.launch {
            runCatching { finishSlowPath(deferred, sessionId) }.onFailure { error ->
                if (error is CancellationException) throw error
                Logger.e(TAG, "slow path finish failed", error)
            }
        }
        return CleanupToolResult.Reply(CleanupToolTexts.PREPARING)
    }

    private suspend fun finishSlowPath(deferred: Deferred<Result<CleanupPlan>>, sessionId: String) {
        val outcome = deferred.await()
        val plan = outcome.getOrNull()
        when {
            plan == null -> publisher.publishNotice(sessionId, CleanupPlanNotice.FAILED)
            plan.groups.isEmpty() -> {
                coordinator.discard(plan.id)
                publisher.publishNotice(sessionId, CleanupPlanNotice.NOTHING_TO_CLEAN)
            }
        }
    }

    private suspend fun publishCard(sessionId: String, plan: CleanupPlan) {
        runCatching { publisher.publishPlanCard(sessionId, plan.id) }
            .onFailure { error ->
                if (error is CancellationException) throw error
                Logger.e(TAG, "plan card publish failed id=${plan.id}", error)
            }
    }

    companion object {
        /** 工具调用内等待方案生成的预算；超了先回「正在生成」，结局由后台补进会话。 */
        const val PREPARE_BUDGET_MS: Long = 8_000L
        private const val TAG = "CleanupChat"
    }
}
```

`ChatCleanupCapability.kt`：

```kotlin
@file:Suppress("TooGenericExceptionCaught") // 通用兜底：catch(Exception) 转 Error action，已记录日志
package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.capability.BaseCapability
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.PageContext
import com.mamba.picme.agent.core.runtime.state.SceneManager
import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.cleanup.ChatCleanupGateway
import com.mamba.picme.domain.cleanup.CleanupToolResult
import kotlin.coroutines.cancellation.CancellationException

/**
 * Chat 场景 AI 清理 Capability（Agent 清理 spec §10）：把三个工具命令交给 [ChatCleanupGateway]。
 * 构造注入（容器装配），直接持有执行面——它是应用级对象，不像 `ChatViewModel` delegate 那样
 * 绑着页面生命周期，所以不用 WeakReference。方案卡由执行面直接写进会话
 * （`context.memorySessionId` = 当轮聊天会话）。
 */
class ChatCleanupCapability(private val tools: ChatCleanupGateway) : BaseCapability() {

    override val name: String = "chat_cleanup"
    override val description: String = "AI 清理：生成清理方案、续跑已批准的方案、查询存储空间叙事"

    override fun activeScenes(): List<SceneManager.Scene> = listOf(SceneManager.Scene.CHAT)

    override fun supportedCommands(): List<String> = listOf(METHOD_PREPARE, METHOD_EXECUTE, METHOD_STORY)

    override fun getCommandDescription(command: String): String = when (command) {
        METHOD_PREPARE -> "生成（或复用 30 分钟内的）AI 清理方案并把方案卡插入聊天。不删除任何照片。"
        METHOD_EXECUTE -> "续跑已批准 / 被中断的清理方案。参数: plan_id（空串 = 最近一份未结束的方案）"
        METHOD_STORY -> "查询存储空间叙事（照片 / 视频 / 截图占用、来源账本、预计可释放）"
        else -> "未知命令"
    }

    override suspend fun execute(
        command: AgentCommand,
        context: AgentContext,
        pageContext: PageContext?
    ): Result<AgentAction> {
        val action: AgentAction = try {
            dispatch(command, context, tools)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "Cleanup tool failed", e)
            AgentAction.Error(
                commandId = command.commandId,
                errorCode = AgentErrorCode.INTERNAL_ERROR,
                message = "AI 清理失败：${e.message ?: "未知错误"}",
            )
        }
        return Result.success(action)
    }

    private suspend fun dispatch(
        command: AgentCommand,
        context: AgentContext,
        tools: ChatCleanupGateway,
    ): AgentAction {
        val result = when (command) {
            is AgentCommand.PrepareCleanupPlan -> tools.prepare(context.memorySessionId)
            is AgentCommand.ExecuteCleanupPlan -> tools.execute(command.planId)
            is AgentCommand.GetStorageStory -> tools.storageStory()
            else -> return AgentAction.Error(
                commandId = command.commandId,
                errorCode = AgentErrorCode.METHOD_NOT_FOUND,
                message = "ChatCleanupCapability 不支持此命令",
            )
        }
        return when (result) {
            is CleanupToolResult.Reply -> AgentAction.TextReply(commandId = command.commandId, message = result.text)
            is CleanupToolResult.Failure -> AgentAction.Error(
                commandId = command.commandId,
                errorCode = AgentErrorCode.INTERNAL_ERROR,
                message = result.message,
            )
        }
    }

    companion object {
        const val METHOD_PREPARE = "prepare_cleanup_plan"
        const val METHOD_EXECUTE = "execute_cleanup_plan"
        const val METHOD_STORY = "get_storage_story"
        private const val TAG = "ChatCleanupCapability"
    }
}
```

装配：
- `AppContainer` 接口 + 实现：

```kotlin
    /** AI 清理对话路径（Agent 清理 M2）：三工具的执行面 + Capability。 */
    val chatCleanupTools: ChatCleanupGateway by lazy {
        ChatCleanupTools(
            coordinator = cleanupPlanCoordinator,
            executor = cleanupPlanExecutor,
            plans = cleanupPlanRepository,
            organizeRepository = organizeRepository,
            publisher = cleanupPlanCardPublisher,
            userKeptUris = { dedupUserKeptUris.first() },
            supported = { TrashPlatform.current.supportsTrashRequest },
            scope = userTaskScope,
        )
    }
    val chatCleanupCapability: ChatCleanupCapability by lazy { ChatCleanupCapability(chatCleanupTools) }
```

  （接口里声明类型、实现里 `by lazy`，照 `chatHistoryRecallCapability` 的写法；`dedupUserKeptUris` 由页面路径 Task 9 落地——若它还不存在，报告 NEEDS_CONTEXT。）
- `PoLangApplication.initializeCapabilities()` 在 `chatHistoryRecallCapability` 之后：

```kotlin
        orchestrator.registerCapability(container.chatCleanupCapability)
        Logger.i(TAG, "- ChatCleanupCapability: CHAT-scoped AI cleanup tools (plan card / resume / storage story)")
```

- `AiAgentUseCase.mapAgentCommandToLegacy` 加三个分支（照相邻先例转文本）：

```kotlin
            is AgentCommand.PrepareCleanupPlan -> AiAgentCommand.TextReply("生成 AI 清理方案")
            is AgentCommand.ExecuteCleanupPlan -> AiAgentCommand.TextReply("续跑 AI 清理方案")
            is AgentCommand.GetStorageStory -> AiAgentCommand.TextReply("查询存储空间叙事")
```

- `AgentChatComponents.kt`：`getAgentCommandDisplayName` 三个分支（附录 B 的 `chat_cmd_*`）；`resolveCommandIcon` 三个分支都用 `Icons.Rounded.CleaningServices`（与任务中心 `CLEANUP_EXECUTE` 同图标）。

- [ ] **Step 4: 跑测试**：`./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.cleanup.*" --tests "com.mamba.picme.features.chat.capability.*" --tests "com.mamba.picme.domain.usecase.*" --console=plain`；`./gradlew :androidApp:compileDebugKotlin --console=plain`；detekt 条数不增。
- [ ] **Step 5: 提交** `feat(chat): AI 清理对话路径——执行面、Capability 与装配`

---

## Task C4: D5 无快照冷启动——后台分析 → 更新草稿 → 回联（领域层 + 装配）

**目标**：上游 spec §15 D5。去重结果缺失或过旧（24h 内没有完成过的去重扫描）时，「让 AI 整理」与 `prepare_cleanup_plan` 仍然即时出方案（过期截图 / 应用转存 / 大文件），同时在后台把去重分析跑起来；分析完成后把重复照片并进**同一份草稿**（同一个 id，方案页与聊天里的方案卡随之刷新），并向聊天回联一张「分析完成，方案已更新」的卡。不做这一步，从没跑过去重扫描的用户第一次拿到的方案里没有重复照片，而且没人告诉他。

**背景事实**
- 后台分析的机器是 M1 的 `PreAnalysisScheduler.runNowAsync(trigger)`：manual 触发豁免充电 / 亮屏守卫，只在 TAG 扫描活跃时跳过；去重结果缺失或 ≥ 24h 过旧时「元数据回填 → `DedupScanService`」，扫描作为 `DEDUP_SCAN` 用户任务出现在任务中心（可暂停 / 取消）。
- 「上次去重完成时间」= `DEDUP_SCAN` 任务行（`DedupScanTaskAdapter.TASK_ID`）处于 COMPLETED 时的 `updatedAt`（`UserTaskRegistry.tasks` 是响应式的）。
- 「正在分析」= `DedupScanService.sessionProgress`（伴生 `StateFlow`）的状态为 RUNNING / PAUSED。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/DedupCoverage.kt`（`DedupCoverage` / `DedupCoverageRules` / `DedupSignalsSource` / `CleanupDedupHook`）
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupDedupRefresher.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/DataDedupSignalsSource.kt`
- Modify: `domain/cleanup/CleanupPlan.kt`（`CleanupPlanOps.carryOverSelection`）、`CleanupPlanCoordinator.kt`（`buildPlan` / `rebuild` / 钩子）、`CleanupPlanCardPublisher.kt`（`publishUpdated`）+ `data/local/cleanup/ChatCleanupPlanCardPublisher.kt`
- Modify: `service/organize/PreAnalysisScheduler.kt`（新触发源）、`di/AppContainer.kt`、`PoLangApplication.kt`（启动观察者）
- Test: `domain/cleanup/DedupCoverageTest.kt`、`CleanupDedupRefresherTest.kt`、`CleanupPlanCoordinatorTest.kt`（补）、`CleanupPlanTest.kt`（补）、`data/local/cleanup/DataDedupSignalsSourceTest.kt`

- [ ] **Step 1: 写失败测试**

`DedupCoverageTest`（纯 JVM）：
1. `方案生成后才完成的分析是可更新`
2. `生成前 24h 内完成过是新鲜`
3. `结果缺失或过旧：在跑是分析中，没跑是过期`
4. `恰好 24h 视为过期`（边界）

`CleanupPlanTest` 补：`更新草稿时取消的勾选保持取消、加选的保持选中、新候选按默认勾选`（旧方案 a/b/c 可选，默认勾 a/b，用户取消 a、加选 c；新方案默认勾 a/b/d → 结果 {b, c, d}）。

`CleanupPlanCoordinatorTest` 补：
1. `生成草稿前去重结果过旧则触发钩子`
2. `复用 30 分钟内的草稿同样触发钩子`
3. `rebuild 保持 id、刷新 createdAt、带上用户改过的勾选并落库`
4. `rebuild 对非草稿返回 null 且不写库`

`CleanupDedupRefresherTest`（coroutines-test）：
1. `结果新鲜时不触发`
2. `结果过旧且没在跑时触发一次；已在跑时不重复触发`
3. `observeCoverage 随信号变化`（Fresh → Updatable）
4. `分析完成后更新 30 分钟内的草稿并回联`（`onRefreshed` 收到新方案，id 不变）
5. `完成时间不晚于草稿时不更新`、`草稿超过 30 分钟不更新`、`没有草稿不更新`
6. `回联抛异常不炸观察者`（`onRefreshed` 抛 → 观察者仍在，后续完成仍能处理）
7. `启动时的首个值不触发更新`（`drop(1)`）

`DataDedupSignalsSourceTest`（coroutines-test）：`只认 COMPLETED 的去重任务且去重`、`RUNNING / PAUSED 为在跑，COMPLETED / null 为没在跑`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

`DedupCoverage.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.PreAnalysisConditions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** 方案生成后，重复照片分析（去重扫描）相对这份方案的状态（Agent 清理 spec §15 D5）。 */
sealed interface DedupCoverage {
    /** 生成方案前 24h 内完成过分析：方案里的重复组可信。 */
    data object Fresh : DedupCoverage
    /** 结果缺失或过旧，分析正在后台跑；完成后会自动并入方案。 */
    data object Analyzing : DedupCoverage
    /** 结果缺失或过旧，且现在没有分析在跑（触发被跳过，或从没触发过）。 */
    data object Stale : DedupCoverage
    /** 方案生成之后分析出了新结果——这份方案可能缺重复照片。 */
    data object Updatable : DedupCoverage
}

/** 去重分析的现场信号（实现见 data/local/cleanup 的 `DataDedupSignalsSource`）；两个流都是去重后的状态量。 */
interface DedupSignalsSource {
    /** 上次去重扫描完成的时间；没有完成记录为 null。 */
    val lastCompletedAt: Flow<Long?>

    /** 去重扫描是否正在进行（RUNNING / PAUSED）。 */
    val scanning: Flow<Boolean>

    companion object {
        /** 无信号源（单测 / 预览）：永远「从未分析、也没在跑」。 */
        val NONE: DedupSignalsSource = object : DedupSignalsSource {
            override val lastCompletedAt: Flow<Long?> = flowOf(null)
            override val scanning: Flow<Boolean> = flowOf(false)
        }
    }
}

/** 生成 / 复用草稿前的去重分析钩子（D5；实现 = `CleanupDedupRefresher.ensureAnalysis`）。 */
fun interface CleanupDedupHook {
    /** 返回是否触发了后台分析。 */
    suspend fun ensureAnalysis(): Boolean

    companion object {
        val NONE: CleanupDedupHook = CleanupDedupHook { false }
    }
}

object DedupCoverageRules {
    /** 去重结果有效期，与后台预分析同口径。 */
    const val STALE_MS: Long = PreAnalysisConditions.DEDUP_STALE_MS

    fun at(planCreatedAt: Long, lastCompletedAt: Long?, scanning: Boolean): DedupCoverage = when {
        // 方案生成之后才完成的分析 = 新结果（优先于 Fresh：生成时数据再新，新结果仍可能多出重复组）
        lastCompletedAt != null && lastCompletedAt > planCreatedAt -> DedupCoverage.Updatable
        lastCompletedAt != null && planCreatedAt - lastCompletedAt < STALE_MS -> DedupCoverage.Fresh
        scanning -> DedupCoverage.Analyzing
        else -> DedupCoverage.Stale
    }
}
```

`CleanupPlanOps` 加：

```kotlin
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
```

`CleanupPlanCoordinator`（构造参数追加 `dedupHook: CleanupDedupHook = CleanupDedupHook.NONE`）：
- 把 `prepareDraft` 里的构建抽成私有 `buildPlan(userKeptUris, id, createdAt, category: CleanupCategory? = null): CleanupPlan`（`protectionSource.snapshot()` + `CleanupPlanBuilder.build(…, category = category)`）。`prepareDraft` / `openPlan` 已经带 `category` 参数（整理首页点建议行进「只含这一类」的方案，2026-11-29 用户决定）——不要动它们的签名语义。
- `prepareDraft` 开头与 `openPlan` 的复用分支各加一行 `dedupHook.ensureAnalysis()`。
- 新增：

```kotlin
    /**
     * 用当前快照重建一份草稿（同一个 id，createdAt 取现在）：去重分析完成后把新结果并进来。
     * 用户改过的勾选原样带过去；已不是草稿返回 null。
     */
    suspend fun rebuild(current: CleanupPlan, userKeptUris: Set<String> = emptySet()): CleanupPlan? =
        withContext(ioDispatcher) {
            val latest = plans.getPlan(current.id) ?: return@withContext null
            if (latest.status != CleanupPlanStatus.DRAFT) return@withContext null
            val now = clock()
            // 范围原样带过去：单类方案（首页点建议行进来的）重建后仍只含这一类
            val fresh = CleanupPlanOps.carryOverSelection(latest, buildPlan(userKeptUris, latest.id, now, latest.scopeCategory))
            plans.save(fresh)
            fresh
        }
```

`CleanupDedupRefresher.kt`：

```kotlin
@file:Suppress("TooGenericExceptionCaught") // 观察者跑在无异常处理器的应用级作用域：任何失败只能记日志

package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * D5 无快照冷启动（Agent 清理 spec §15）：去重结果缺失 / 过旧时把后台分析跑起来，
 * 分析完成后更新草稿并回联。方案本身始终即时出（过期截图 / 应用转存 / 大文件），不等分析。
 */
class CleanupDedupRefresher(
    private val coordinator: CleanupPlanCoordinator,
    private val plans: CleanupPlanRepository,
    private val signals: DedupSignalsSource,
    private val startAnalysis: () -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CleanupDedupHook {

    /** 生成 / 复用草稿前调用（经 [CleanupDedupHook]）：结果过旧且没在跑 → 触发后台分析。 */
    override suspend fun ensureAnalysis(): Boolean {
        val coverage = DedupCoverageRules.at(clock(), signals.lastCompletedAt.first(), signals.scanning.first())
        if (coverage != DedupCoverage.Stale) return false
        Logger.i(TAG, "dedup results stale, starting background analysis")
        startAnalysis()
        return true
    }

    /** 方案相对去重分析的实时状态（方案页横幅用）。 */
    fun observeCoverage(plan: CleanupPlan): Flow<DedupCoverage> =
        combine(signals.lastCompletedAt, signals.scanning) { last, scanning ->
            DedupCoverageRules.at(plan.createdAt, last, scanning)
        }

    /**
     * 应用级观察者：每次去重分析完成，若 30 分钟内生成过草稿且这次完成晚于它，就原地更新这份草稿
     * （同一个 id，方案页与聊天方案卡随之刷新），并经 [onRefreshed] 回联。
     * 启动时的首个值（历史完成记录）不触发。
     */
    fun start(scope: CoroutineScope, onRefreshed: suspend (CleanupPlan) -> Unit): Job = scope.launch {
        signals.lastCompletedAt.drop(1).filterNotNull().collect { completedAt ->
            try {
                refreshAfter(completedAt, onRefreshed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "dedup refresh failed", e)
            }
        }
    }

    private suspend fun refreshAfter(completedAt: Long, onRefreshed: suspend (CleanupPlan) -> Unit) {
        val draft = plans.latestOpenPlan() ?: return
        val tooOld = clock() - draft.createdAt > CleanupPlanCoordinator.DRAFT_TTL_MS
        if (draft.status != CleanupPlanStatus.DRAFT || tooOld || completedAt <= draft.createdAt) return
        val refreshed = coordinator.rebuild(draft) ?: return
        Logger.i(TAG, "plan refreshed after dedup analysis id=${refreshed.id}")
        onRefreshed(refreshed)
    }

    private companion object {
        const val TAG = "CleanupDedup"
    }
}
```


`DataDedupSignalsSource.kt`：

```kotlin
package com.mamba.picme.data.local.cleanup

import com.mamba.picme.domain.cleanup.DedupSignalsSource
import com.mamba.picme.domain.dedup.DedupScanProgress
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.usertask.DedupScanTaskAdapter
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [DedupSignalsSource] 的生产实现：任务注册表里的 `DEDUP_SCAN` 行 + 去重服务的进程级会话流。 */
class DataDedupSignalsSource(
    tasks: Flow<List<UserTask>>,
    scanProgress: StateFlow<DedupScanProgress?>,
) : DedupSignalsSource {

    /** 只认 COMPLETED：失败 / 取消的任务行不算有效结果（与后台预分析同口径）。 */
    override val lastCompletedAt: Flow<Long?> = tasks
        .map { list ->
            list.firstOrNull { task -> task.id == DedupScanTaskAdapter.TASK_ID }
                ?.takeIf { task -> task.status == UserTaskStatus.COMPLETED }
                ?.updatedAt
        }
        .distinctUntilChanged()

    override val scanning: Flow<Boolean> = scanProgress
        .map { progress -> progress?.state == DedupScanState.RUNNING || progress?.state == DedupScanState.PAUSED }
        .distinctUntilChanged()
}
```

`PreAnalysisScheduler`：companion 加 `const val TRIGGER_CLEANUP_PLAN = "cleanup_plan"`；`runNowInternal` 里 `manual = trigger == TRIGGER_MANUAL || trigger == TRIGGER_CLEANUP_PLAN`（KDoc 补一句：AI 清理方案生成前触发，同属用户在场的手动入口）。

`CleanupPlanCardPublisher` 加一个方法，`ChatCleanupPlanCardPublisher` 实现它：

```kotlin
    /** 「分析完成，方案已更新」卡：带 planId 的通知卡，卡片照常渲染方案并带入口。 */
    suspend fun publishUpdated(sessionId: String, planId: String)
```

```kotlin
    override suspend fun publishUpdated(sessionId: String, planId: String) {
        insert(
            sessionId,
            MessagePart.CleanupPlan(partId = "p0", planId = planId, notice = CleanupPlanNotice.ANALYSIS_DONE),
            MODEL_PLAN,
        )
    }
```

shared `MessagePart.kt`：`CleanupPlanNotice` 加 `ANALYSIS_DONE`（KDoc：分析完成、方案已更新；此时 planId 非空）。

`AppContainer`（接口 + 实现）：

```kotlin
    /** D5：去重分析信号 + 生成草稿前的钩子 + 分析完成后的更新 / 回联观察者。 */
    val cleanupDedupRefresher: CleanupDedupRefresher by lazy {
        CleanupDedupRefresher(
            coordinator = cleanupPlanCoordinator,
            plans = cleanupPlanRepository,
            signals = DataDedupSignalsSource(userTaskRegistry.tasks, DedupScanService.sessionProgress),
            startAnalysis = { preAnalysisScheduler.runNowAsync(PreAnalysisScheduler.TRIGGER_CLEANUP_PLAN) },
        )
    }
```

协调器的构造处加 `dedupHook = cleanupDedupRefresher`（两者互相引用的都是 `by lazy` 成员，构造期不成环——先建谁都行）。

`PoLangApplication`：在调用 `container.preAnalysisScheduler.scheduleDailyAlarm()` 的同一处之后启动观察者：

```kotlin
        // AI 清理 D5：去重分析完成后更新最近的草稿，并向当前聊天会话回联一张「方案已更新」卡
        container.cleanupDedupRefresher.start(applicationScope) { plan ->
            chatCurrentSessionId()?.let { sessionId -> container.cleanupPlanCardPublisher.publishUpdated(sessionId, plan.id) }
        }
```

（「当前会话 id」取自 `container.userSettingsRepository.chatCurrentSessionIdFlow.first()`，抽成一个小挂起函数；会话 id 为空就不回联。）

- [ ] **Step 4: 跑测试**：`./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.cleanup.*" --tests "com.mamba.picme.data.local.cleanup.*" --console=plain`；`./gradlew :shared:jvmTest --console=plain`（枚举加值）；编译；detekt 条数不增。
- [ ] **Step 5: 提交** `feat(cleanup): D5 无快照冷启动——后台去重分析、草稿原地更新与回联观察者`

---

## Task C5: D5 界面——方案页横幅、聊天方案卡与文案

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanViewModel.kt`、`CleanupPlanScreen.kt`、`CleanupPlanUiMapper.kt`
- Modify: `features/chat/components/CleanupPlanCardUi.kt`、`CleanupPlanPartBlock.kt`；`domain/cleanup/ChatCleanupTools.kt`、`CleanupToolTexts.kt`
- Modify: 五个 `strings.xml`（附录 B 的 `cleanup_plan_dedup_*`、`cleanup_chat_dedup_updated`）
- Test: `features/gallery/cleanup/CleanupPlanUiMapperTest.kt`（补）、`CleanupPlanViewModelTest.kt`（补）、`features/chat/components/CleanupPlanCardUiTest.kt`（补）、`domain/cleanup/ChatCleanupToolsTest.kt`（补）、`CleanupToolTextsTest.kt`（补）

- [ ] **Step 1: 写失败测试**

`CleanupPlanUiMapperTest` 补：`草稿在分析中显示分析中横幅`、`草稿结果过旧显示可开始分析的横幅`、`有新结果显示可更新横幅`、`新鲜或非草稿不显示横幅`。
`CleanupPlanViewModelTest` 补：`dedupCoverage 随方案与信号变化`、`startDedupAnalysis 触发钩子`、`refreshPlan 调协调器 rebuild`。
`CleanupPlanCardUiTest` 补：`ANALYSIS_DONE 且方案已读到 → Ready 且 updated`、`ANALYSIS_DONE 但方案不存在 → Missing`。
`ChatCleanupToolsTest` 补：`prepare 结论里说明重复照片分析的状态`（Analyzing / Stale 各一句；Fresh 不提）。
`CleanupToolTextsTest` 补：`summary 的去重状态句不含 uri`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

`CleanupPlanUiMapper.map(...)` 追加参数 `dedupCoverage: DedupCoverage = DedupCoverage.Fresh`；`CleanupPlanUiState` 追加：

```kotlin
    /** 草稿态下，重复照片分析相对这份方案的提示（null = 不显示）。 */
    val dedupBanner: CleanupPlanDedupBanner? = null,
```

```kotlin
/** 方案页的重复照片分析横幅（Agent 清理 spec §15 D5）。 */
internal enum class CleanupPlanDedupBanner { ANALYZING, STALE, UPDATABLE }
```

```kotlin
        val dedupBanner = if (plan.status != CleanupPlanStatus.DRAFT) {
            null
        } else {
            when (dedupCoverage) {
                DedupCoverage.Analyzing -> CleanupPlanDedupBanner.ANALYZING
                DedupCoverage.Stale -> CleanupPlanDedupBanner.STALE
                DedupCoverage.Updatable -> CleanupPlanDedupBanner.UPDATABLE
                DedupCoverage.Fresh -> null
            }
        }
```

`CleanupPlanViewModel` 追加构造参数 `refresher: CleanupDedupRefresher`：

```kotlin
    /** 重复照片分析相对本方案的状态（方案页横幅）；方案未读到或已不是草稿时无意义，界面自行忽略。 */
    val dedupCoverage: StateFlow<DedupCoverage?> = plan
        .filterNotNull()
        .flatMapLatest { current -> refresher.observeCoverage(current) }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    /** 横幅「开始分析」：结果过旧且没在跑时触发后台去重分析。 */
    fun startDedupAnalysis() {
        scope.launch { refresher.ensureAnalysis() }
    }

    /** 横幅「更新方案」：分析有了新结果，原地重建这份草稿。 */
    fun refreshPlan() {
        scope.launch { plan.value?.let { current -> coordinator.rebuild(current) } }
    }
```

`CleanupPlanRoute` 把 `dedupCoverage` 传进 `map(...)`，`CleanupPlanScreen` 在摘要卡之后、分组列表之前渲染横幅（`CleanupPlanDedupBanner` composable，放 `CleanupPlanScreen.kt`）：

| 横幅 | 文案 | 动作 |
|------|------|------|
| `ANALYZING` | `cleanup_plan_dedup_analyzing` | 无 |
| `STALE` | `cleanup_plan_dedup_stale` | 文字按钮 `cleanup_plan_dedup_start` → `viewModel.startDedupAnalysis()` |
| `UPDATABLE` | `cleanup_plan_dedup_updated`（「重复照片分析有了新结果」） | 文字按钮 `cleanup_plan_dedup_update` → `viewModel.refreshPlan()` |

（样式：与方案页卡片同一套——`surfaceContainer` 底、圆角 12、内边距 12；文字用 `organizeSecondaryText()`，`STALE` / `UPDATABLE` 的动作是右侧 `primary` 色文字按钮；每个 `@Composable` ≤ 80 行。）

聊天方案卡：
- `CleanupPlanCardState.Ready` 追加 `val updated: Boolean = false`。
- `CleanupPlanCardUi.stateOf`：`notice == CleanupPlanNotice.ANALYSIS_DONE` 时——未读到 → `Loading`；读到 null → `Missing`；否则 `Ready(updated = true)`。其它 notice 维持 `Notice(notice)`。
- `CleanupPlanPartBlock`：`Ready` 且 `updated` 时在标题行下先渲染一行 `NoticeLine(stringResource(R.string.cleanup_chat_dedup_updated))`。

聊天工具：
- `ChatCleanupTools` 构造追加 `refresher: CleanupDedupRefresher`；后台生成体在拿到方案后读一次覆盖状态：`refresher.observeCoverage(plan).first()`，与方案一起放进私有数据类 `Prepared(plan, dedupCoverage)`；`settlePrepared` 用 `CleanupToolTexts.summary(plan, dedupCoverage)`。
- `CleanupToolTexts.summary(plan, dedupCoverage)`：按状态追加一句——
  - `Analyzing`：`"重复照片正在后台分析，完成后这份方案会自动更新（聊天里的方案卡会跟着变）。"`
  - `Stale`：`"重复照片还没有分析过，这份方案暂时不含重复照片；后台分析已经启动，完成后会自动更新。"`
  - `Updatable`：`"重复照片分析刚有了新结果，这份方案可以更新（用户在方案页点「更新方案」）。"`
  - `Fresh`：不提。
- `CleanupPlanCardPublisher.publishUpdated` 由 Task C4 落地，本任务不重复加。

- [ ] **Step 4: 跑测试**：`./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.cleanup.*" --tests "com.mamba.picme.features.gallery.cleanup.*" --tests "com.mamba.picme.features.chat.components.*" --console=plain`；编译；detekt 条数不增。
- [ ] **Step 5: 提交** `feat(cleanup): D5 界面——方案页分析横幅、方案卡更新态与聊天文案`

---

## 附录 B：新增文案（五语同步表）

| key | values（EN） | zh-rCN | zh-rTW | es | fr |
|-----|--------------|--------|--------|----|----|
| `cleanup_plan_card_row` | %1$d · %2$s | %1$d · %2$s | %1$d · %2$s | %1$d · %2$s | %1$d · %2$s |
| `cleanup_chat_prepare_failed` | Couldn’t build the cleanup plan. Please try again in a moment. | 清理方案生成失败，请稍后重试 | 清理方案產生失敗，請稍後再試 | No se pudo generar el plan de limpieza. Inténtalo de nuevo en un momento. | Impossible de générer le plan de tri. Réessayez dans un instant. |
| `cleanup_chat_nothing_to_clean` | Nothing to clean up — your gallery is already tidy. | 没有找到可清理的内容，相册已经很干净了 | 沒有找到可清理的內容，相簿已經很乾淨了 | No hay nada que limpiar: la galería ya está ordenada. | Rien à trier — la galerie est déjà rangée. |
| `chat_cmd_prepare_cleanup_plan` | Prepare cleanup plan | 生成清理方案 | 產生清理方案 | Preparar plan de limpieza | Préparer le plan de tri |
| `chat_cmd_execute_cleanup_plan` | Execute cleanup plan | 执行清理方案 | 執行清理方案 | Ejecutar plan de limpieza | Exécuter le plan de tri |
| `chat_cmd_get_storage_story` | Storage overview | 存储概况 | 儲存概況 | Resumen de almacenamiento | Aperçu du stockage |
| `cleanup_plan_dedup_analyzing` | Duplicates are being analyzed in the background — the plan updates automatically when it’s done | 重复照片正在后台分析，完成后会自动并入方案 | 重複照片正在背景分析，完成後會自動併入方案 | Analizando los duplicados en segundo plano; el plan se actualizará solo al terminar | Analyse des doublons en arrière-plan — le plan se mettra à jour tout seul à la fin |
| `cleanup_plan_dedup_stale` | Duplicates haven’t been analyzed yet, so the plan may not include them | 还没有分析过重复照片，方案里可能没有重复项 | 還沒有分析過重複照片，方案裡可能沒有重複項 | Aún no se han analizado los duplicados; el plan puede no incluirlos | Les doublons n’ont pas encore été analysés — le plan peut ne pas en contenir |
| `cleanup_plan_dedup_updated` | Duplicate analysis has new results | 重复照片分析有了新结果 | 重複照片分析有了新結果 | El análisis de duplicados tiene resultados nuevos | L’analyse des doublons a de nouveaux résultats |
| `cleanup_plan_dedup_start` | Analyze | 开始分析 | 開始分析 | Analizar | Analyser |
| `cleanup_plan_dedup_update` | Update plan | 更新方案 | 更新方案 | Actualizar plan | Mettre à jour le plan |
| `cleanup_chat_dedup_updated` | Duplicate analysis finished — the plan below is up to date | 重复照片分析完成，方案已更新 | 重複照片分析完成，方案已更新 | Análisis de duplicados terminado: el plan se ha actualizado | Analyse des doublons terminée — le plan est à jour |

复用（不新增）：`cleanup_plan_card_closed`（页面路径 Task 8 已加）、`cleanup_plan_title`、`cleanup_plan_reclaim_label`、`cleanup_plan_summary`、`cleanup_plan_protected_note`、`cleanup_plan_listed_hint`、`cleanup_plan_running`、`cleanup_plan_done_title`、`cleanup_plan_done_sub`、`cleanup_plan_not_found`、`cleanup_report_open_plan`。

XML 里 `’` `—` `:` 直接写 Unicode，不要用 HTML 实体；`chat_cmd_*` 三条放在各自文件 `chat_cmd_load_skill` 的下一行，保持五语键序一致。
