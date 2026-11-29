# AI 整理闭环（CleanupPlan M2 · 页面路径）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让整理首页 Hero 的主按钮「让 AI 整理」真正可用——点下去生成带逐张明细的清理方案，进方案详情页审批，批准后生成可在任务中心看到的执行任务，走既有回收站通路分批执行，完成后把战报卡回联到聊天。

**Architecture:** 上游 spec《2026-11-22-agent-cleanup-design》§4/§5/§9/§10/§15 的 M2 与首页 spec《2026-11-28-organize-home-redesign》§8/§10 的 P2。把现有 `CleanupSuggestions` 的分组计算改成带成员明细的 `CleanupCandidateGrouper`，首页行与 `CleanupPlan` 由同一次分组派生；方案落 Room 新表 `cleanup_plan`（v29→v30）；执行器 `CleanupPlanExecutor` 串行驱动既有 `TrashBackend` / `TrashSessionController`；新增用户任务 `CLEANUP_EXECUTE`；方案页为原生 Compose 新路由。

**Tech Stack:** Kotlin / Jetpack Compose / Room / DataStore / kotlinx.coroutines；shared commonMain 改协议枚举与 `MessagePart`。

**范围边界（本计划只做页面路径）**

- 做：方案协议与落库、保护信号、首页主按钮与「方案详情」入口、方案详情审批页、`CLEANUP_EXECUTE` 任务、回联战报卡（聊天）、文档与 Ardot 帧。
- 不做（另出计划）：对话路径（意图路由 `CLEANUP_PHOTOS`、三 capability、方案摘要卡）——见同分支的《[2026-11-29-cleanup-chat-path](2026-11-29-cleanup-chat-path.md)》（Task C1–C3）；云端 Agent 会话的清理设备工具（云端会话至今只读，首个写工具入云端属 ADR-018 决策 1a 层面的产品决定）；iOS 实现（只做让 iOS 仍可编译的最小改动，其余走 `/ios-follow`）；Android 11 以下的删除执行（首页不显示入口，沿用现状）。

**工作区**：worktree `.worktrees/organize-home-v3`，分支 `feat/cleanup-plan-m2`。所有命令在 worktree 根执行；去 `/tmp` 的调用放进子 shell `( cd /tmp/x && … )`。

**事实清单（实施前先读，能省大量翻代码）**：`/tmp/cleanup-m2/facts-usertask.md`、`facts-trash.md`、`facts-data-chat.md`（临时目录；若已清，按本计划引用的 `文件:行` 自行核对）。

---

## 硬规则（每个任务都适用）

- **删除红线**：批准前零写操作；keeper 永不进勾选集；只走 `TrashBackend` / `TrashSessionController`，不新造删除通路；`!backend.isSupported` 时拒绝批准；执行清单每批复算（已不存在的 uri 跳过并计数，不算失败）。
- **保护信号必须生效**：`CleanupProtections` 在方案与首页同一处计算；任何路径都不得绕过 `isProtected` / `mustKeep`。
- **代码规范**：lambda 参数显式命名（禁隐式 `it`）、无通配 import、`com.mamba.picme.*` 不写全限定名；detekt 零新增；`@Composable` 函数 ≤ 80 行（detekt `LongMethod` 不豁免）；object 内函数 ≤ 11、类内 ≤ 15；DAO 抽象成员 ≤ 10。
- **[I18N]**：新增文案五语同步（`values` / `values-zh-rCN` / `values-zh-rTW` / `values-es` / `values-fr`），文案表见附录 A。
- **[DOC-SYNC]**：代码、`organize.yaml`、AGENTS、PRODUCT、Ardot 帧同批次交付（Task 11）。
- 提交信息用 Conventional Commits，结尾加 `Co-Authored-By: Claude Code <noreply@anthropic.com>`；自己改代码提交时编译与提交用 `&&` / 退出码串联。
- 门禁命令（Task 12 统一跑；各任务只跑自己那部分）：
  - `./gradlew :androidApp:testDebugUnitTest --tests "<包通配>" --console=plain`
  - `./gradlew :shared:jvmTest --console=plain`
  - `./gradlew :androidApp:detekt --console=plain`：main 上任务本身就是 FAILED（基线过期），判据是「条数不增」——`grep -c -E "\.kt:[0-9]+:[0-9]+: " <日志>` 与 `python3 scripts/check_detekt_baseline.py main`（须 exit 0）。

## 文件总览

| 文件 | 职责 | 任务 |
|------|------|------|
| `androidApp/.../domain/organize/CleanupProtections.kt`（新） | 方案面保护信号 | T1 |
| `androidApp/.../domain/organize/CleanupCandidateGroups.kt`（新） | 成员级分组（首页行与方案的共同来源） | T1 |
| `androidApp/.../domain/organize/CleanupSuggestions.kt`（改） | `of()` 改为对分组求和 | T1 |
| `androidApp/.../domain/cleanup/CleanupPlan.kt`（新） | 方案协议 + 纯操作 + 构建器 | T2 |
| `androidApp/.../data/local/cleanup/`（新） | 实体、DAO、编解码、仓库实现 | T3 |
| `androidApp/.../data/local/AppDatabase.kt`（改） | v30 + `MIGRATION_29_30` | T3 |
| `androidApp/.../domain/cleanup/CleanupProtectionSource.kt`（新）+ data 实现 | 保护信号数据源；接进首页管线 | T4 |
| `androidApp/.../domain/cleanup/CleanupPlanExecutor.kt`（新） | 分批执行 + 等待系统授权 | T5 |
| shared `usertask/*`、`androidApp/.../domain/usertask/CleanupExecuteTaskAdapter.kt`（新） | 任务协议与适配器 | T6 |
| `androidApp/.../domain/cleanup/CleanupPlanCoordinator.kt`（新） | 生成 / 批准 / 放弃 / 停止 / 续跑 | T7 |
| `androidApp/.../features/gallery/cleanup/*`（新） | 方案详情审批页 | T8 |
| `features/gallery/dedup/DedupHub*.kt`、`DedupHomeScreen.kt`、`MainPagerHost.kt`、`MainActivity.kt`（改） | 首页主按钮与入口 | T9 |
| shared `MessagePart.kt` 等 + `features/chat/*`（改） | 回联战报卡 | T10 |
| 文档 + Ardot | 同步面 | T11 |

---

## Task 1: 成员级分组与保护信号（纯函数）

**目标**：把 `CleanupSuggestions` 的五路分组改成产出成员明细的 `CleanupCandidateGrouper`，并引入 `CleanupProtections`。首页行的数字在「无保护信号」时必须与现状逐项一致（现有 19 条 `CleanupSuggestionsTest` 一条不改、全部通过）。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupProtections.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupCandidateGroups.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupSuggestions.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/CleanupCandidateGrouperTest.kt`

- [ ] **Step 1: 写失败测试** `CleanupCandidateGrouperTest`（JUnit4，照 `CleanupSuggestionsTest` 的 `item(...)` / `suggestions(...)` 帮助函数风格自己声明私有 helper，不要改旧测试文件）

```kotlin
package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupCandidateGrouperTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `exact group keeps largest member and preselects the rest`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("c", size = 20, exact = "m1"),
            ),
            now,
        )
        val group = groups.single()
        assertEquals(CleanupSuggestionKind.EXACT_DUP, group.kind)
        assertEquals("b", group.keeperUri)
        assertEquals(setOf("a", "c"), group.preselectedUris)
        assertEquals(30L, group.preselectedBytes)
        assertEquals(30L, group.potentialBytes)
    }

    @Test
    fun `keeper tie breaks deterministically by uri`() {
        val first = CleanupCandidateGrouper.group(listOf(item("a", size = 5, exact = "m"), item("b", size = 5, exact = "m")), now).single()
        val second = CleanupCandidateGrouper.group(listOf(item("b", size = 5, exact = "m"), item("a", size = 5, exact = "m")), now).single()
        assertEquals(first.keeperUri, second.keeperUri)
    }

    @Test
    fun `visual cluster with exact member waives keeper and screenshot cluster is listed only`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("x", size = 8, exact = "m", similar = "c1"),
                item("y", size = 8, similar = "c1"),
                item("s1", size = 4, similar = "c2", contentType = DedupContentType.SCREENSHOT),
                item("s2", size = 4, similar = "c2", contentType = DedupContentType.SCREENSHOT),
            ),
            now,
        )
        val visual = groups.filter { group -> group.kind == CleanupSuggestionKind.VISUAL_DUP }
        assertEquals(2, visual.size)
        val waived = visual.first { group -> group.members.any { member -> member.uri == "y" } }
        assertNull(waived.keeperUri)
        assertEquals(setOf("y"), waived.preselectedUris)
        val listedOnly = visual.first { group -> group.members.any { member -> member.uri == "s1" } }
        assertTrue(listedOnly.preselectedUris.isEmpty())
        assertEquals(8L, listedOnly.potentialBytes)
    }

    @Test
    fun `app noise splits by source in declaration order and never preselects favorites`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("tg", size = 3, path = "Android/media/org.telegram/t.jpg"),
                item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
                item("wx-fav", size = 7, path = "Pictures/WeChat/f.jpg", isFavorite = true),
            ),
            now,
        ).filter { group -> group.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(listOf(AppSource.WECHAT, AppSource.TELEGRAM), groups.map { group -> group.source })
        assertEquals(setOf("wx"), groups[0].preselectedUris)
    }

    @Test
    fun `large photos are listed with empty preselection`() {
        val large = item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L)
        val group = CleanupCandidateGrouper.group(listOf(large), now).single()
        assertEquals(CleanupSuggestionKind.LARGE_PHOTO, group.kind)
        assertFalse(group.suggested)
        assertTrue(group.preselectedUris.isEmpty())
    }

    @Test
    fun `keep suppressed and user kept uris are never preselected anywhere`() {
        val protections = CleanupProtections(keepSuppressedUris = setOf("b"), userKeptUris = setOf("c"))
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("c", size = 20, exact = "m1"),
                item("wx", size = 7, path = "Pictures/WeChat/k.jpg"),
            ),
            now,
            protections,
        )
        val exact = groups.first { group -> group.kind == CleanupSuggestionKind.EXACT_DUP }
        assertEquals(setOf("a"), exact.preselectedUris)
        val noise = groups.first { group -> group.kind == CleanupSuggestionKind.APP_NOISE }
        assertFalse("wx" in noise.preselectedUris)
    }

    @Test
    fun `person protections apply to app noise and stale screenshots only`() {
        val scarce = item("scarce", size = 7, path = "Pictures/WeChat/s.jpg", personPhotoCount = 2)
        val named = item("named", size = 7, path = "Pictures/WeChat/n.jpg", personPhotoCount = 50)
        val old = item("old", size = 7, path = "Pictures/WeChat/o.jpg", personPhotoCount = 50, captureDate = now - 6L * 365 * 24 * 3600 * 1000)
        val plain = item("plain", size = 7, path = "Pictures/WeChat/p.jpg", personPhotoCount = 50)
        val dupNamed = item("dup-named", size = 9, exact = "m2", personPhotoCount = 50)
        val dupOther = item("dup-other", size = 9, exact = "m2")
        val groups = CleanupCandidateGrouper.group(listOf(scarce, named, old, plain, dupNamed, dupOther), now, CleanupProtections(protectedPersonUris = setOf("named", "dup-named")))
        val noise = groups.first { group -> group.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(setOf("plain"), noise.preselectedUris)
        assertEquals(listOf("plain"), noise.members.map { member -> member.uri })
        val exact = groups.first { group -> group.kind == CleanupSuggestionKind.EXACT_DUP }
        assertEquals(2, exact.members.size)
    }

    @Test
    fun `summary of groups reproduces rows with same count bytes and cover`() {
        val items = listOf(
            item("a", size = 10, exact = "m1"),
            item("b", size = 30, exact = "m1"),
            item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
            item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
        )
        val rows = CleanupSuggestions.of(items, now, CleanupProtections.NONE).rows
        val groups = CleanupCandidateGrouper.group(items, now)
        assertEquals(CleanupSuggestionKind.entries.take(3), rows.map { row -> row.kind })
        rows.zip(CleanupSuggestionKind.entries).forEach { (row, kind) ->
            val members = groups.filter { group -> group.kind == kind }.flatMap { group -> group.members }
            if (members.isNotEmpty()) assertEquals(members.minOf { member -> member.uri }, row.coverUri)
        }
    }
}
```

`item(...)` helper 的参数（照旧测试的默认值）：`uri`、`size`（→ `sizeBytes`）、`exact`（→ `exactDupGroupKey`，同时 `exactDupGroupSize = 2`）、`similar`（→ `similarDupGroupKey`）、`contentType`（经 `OrganizeItem.dedupContentType()` 的输入——看 `CategoryArbiter.kt:81` 的判定条件，用截图路径 `Pictures/Screenshots/x.png` 或直接传 `displayName` 使其判为 SCREENSHOT；若 helper 无法表达，就在测试里直接构造 `OrganizeItem`）、`path`（→ `relativePath`）、`isFavorite`、`personPhotoCount`、`pixelArea`、`captureDate`（默认 `now - 30 天`）。

- [ ] **Step 2: 确认测试因符号不存在而编译失败**：`./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.CleanupCandidateGrouperTest" --console=plain` → `e: Unresolved reference: CleanupCandidateGrouper`。

- [ ] **Step 3: 写 `CleanupProtections.kt`**

```kotlin
package com.mamba.picme.domain.organize

/**
 * 清理方案面的保护信号（Agent 清理 spec §15 D4）：能进「默认勾选」的成员必须先过这一层。
 * 纯数据，由数据层按当前快照装配；首页清理建议与 AI 清理方案共用，账天然一致。
 */
data class CleanupProtections(
    /** SwipeReview 里用户保留过的 uri（30 天抑制期内）——不进任何建议组的默认勾选。 */
    val keepSuppressedUris: Set<String> = emptySet(),
    /** 已命名人物 / 「我」人物聚类里的照片 uri。 */
    val protectedPersonUris: Set<String> = emptySet(),
    /** 用户在去重结果里手动改过保留项（`DedupGroup.userOverride`）的 uri——永不默认勾选。 */
    val userKeptUris: Set<String> = emptySet(),
) {
    /** 用户意图明确的保留：任何类目都不默认勾选。 */
    fun mustKeep(item: OrganizeItem): Boolean =
        item.uri in keepSuppressedUris || item.uri in userKeptUris

    /**
     * 类目相关的价值保护，只作用于 App 转存与过期截图两行（重复是客观冗余；大文件只列出）：
     * 收藏 ∨ 已命名/「我」人物聚类 ∨ 稀缺人物 ∨（有人脸聚类 ∧ 5 年以上老照片）。
     * 收藏、稀缺人物、老照片三条只看 [OrganizeItem] 自带信号，无注入数据也成立。
     */
    fun isProtected(item: OrganizeItem, kind: CleanupSuggestionKind, now: Long): Boolean {
        if (kind != CleanupSuggestionKind.APP_NOISE &&
            kind != CleanupSuggestionKind.STALE_SCREENSHOT
        ) {
            return false
        }
        if (mustKeep(item) || item.isFavorite || item.uri in protectedPersonUris) return true
        val clustered = item.personPhotoCount != null
        val scarcePerson = item.personPhotoCount != null &&
            item.personPhotoCount in 1..OrganizeThresholds.PERSON_SCARCE_MAX
        val oldPhotoWithCluster = clustered &&
            now - item.captureDate >= OrganizeThresholds.OLD_PHOTO_YEARS * OrganizeThresholds.YEAR_MILLIS
        return scarcePerson || oldPhotoWithCluster
    }

    companion object {
        val NONE = CleanupProtections()
    }
}
```

- [ ] **Step 4: 写 `CleanupCandidateGroups.kt`**

```kotlin
package com.mamba.picme.domain.organize

import com.mamba.picme.domain.dedup.DedupContentType

/** 清理候选成员（组内一张照片）。 */
data class CleanupMember(
    val uri: String,
    val sizeBytes: Long,
    val captureDate: Long,
) {
    companion object {
        fun of(item: OrganizeItem): CleanupMember =
            CleanupMember(uri = item.uri, sizeBytes = item.sizeBytes, captureDate = item.captureDate)
    }
}

/**
 * 清理建议行的成员级分组：一个重复组 / 视觉簇，或非重复类目下同来源（App 转存）/ 整类的一批成员。
 * 首页的清理建议行与 AI 清理方案都由它派生——同一次分组，Hero 数字与方案账逐行对得上。
 */
data class CleanupCandidateGroup(
    val kind: CleanupSuggestionKind,
    /** App 转存按来源分组；其余为 null。 */
    val source: AppSource?,
    /** 全体成员，含 keeper 与受保护成员。 */
    val members: List<CleanupMember>,
    /** 保留的那一张（重复两类）；其余为 null。 */
    val keeperUri: String?,
    /** 默认勾选的删除候选；keeper、用户明确保留的成员永不入选。 */
    val preselectedUris: Set<String>,
) {
    /** 是否建议删除：大文件照片只列出。 */
    val suggested: Boolean get() = kind != CleanupSuggestionKind.LARGE_PHOTO

    /** 计入「可安全清理」的字节 = 预选成员字节和。 */
    val preselectedBytes: Long =
        members.filter { member -> member.uri in preselectedUris }.sumOf { member -> member.sizeBytes }

    /** 潜在可释放量：扣 keeper 后的全组字节（大文件 = 全组字节）。 */
    val potentialBytes: Long =
        members.sumOf { member -> member.sizeBytes } -
            members.filter { member -> member.uri == keeperUri }.sumOf { member -> member.sizeBytes }
}

/** 成员级分组的唯一实现；首页行（[CleanupSuggestions.of]）与清理方案（`CleanupPlanBuilder`）共用。 */
object CleanupCandidateGrouper {

    /** 截图 / 文档的视觉组只列出不预选（去重 2.0 `autoPreselected` 语义）。 */
    private val LISTED_ONLY_CONTENT_TYPES = setOf(
        DedupContentType.SCREENSHOT,
        DedupContentType.DOCUMENT,
    )
    private val SIZE_THEN_URI = compareBy<OrganizeItem> { item -> item.sizeBytes }.thenBy { item -> item.uri }

    /**
     * 「只收照片」「同一媒体只算一次」在入口单点成立（视频在此过滤，同 uri 保留首次出现）；
     * 一个媒体最多进一组（按把握度先到先得，`consumed` 占位）。`now` 注入保证测试确定性。
     */
    fun group(
        items: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections = CleanupProtections.NONE,
    ): List<CleanupCandidateGroup> {
        val photos = items
            .distinctBy { item -> item.uri }
            .filter { item -> !item.isVideo }
        val consumed = HashSet<String>()
        val groups = mutableListOf<CleanupCandidateGroup>()
        groups += duplicateGroups(CleanupSuggestionKind.EXACT_DUP, photos, consumed, protections)
        groups += visualDuplicateGroups(photos, consumed, protections)
        staleScreenshotGroup(photos, now, protections, consumed)?.let(groups::add)
        groups += appNoiseGroups(photos, now, protections, consumed)
        largePhotoGroup(photos, consumed)?.let(groups::add)
        return groups
    }

    private fun duplicateGroups(
        kind: CleanupSuggestionKind,
        photos: List<OrganizeItem>,
        consumed: MutableSet<String>,
        protections: CleanupProtections,
    ): List<CleanupCandidateGroup> = photos
        .filter { item -> item.exactDupGroupKey != null }
        .groupBy { item -> item.exactDupGroupKey }
        .values
        .map { group -> duplicateGroup(kind, group, consumed, protections) }

    /** 重复组：keeper = 字节最大者（并列取 uri 序稳定值）；用户明确保留的成员不进默认勾选。 */
    private fun duplicateGroup(
        kind: CleanupSuggestionKind,
        items: List<OrganizeItem>,
        consumed: MutableSet<String>,
        protections: CleanupProtections,
    ): CleanupCandidateGroup {
        consumed += items.map { item -> item.uri }
        val keeper = items.maxWith(SIZE_THEN_URI)
        val preselected = items
            .filter { item -> item.uri != keeper.uri && !protections.mustKeep(item) }
            .mapTo(mutableSetOf()) { item -> item.uri }
        return CleanupCandidateGroup(
            kind = kind,
            source = null,
            members = items.map(CleanupMember::of),
            keeperUri = keeper.uri,
            preselectedUris = preselected,
        )
    }

    /**
     * 视觉重复：pHash 簇。精确组成员已归完全重复行，这里只看簇内其余成员；
     * 簇内已有精确成员时 keeper 由完全重复行扣过，不再多扣；全截图 / 全文档的簇只列出。
     */
    private fun visualDuplicateGroups(
        photos: List<OrganizeItem>,
        consumed: MutableSet<String>,
        protections: CleanupProtections,
    ): List<CleanupCandidateGroup> {
        val clusters = photos
            .filter { item -> item.exactDupGroupKey == null && item.similarDupGroupKey != null }
            .groupBy { item -> item.similarDupGroupKey }
        if (clusters.isEmpty()) return emptyList()
        val clustersWithExactMember = photos
            .filter { item -> item.exactDupGroupKey != null && item.similarDupGroupKey != null }
            .mapNotNull { item -> item.similarDupGroupKey }
            .toSet()
        return clusters.entries.map { (clusterKey, cluster) ->
            consumed += cluster.map { item -> item.uri }
            val keeper = if (clusterKey in clustersWithExactMember) null else cluster.maxWith(SIZE_THEN_URI)
            val listedOnly = cluster.all { item -> item.dedupContentType() in LISTED_ONLY_CONTENT_TYPES }
            val preselected = if (listedOnly) {
                emptySet()
            } else {
                cluster
                    .filter { item -> item.uri != keeper?.uri && !protections.mustKeep(item) }
                    .mapTo(mutableSetOf()) { item -> item.uri }
            }
            CleanupCandidateGroup(
                kind = CleanupSuggestionKind.VISUAL_DUP,
                source = null,
                members = cluster.map(CleanupMember::of),
                keeperUri = keeper?.uri,
                preselectedUris = preselected,
            )
        }
    }

    /** 过期截图：≥365 天、剔除保护档、剔除受保护成员；跳过已被重复行取走的项。 */
    private fun staleScreenshotGroup(
        photos: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        consumed: MutableSet<String>,
    ): CleanupCandidateGroup? = plainGroup(
        kind = CleanupSuggestionKind.STALE_SCREENSHOT,
        members = photos.filter { item ->
            item.uri !in consumed &&
                appSourceOf(item.relativePath) == AppSource.SCREENSHOTS &&
                item.captureDate > 0L &&
                now - item.captureDate >= StorageStory.STALE_SCREENSHOT_AGE_MS &&
                !screenshotImportanceOf(item).isProtectedTier &&
                !protections.isProtected(item, CleanupSuggestionKind.STALE_SCREENSHOT, now)
        },
        source = null,
        consumed = consumed,
    )

    /** App 转存：低价值 IM 来源的照片，按来源分组，剔除受保护成员。 */
    private fun appNoiseGroups(
        photos: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        consumed: MutableSet<String>,
    ): List<CleanupCandidateGroup> {
        val candidates = photos.filter { item ->
            item.uri !in consumed &&
                appSourceOf(item.relativePath).defaultTier == SourceTier.LOW_VALUE &&
                !protections.isProtected(item, CleanupSuggestionKind.APP_NOISE, now)
        }
        return AppSource.entries
            .filter { source -> source.defaultTier == SourceTier.LOW_VALUE }
            .mapNotNull { source ->
                plainGroup(
                    kind = CleanupSuggestionKind.APP_NOISE,
                    members = candidates.filter { item -> appSourceOf(item.relativePath) == source },
                    source = source,
                    consumed = consumed,
                )
            }
    }

    /** 大文件照片：只列出、不预选；全组成员都占位。 */
    private fun largePhotoGroup(
        photos: List<OrganizeItem>,
        consumed: MutableSet<String>,
    ): CleanupCandidateGroup? = plainGroup(
        kind = CleanupSuggestionKind.LARGE_PHOTO,
        members = photos.filter { item -> item.uri !in consumed && isLargePhoto(item) },
        source = null,
        consumed = consumed,
    )

    /** 非重复类目的组：成员全占位；除大文件（只列出不预选）外全进默认勾选。 */
    private fun plainGroup(
        kind: CleanupSuggestionKind,
        members: List<OrganizeItem>,
        source: AppSource?,
        consumed: MutableSet<String>,
    ): CleanupCandidateGroup? {
        if (members.isEmpty()) return null
        consumed += members.map { item -> item.uri }
        val preselected = if (kind == CleanupSuggestionKind.LARGE_PHOTO) {
            emptySet()
        } else {
            members.mapTo(mutableSetOf()) { item -> item.uri }
        }
        return CleanupCandidateGroup(
            kind = kind,
            source = source,
            members = members.map(CleanupMember::of),
            keeperUri = null,
            preselectedUris = preselected,
        )
    }
}
```

组内成员的占位（写 `consumed`）统一在 `plainGroup` / `duplicateGroup` 里做：空成员的组不占位、不产出。

- [ ] **Step 5: 改 `CleanupSuggestions.kt`**——删掉 companion 里的五个行函数、`buildRow`、`LISTED_ONLY_CONTENT_TYPES`，换成：

```kotlin
        /**
         * 「只收照片」「同一媒体只算一次」在 [CleanupCandidateGrouper.group] 入口单点成立。
         * [protections] 由调用方按当前快照注入（首页管线与清理方案同一来源），保证 Hero 与方案对账。
         */
        fun of(
            items: List<OrganizeItem>,
            now: Long,
            protections: CleanupProtections = CleanupProtections.NONE,
        ): CleanupSuggestions = summarize(CleanupCandidateGrouper.group(items, now, protections))

        private fun summarize(groups: List<CleanupCandidateGroup>): CleanupSuggestions {
            val rows = CleanupSuggestionKind.entries
                .mapNotNull { kind -> summarizeRow(kind, groups.filter { group -> group.kind == kind }) }
            return CleanupSuggestions(
                rows = rows,
                totalBytes = rows.filter { row -> row.preselected }.sumOf { row -> row.bytes },
            )
        }

        private fun summarizeRow(
            kind: CleanupSuggestionKind,
            groups: List<CleanupCandidateGroup>,
        ): CleanupSuggestion? {
            if (groups.isEmpty()) return null
            val members = groups.flatMap { group -> group.members }
            if (members.isEmpty()) return null
            val bytes = groups.sumOf { group -> group.preselectedBytes }
            val row = CleanupSuggestion(
                kind = kind,
                count = if (kind == CleanupSuggestionKind.EXACT_DUP || kind == CleanupSuggestionKind.VISUAL_DUP) {
                    groups.size
                } else {
                    members.size
                },
                bytes = bytes,
                potentialBytes = groups.sumOf { group -> group.potentialBytes },
                preselected = when (kind) {
                    CleanupSuggestionKind.LARGE_PHOTO -> false
                    CleanupSuggestionKind.VISUAL_DUP -> bytes > 0L
                    else -> true
                },
                coverUri = members.minByOrNull { member -> member.uri }?.uri,
                target = when (kind) {
                    CleanupSuggestionKind.EXACT_DUP,
                    CleanupSuggestionKind.VISUAL_DUP,
                    -> CleanupSuggestionTarget.DedupSheet
                    CleanupSuggestionKind.STALE_SCREENSHOT ->
                        CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT)
                    CleanupSuggestionKind.APP_NOISE -> CleanupSuggestionTarget.SourceList
                    CleanupSuggestionKind.LARGE_PHOTO ->
                        CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES)
                },
            )
            return if (kind == CleanupSuggestionKind.APP_NOISE) {
                row.copy(sources = groups.mapNotNull { group -> group.source })
            } else {
                row
            }
        }
```

- [ ] **Step 6: 跑测试**：`./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.*" --console=plain` → 新测试 8 条 + 旧 `CleanupSuggestionsTest` 19 条全过。旧测试若有断言「收藏的过期截图仍在行内」而失败，把那条用例的期望改成「被排除」并在提交信息里写明（行为变化：过期截图行自 M2 起同样剔除收藏项）。
- [ ] **Step 7: 提交** `refactor(organize): 清理建议改由成员级分组派生并引入保护信号`

---

## Task 2: 方案协议、纯操作与构建器

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlan.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/cleanup/CleanupPlanTest.kt`

- [ ] **Step 1: 写失败测试**（`toggleMember` 对 keeper 无效、`setGroupSelected`、`remainingUris` 扣已执行、`build` 的默认勾选与 `protectedCount`、`freedBytes`）

```kotlin
package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.CleanupPlanStatus
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `build selects every suggested preselected member and never a keeper`() {
        val plan = CleanupPlanBuilder.build(
            items = listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now = now,
            protections = CleanupProtections.NONE,
            id = "p1",
            createdAt = now,
        )
        assertEquals(CleanupPlanStatus.DRAFT, plan.status)
        assertEquals(setOf("a"), plan.selectedUris)
        assertEquals(10L, plan.totalReclaimBytes)
        val large = plan.groups.last()
        assertFalse(large.suggested)
        assertFalse("big" in plan.selectedUris)
    }

    @Test
    fun `toggle member cannot select a keeper and cannot leave the plan`() {
        val plan = planWithDup()
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "b"))
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "x"))
    }

    @Test
    fun `toggle deselected then reselected member round trips`() {
        val plan = planWithDup()
        val off = CleanupPlanOps.toggleMember(plan, "a")
        assertTrue(off.selectedUris.isEmpty())
        assertEquals(plan, CleanupPlanOps.toggleMember(off, "a"))
    }

    @Test
    fun `remaining uris exclude executed ones`() {
        val plan = planWithDup().copy(executedUris = listOf("a"))
        assertTrue(CleanupPlanOps.remainingUris(plan).isEmpty())
    }

    @Test
    fun `freed bytes sum executed members only`() {
        val plan = planWithDup().copy(executedUris = listOf("a"))
        assertEquals(10L, plan.freedBytes)
    }

    @Test
    fun `protected count is the number of photos protections dropped from the default selection`() {
        val items = listOf(
            item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
            item("kept", size = 7, path = "Pictures/WeChat/k.jpg"),
        )
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections(keepSuppressedUris = setOf("kept")), "p", now)
        assertEquals(1, plan.protectedCount)
        assertEquals(setOf("wx"), plan.selectedUris)
    }

    private fun planWithDup(): CleanupPlan = CleanupPlanBuilder.build(
        items = listOf(item("a", size = 10, exact = "m1"), item("b", size = 30, exact = "m1")),
        now = now,
        protections = CleanupProtections.NONE,
        id = "p1",
        createdAt = now,
    )
}
```

（`item(...)` helper 同 Task 1。`toggleMember` 对不属于方案或属于 keeper 的 uri 原样返回。）

- [ ] **Step 2: 确认编译失败** → **Step 3: 写 `CleanupPlan.kt`**

```kotlin
package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupCandidateGroup
import com.mamba.picme.domain.organize.CleanupCandidateGrouper
import com.mamba.picme.domain.organize.CleanupMember
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeItem

/** 方案分组类目，与首页清理建议行一一对应（同一个枚举，免二次映射）。 */
typealias CleanupCategory = CleanupSuggestionKind

enum class CleanupPlanStatus { DRAFT, APPROVED, EXECUTING, COMPLETED, CANCELLED }

/** 方案成员：组内一张照片；`keeper` = 该组保留的那一张，永不进勾选集。 */
data class CleanupPlanMember(
    val uri: String,
    val sizeBytes: Long,
    val captureDate: Long,
    val keeper: Boolean,
)

data class CleanupPlanGroup(
    val category: CleanupCategory,
    /** 来源维度（App 转存按来源分组）；其余为 null。 */
    val sourceApp: AppSource?,
    val members: List<CleanupPlanMember>,
    /** 默认勾选集；keeper 与受保护成员不在其中。 */
    val preselectedUris: Set<String>,
) {
    /** 可被勾选的成员 = 全体 − keeper。 */
    val selectableUris: Set<String>
        get() = members.filter { member -> !member.keeper }.mapTo(mutableSetOf()) { member -> member.uri }

    /** 建议删除；大文件照片只列出。 */
    val suggested: Boolean get() = category != CleanupCategory.LARGE_PHOTO
}
```

```kotlin
data class CleanupPlan(
    val id: String,
    val createdAt: Long,
    val groups: List<CleanupPlanGroup>,
    /** 用户当前勾选的删除候选；DRAFT 下可增删，批准后冻结为执行清单。 */
    val selectedUris: Set<String>,
    /** 已移入回收站的 uri（执行期逐批追加；进程重启后据此续跑）。 */
    val executedUris: List<String> = emptyList(),
    /** 因保护规则被排除出默认勾选的照片数（方案页提示用）。 */
    val protectedCount: Int = 0,
    val status: CleanupPlanStatus = CleanupPlanStatus.DRAFT,
    val completedAt: Long? = null,
) {
    /** 预计释放 = 勾选成员字节和。 */
    val totalReclaimBytes: Long get() = bytesOf(selectedUris)

    /** 实际释放 = 已回收成员字节和。 */
    val freedBytes: Long get() = bytesOf(executedUris.toSet())

    private fun bytesOf(uris: Set<String>): Long = groups
        .flatMap { group -> group.members }
        .filter { member -> member.uri in uris }
        .sumOf { member -> member.sizeBytes }
}

/** 方案的纯操作：全部返回新实例，不校验状态（状态机由 Coordinator 管）。 */
object CleanupPlanOps {

    fun toggleMember(plan: CleanupPlan, uri: String): CleanupPlan {
        val selectable = plan.groups.any { group -> uri in group.selectableUris }
        if (!selectable) return plan
        val selected = if (uri in plan.selectedUris) plan.selectedUris - uri else plan.selectedUris + uri
        return plan.copy(selectedUris = selected)
    }

    fun setGroupSelected(plan: CleanupPlan, group: CleanupPlanGroup, selected: Boolean): CleanupPlan {
        val uris = group.selectableUris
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

    /** 由当前媒体库快照建方案；[protectedCount] = 无保护信号与有保护信号两次默认勾选数之差。 */
    fun build(
        items: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        id: String,
        createdAt: Long,
    ): CleanupPlan {
        val groups = CleanupCandidateGrouper.group(items, now, protections).map { group ->
            CleanupPlanGroup(
                category = group.kind,
                sourceApp = group.source,
                members = group.members.map { member ->
                    CleanupPlanMember(
                        uri = member.uri,
                        sizeBytes = member.sizeBytes,
                        captureDate = member.captureDate,
                        keeper = member.uri == group.keeperUri,
                    )
                },
                preselectedUris = group.preselectedUris,
            )
        }
        val selected = defaultSelection(groups)
        val unprotected = defaultSelection(
            CleanupCandidateGrouper.group(items, now, CleanupProtections.NONE).map { group ->
                CleanupPlanGroup(group.kind, group.source, emptyList(), group.preselectedUris)
            },
        )
        return CleanupPlan(
            id = id,
            createdAt = createdAt,
            groups = groups,
            selectedUris = selected,
            protectedCount = unprotected.size - selected.size,
        )
    }

    private fun defaultSelection(groups: List<CleanupPlanGroup>): Set<String> = groups
        .asSequence()
        .filter { group -> group.suggested }
        .flatMapTo(mutableSetOf()) { group -> group.preselectedUris }
}
```

`isTerminal` 里 CANCELLED 草稿（被新方案替换）与执行后被停止共用一个状态，续跑判定放 Coordinator（`remainingUris` 非空才可续跑）。

- [ ] **Step 4: 跑测试** → 全过；**Step 5: 提交** `feat(cleanup): CleanupPlan 协议、纯操作与构建器`

---


## Task 3: 方案落库（Room v30）

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/entity/CleanupPlanEntity.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/dao/CleanupPlanDao.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/CleanupPlanCodec.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlanRepository.kt`（接口）
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/RoomCleanupPlanRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/AppDatabase.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/local/cleanup/CleanupPlanCodecTest.kt`、`RoomCleanupPlanRepositoryTest.kt`、`androidApp/src/test/java/com/mamba/picme/data/local/Migration2930Test.kt`

约束：`androidApp` 模块**没有** kotlinx.serialization 插件，也没有 TypeConverter——成员明细用 `org.json` 手工编解码进一个 TEXT 列（先例：`LocalHandleEntity.payloadJson`）。DAO 抽象成员 ≤ 10（detekt `ComplexInterface` 阈值 10）。任务/缓存类表不进备份（先例：`user_task`、`dedup_hash` 都不在 `TagDataBackupRepository`），`cleanup_plan` 同样不进。

- [ ] **Step 1: 写失败测试**

`CleanupPlanCodecTest`（若 `org.json` 在普通 JVM 单测里是 stub 报 `Method … not mocked`，给测试类加 `@RunWith(RobolectricTestRunner::class)`）：

```kotlin
package com.mamba.picme.data.local.cleanup

import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanBuilder
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanCodecTest {

    @Test
    fun `entity round trips every plan field`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 11L,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupSuggestionKind.APP_NOISE,
                    sourceApp = AppSource.WECHAT,
                    members = listOf(CleanupPlanMember("content://x/1", 700L, 5L, keeper = false)),
                    preselectedUris = setOf("content://x/1"),
                ),
            ),
            selectedUris = setOf("content://x/1"),
            executedUris = listOf("content://x/1"),
            protectedCount = 3,
            status = CleanupPlanStatus.COMPLETED,
            completedAt = 99L,
        )
        val entity = CleanupPlanCodec.toEntity(plan, updatedAt = 42L)
        assertEquals("p1", entity.id)
        assertEquals("COMPLETED", entity.status)
        assertEquals(plan, CleanupPlanCodec.decode(entity))
    }

    @Test
    fun `malformed payload decodes to null instead of throwing`() {
        val entity = CleanupPlanEntity(
            id = "bad", createdAt = 1L, updatedAt = 1L, status = "DRAFT",
            payloadJson = "{not json", executedJson = "[]", completedAt = null,
        )
        assertNull(CleanupPlanCodec.decode(entity))
    }

    @Test
    fun `built plan survives a round trip with the same default selection`() {
        val plan = CleanupPlanBuilder.build(
            items = listOf(
                OrganizeItem(uri = "a", isVideo = false, captureDate = 1L, sizeBytes = 10L, relativePath = null, ocrText = null, pixelArea = null, labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null, exactDupGroupKey = "m"),
                OrganizeItem(uri = "b", isVideo = false, captureDate = 1L, sizeBytes = 30L, relativePath = null, ocrText = null, pixelArea = null, labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null, exactDupGroupKey = "m"),
            ),
            now = 1L,
            protections = CleanupProtections.NONE,
            id = "p",
            createdAt = 1L,
        )
        assertEquals(plan, CleanupPlanCodec.decode(CleanupPlanCodec.toEntity(plan, updatedAt = 1L)))
        assertTrue(plan.selectedUris == setOf("a"))
    }
}
```

`RoomCleanupPlanRepositoryTest`（Robolectric + `Room.inMemoryDatabaseBuilder`，照 `data/local/dao/MediaDaoCityTest.kt` 的建库方式）覆盖：`save → observePlan 收到`、`updateStatus 落库且 completedAt 写入`、`appendExecuted 追加不丢勾选集`、`cancelOtherDrafts 只作废别的草稿`、`latestOpenPlan 按 updatedAt 取最近一条未终态方案`。

`Migration2930Test`（Robolectric，照 `Migration2829Test.kt` 的四步）：Room 建库并插入一行 `media_assets` → 裸 SQLite `DROP TABLE IF EXISTS cleanup_plan` + `PRAGMA user_version = 29` + `DELETE FROM room_master_table` → 带 `AppDatabase.MIGRATION_29_30` 重开 → 断言 `cleanup_plan` 表存在、`media_assets` 行数不变、`PRAGMA user_version = 30`。

- [ ] **Step 2: 确认编译失败** → **Step 3: 实现**

`CleanupPlanEntity.kt`：

```kotlin
package com.mamba.picme.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * AI 清理方案（Agent 清理 spec §5）：身份落库，进程重启可见。
 * 明细（分组 / 成员 / 勾选集）整体序列化进 [payloadJson]；[executedJson] 单列，执行期逐批追加。
 * `status` 存 `CleanupPlanStatus.name`。不进 Tag 备份（与 `user_task` 同例）。
 */
@Entity(tableName = "cleanup_plan")
data class CleanupPlanEntity(
    @PrimaryKey
    val id: String,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String,
    val payloadJson: String,
    val executedJson: String,
    val completedAt: Long?,
)
```

`CleanupPlanDao.kt`：

```kotlin
package com.mamba.picme.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mamba.picme.data.local.entity.CleanupPlanEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CleanupPlanDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plan: CleanupPlanEntity)

    @Query("SELECT * FROM cleanup_plan WHERE id = :id")
    fun observeById(id: String): Flow<CleanupPlanEntity?>

    @Query("SELECT * FROM cleanup_plan WHERE id = :id")
    suspend fun getById(id: String): CleanupPlanEntity?

    /** 最近一条未终态方案（DRAFT / APPROVED / EXECUTING），首页「方案详情」入口复用。 */
    @Query(
        "SELECT * FROM cleanup_plan WHERE status IN ('DRAFT', 'APPROVED', 'EXECUTING') " +
            "ORDER BY updatedAt DESC LIMIT 1"
    )
    suspend fun getLatestOpen(): CleanupPlanEntity?

    @Query(
        "UPDATE cleanup_plan SET status = :status, updatedAt = :updatedAt, completedAt = :completedAt " +
            "WHERE id = :id"
    )
    suspend fun updateStatus(id: String, status: String, updatedAt: Long, completedAt: Long?)

    /** 执行期逐批追加：只动已执行集，不重写方案明细。 */
    @Query("UPDATE cleanup_plan SET executedJson = :executedJson, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateExecuted(id: String, executedJson: String, updatedAt: Long)

    /** 同一时刻只保留一份待审方案。 */
    @Query(
        "UPDATE cleanup_plan SET status = 'CANCELLED', updatedAt = :now " +
            "WHERE status = 'DRAFT' AND id != :keepId"
    )
    suspend fun cancelOtherDrafts(keepId: String, now: Long)
}
```

`CleanupPlanCodec.kt`（`org.json`；`decode` 任何解析失败返回 null 并 `Logger.w`）：

```kotlin
object CleanupPlanCodec {
    private const val TAG = "PoLang:CleanupPlan"

    fun toEntity(plan: CleanupPlan, updatedAt: Long): CleanupPlanEntity = CleanupPlanEntity(
        id = plan.id,
        createdAt = plan.createdAt,
        updatedAt = updatedAt,
        status = plan.status.name,
        payloadJson = encodePayload(plan),
        executedJson = JSONArray(plan.executedUris).toString(),
        completedAt = plan.completedAt,
    )

    fun encodePayload(plan: CleanupPlan): String = JSONObject()
        .put("id", plan.id)
        .put("createdAt", plan.createdAt)
        .put("protectedCount", plan.protectedCount)
        .put("selectedUris", JSONArray(plan.selectedUris.toList()))
        .put(
            "groups",
            JSONArray().also { array ->
                plan.groups.forEach { group ->
                    array.put(
                        JSONObject()
                            .put("category", group.category.name)
                            .put("sourceApp", group.sourceApp?.name)
                            .put("preselectedUris", JSONArray(group.preselectedUris.toList()))
                            .put(
                                "members",
                                JSONArray().also { members ->
                                    group.members.forEach { member ->
                                        members.put(
                                            JSONObject()
                                                .put("uri", member.uri)
                                                .put("sizeBytes", member.sizeBytes)
                                                .put("captureDate", member.captureDate)
                                                .put("keeper", member.keeper)
                                        )
                                    }
                                },
                            ),
                    )
                }
            },
        )
        .toString()

    fun decode(entity: CleanupPlanEntity): CleanupPlan? = runCatching {
        val root = JSONObject(entity.payloadJson)
        val groupsJson = root.getJSONArray("groups")
        val groups = (0 until groupsJson.length()).map { index -> decodeGroup(groupsJson.getJSONObject(index)) }
        CleanupPlan(
            id = entity.id,
            createdAt = root.getLong("createdAt"),
            groups = groups,
            selectedUris = toStringSet(root.getJSONArray("selectedUris")),
            executedUris = toStringList(JSONArray(entity.executedJson)),
            protectedCount = root.optInt("protectedCount", 0),
            status = CleanupPlanStatus.valueOf(entity.status),
            completedAt = entity.completedAt,
        )
    }.onFailure { error -> Logger.w(TAG, "cleanup plan decode failed id=${entity.id}", error) }
        .getOrNull()

    internal fun encodeExecuted(uris: List<String>): String = JSONArray(uris).toString()

    private fun decodeGroup(json: JSONObject): CleanupPlanGroup {
        val membersJson = json.getJSONArray("members")
        val members = (0 until membersJson.length()).map { index ->
            val member = membersJson.getJSONObject(index)
            CleanupPlanMember(
                uri = member.getString("uri"),
                sizeBytes = member.getLong("sizeBytes"),
                captureDate = member.getLong("captureDate"),
                keeper = member.getBoolean("keeper"),
            )
        }
        return CleanupPlanGroup(
            category = CleanupCategory.valueOf(json.getString("category")),
            sourceApp = json.optString("sourceApp", "").takeIf { name -> name.isNotEmpty() }?.let(AppSource::valueOf),
            members = members,
            preselectedUris = toStringSet(json.getJSONArray("preselectedUris")),
        )
    }

    private fun toStringSet(array: JSONArray): Set<String> = toStringList(array).toSet()

    private fun toStringList(array: JSONArray): List<String> =
        (0 until array.length()).map { index -> array.getString(index) }
}
```

（`Logger` 用 `com.mamba.picme.core.common.Logger`；detekt `MagicNumber` 只豁免 const——`protectedCount` 默认值的 `0` 是字面量参数允许。）

`CleanupPlanRepository.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

import kotlinx.coroutines.flow.Flow

/** 清理方案仓库（身份落库；实现见 data/local/cleanup）。 */
interface CleanupPlanRepository {
    fun observePlan(planId: String): Flow<CleanupPlan?>
    suspend fun getPlan(planId: String): CleanupPlan?
    suspend fun save(plan: CleanupPlan)
    suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long? = null)
    /** 执行期逐批追加已回收 uri。 */
    suspend fun appendExecuted(planId: String, uris: List<String>)
    /** 最近一条未终态方案；没有则 null。 */
    suspend fun latestOpenPlan(): CleanupPlan?
    /** 作废除 [keepPlanId] 外的全部草稿。 */
    suspend fun cancelOtherDrafts(keepPlanId: String, now: Long)
}
```

`RoomCleanupPlanRepository.kt`：`class RoomCleanupPlanRepository(private val dao: CleanupPlanDao, private val ioDispatcher: CoroutineDispatcher, private val clock: () -> Long = { System.currentTimeMillis() }) : CleanupPlanRepository`。每个方法 `withContext(ioDispatcher)`；`appendExecuted` 先 `getById`，把新 uri 追加到既有 `executedUris` 后 `updateExecuted(id, CleanupPlanCodec.encodeExecuted(all), clock())`（执行器串行调用，无并发写）。

`AppDatabase.kt`：`version = 30`；`entities` 列表加 `CleanupPlanEntity::class`；DAO 列表加 `abstract fun cleanupPlanDao(): CleanupPlanDao`；`.addMigrations(..., MIGRATION_28_29, MIGRATION_29_30)`；companion 末尾：

```kotlin
/**
 * Migration 29 → 30：新表 cleanup_plan（AI 清理方案，Agent 清理 M2）。只建表，不动存量行；
 * 明细整体存 payloadJson（无 TypeConverter 先例延续），不进 Tag 备份。
 */
internal val MIGRATION_29_30 = object : Migration(29, 30) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `cleanup_plan` (" +
                "`id` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "`status` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `executedJson` TEXT NOT NULL, " +
                "`completedAt` INTEGER, PRIMARY KEY(`id`))"
        )
    }
}
```

列名/类型/可空性必须与实体一致，否则 Room 重开时 `onValidateSchema` 抛错（迁移测试就是为了抓这个）。

- [ ] **Step 4: 跑测试** `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.data.local.cleanup.*" --tests "com.mamba.picme.data.local.Migration2930Test" --console=plain` → 全过；另跑 `--tests "com.mamba.picme.data.local.Migration*"` 确认旧迁移测试仍过。
- [ ] **Step 5: 提交** `feat(cleanup): 清理方案落库 cleanup_plan（Room v30）`

---

## Task 4: 保护信号数据源 + 接进首页管线

**目标**：`CleanupProtections` 的三路信号有真实来源（KEEP 抑制历史、已命名/「我」人物聚类），首页 hub 管线与方案生成用同一个源；首页行从此带上保护信号（数字与方案一致）。

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/swipe/SwipeKeepHistory.kt`（接口加 `observe()` 默认实现）
- Modify: `androidApp/src/main/java/com/mamba/picme/data/preferences/DataStoreSwipeKeepHistoryStore.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/dao/PersonDao.kt`（两个新查询）
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupProtectionSource.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/DataCleanupProtectionSource.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupViewModel.kt`、`androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`（工厂传入）
- Test: `androidApp/src/test/java/com/mamba/picme/data/local/cleanup/DataCleanupProtectionSourceTest.kt`、`androidApp/src/test/java/com/mamba/picme/features/gallery/dedup/DedupViewModelHubProtectionTest.kt`

- [ ] **Step 1: 写失败测试**

`DataCleanupProtectionSourceTest`（kotlinx-coroutines-test）：

```kotlin
@Test
fun `buildProtections drops expired keep entries and passes person uris through`() {
    val now = 1_800_000_000_000L
    val entries = setOf(
        SwipeKeepHistory.encode("fresh", now - 1000L),
        SwipeKeepHistory.encode("stale", now - SwipeKeepHistory.TTL_MS),
    )
    val protections = DataCleanupProtectionSource.buildProtections(entries, setOf("named"), now)
    assertEquals(setOf("fresh"), protections.keepSuppressedUris)
    assertEquals(setOf("named"), protections.protectedPersonUris)
    assertTrue(protections.userKeptUris.isEmpty())
}

@Test
fun `observeProtections emits whenever keep history or persons change`() = runTest {
    val keep = MutableStateFlow(setOf(SwipeKeepHistory.encode("a", 1L)))
    val persons = MutableStateFlow(listOf("p"))
    val source = DataCleanupProtectionSource(FakeKeepStore(keep), FakePersonUris(persons), StandardTestDispatcher(testScheduler)) { 1_800_000_000_000L }
    val collected = mutableListOf<CleanupProtections>()
    val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { source.observeProtections().collect { protections -> collected += protections } }
    assertThat(collected.last().protectedPersonUris).containsExactly("p")
    persons.value = listOf("p", "q")
    assertThat(collected.last().protectedPersonUris).containsExactly("p", "q")
    job.cancel()
}
```

（`DataCleanupProtectionSource` 的构造参数抽成两个窄接口，便于 fake：`keepHistory: SwipeKeepHistoryStore`、`personUris: NamedOrSelfPersonUris`——后者是新接口 `fun observeUris(): Flow<List<String>>; suspend fun loadUris(): List<String>`，`PersonDao` 的扩展函数把它适配出来。）

`DedupViewModelHubProtectionTest`（照 `DedupViewModelTest` 现有的 fake 仓库写法）：注入 `protectionSource`，让一条微信照片在 `protectedPersonUris` 里 → `organizeHub.suggestions` 的 APP_NOISE 行不含它；换成 NONE → 含它。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

`SwipeKeepHistoryStore` 加默认成员（不破坏现有 fake）：

```kotlin
interface SwipeKeepHistoryStore {
    suspend fun load(): Set<String>
    suspend fun save(entries: Set<String>)
    /** 条目变化流；默认一次性读取，DataStore 实现覆写为响应式。 */
    fun observe(): Flow<Set<String>> = flow { emit(load()) }
}
```

`DataStoreSwipeKeepHistoryStore`：

```kotlin
    override fun observe(): Flow<Set<String>> =
        context.dataStore.data
            .catch { exception -> if (exception is IOException) emit(emptyPreferences()) else throw exception }
            .map { preferences -> preferences[key] ?: emptySet() }
            .distinctUntilChanged()
```

`PersonDao` 追加（`faceId` 是 `persons.personId` 的字符串形态，与 `getPersonPhotoCounts` 的 `GROUP BY faceId` 同源）：

```kotlin
    /** 已命名人物或「我」的人物聚类成员 uri（清理方案保护信号，Agent 清理 spec §15 D4）。 */
    @Query(
        """
        SELECT DISTINCT m.uri FROM media_assets m
        INNER JOIN persons p ON m.faceId = CAST(p.personId AS TEXT)
        WHERE p.is_self = 1 OR (p.name IS NOT NULL AND p.name != '')
        """
    )
    fun observeNamedOrSelfPersonUris(): Flow<List<String>>

    @Query(
        """
        SELECT DISTINCT m.uri FROM media_assets m
        INNER JOIN persons p ON m.faceId = CAST(p.personId AS TEXT)
        WHERE p.is_self = 1 OR (p.name IS NOT NULL AND p.name != '')
        """
    )
    suspend fun getNamedOrSelfPersonUris(): List<String>
```

`CleanupProtectionSource.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

/** 「已命名 / 我」人物聚类成员 uri 的读取口（由 PersonDao 适配）。 */
interface NamedOrSelfPersonUris {
    fun observeUris(): Flow<List<String>>
    suspend fun loadUris(): List<String>
}

interface CleanupProtectionSource {
    fun observeProtections(): Flow<CleanupProtections>
    suspend fun snapshot(): CleanupProtections

    companion object {
        /** 测试 / 无保护数据时的空源。 */
        val NONE: CleanupProtectionSource = object : CleanupProtectionSource {
            override fun observeProtections(): Flow<CleanupProtections> = flowOf(CleanupProtections.NONE)
            override suspend fun snapshot(): CleanupProtections = CleanupProtections.NONE
        }
    }
}
```

`DataCleanupProtectionSource.kt`：

```kotlin
class DataCleanupProtectionSource(
    private val keepHistory: SwipeKeepHistoryStore,
    private val personUris: NamedOrSelfPersonUris,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CleanupProtectionSource {

    override fun observeProtections(): Flow<CleanupProtections> = combine(
        keepHistory.observe(),
        personUris.observeUris(),
    ) { entries, protected ->
        buildProtections(entries, protected.toSet(), clock())
    }
        .flowOn(ioDispatcher)
        .distinctUntilChanged()

    override suspend fun snapshot(): CleanupProtections = withContext(ioDispatcher) {
        buildProtections(keepHistory.load(), personUris.loadUris().toSet(), clock())
    }

    companion object {
        /** 过期的 KEEP 条目在这里裁掉（TTL 由 [SwipeKeepHistory] 统一定义）。 */
        fun buildProtections(
            keepEntries: Set<String>,
            protectedPersonUris: Set<String>,
            now: Long,
        ): CleanupProtections = CleanupProtections(
            keepSuppressedUris = SwipeKeepHistory.activeUris(SwipeKeepHistory.activeEntries(keepEntries, now)),
            protectedPersonUris = protectedPersonUris,
        )
    }
}
```

`PersonDao` → `NamedOrSelfPersonUris` 的适配（放 `DataCleanupProtectionSource.kt` 底部）：

```kotlin
/** PersonDao 的窄适配（只暴露两个查询，仓库不依赖整个 DAO）。 */
class PersonDaoNamedOrSelfUris(private val dao: PersonDao) : NamedOrSelfPersonUris {
    override fun observeUris(): Flow<List<String>> = dao.observeNamedOrSelfPersonUris()
    override suspend fun loadUris(): List<String> = dao.getNamedOrSelfPersonUris()
}
```

`DedupViewModel`：构造参数追加（放 `ioDispatcher` 之前）

```kotlin
    /** 清理建议 / AI 清理方案的保护信号（M2）；默认空源，旧测试与旧调用方零改动。 */
    private val protectionSource: CleanupProtectionSource = CleanupProtectionSource.NONE,
```

`organizeHub` 改成双上游（`DedupViewModel.kt:138-160`）：

```kotlin
    val organizeHub: StateFlow<OrganizeHubData> = combine(
        organizeRepository.observeItems(),
        protectionSource.observeProtections(),
    ) { items, protections ->
        val now = System.currentTimeMillis()
        val board = OrganizeCategorizer.board(items, now)
        OrganizeHubData(
            board = board,
            story = StorageStory.of(items, board, now),
            suggestions = CleanupSuggestions.of(items, now, protections),
            quickTidyCover = OrganizeHubProjections.newestPhotoUri(items),
            swipeMonths = SwipeMonths.availableMonths(items),
        )
    }
```

其余（`.distinctUntilChanged()` / `.catch` / `.flowOn(ioDispatcher)` / `.stateIn`）不动。`AppContainer.createDedupViewModelFactory`（`:1309-1319`）与 `DedupViewModelFactory`（`:215-232`）加 `protectionSource = cleanupProtectionSource`（新组件，声明见 Task 7 的容器清单；本任务先加 `override val cleanupProtectionSource: CleanupProtectionSource by lazy { DataCleanupProtectionSource(DataStoreSwipeKeepHistoryStore(context), PersonDaoNamedOrSelfUris(personDao), Dispatchers.IO) }`）。

- [ ] **Step 4: 跑测试**：`--tests "com.mamba.picme.data.local.cleanup.*"`、`--tests "com.mamba.picme.features.gallery.dedup.*"`（`DedupViewModelTest` 1166 行必须原样全过）、`--tests "com.mamba.picme.domain.organize.*"`。
- [ ] **Step 5: 提交** `feat(cleanup): 保护信号数据源接入首页清理建议`

---

## Task 5: 执行器（分批静默回收 + 系统确认兜底）

**设计（上游 spec §15 D1）**

- 持 MANAGE_MEDIA 且用户开了「删除不再询问」→ 直接走 `TrashBackend.trySilentTrash`，每批 50，批间更新进度、落库已执行集，CANCEL 在批间生效。
- 否则（或静默批里有漏网）→ 剩余 uri 合成**一个**系统确认请求，经 `TrashSessionController.requestTrash(uris, tag)` 发出，由界面宿主（Task 8）拉起系统弹窗；等待期间进度为不定态，用户拒绝即停止。
- 执行器独占一个 `consent` 控制器；该控制器的后端是 `silentTrashEnabled = { false }` 的 `DedupTrashBackend`，于是控制器只走「系统确认」一条路（一次请求恰好一个 outcome），静默路径由执行器直接调 `backend`。这样不改 `TrashSessionController`，也没有「一次请求两个 Trashed」的歧义。
- 同一时刻只跑一个方案（单授权通道）；执行清单在开始时按 `queryExisting` 复算，已不存在的 uri 计入 `skipped`。

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/trash/TrashSessionController.kt`（`TrashBackend` 加一个默认成员）
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/trash/DedupTrashBackend.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlanExecutor.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/cleanup/CleanupPlanExecutorTest.kt`

- [ ] **Step 1: 写失败测试**（JUnit4 + `kotlinx.coroutines.test`；`FakeBackend` 自己声明，实现 `TrashBackend`；`consent` 用真 `TrashSessionController(FakeBackend, backgroundScope, StandardTestDispatcher(testScheduler))`）

用例清单（每个一条 `@Test`，中文反引号命名，照 `TrashSessionControllerTest` 风格）：

1. `静默可用时按批回收并逐批落库进度`（`batchSize = 2`、5 个 uri 全成功 → `appendExecuted` 被调 3 次、`onTrashed` 每批一次、终态 `COMPLETED` 且 `trashedCount = 5`、方案状态 `COMPLETED`）
2. `取消在批间生效且已回收的不回滚`（第 1 批后 `executor.cancel(planId)` → 终态 `CANCELLED`、`trashedCount` = 一批）
3. `执行清单里已不存在的 uri 被跳过不算失败`（`queryExisting` 只回 3/5 → `skippedCount = 2`、只对 3 个发请求）
4. `静默不可用时合并为一次系统确认并等待用户`（进入 `WAITING_CONSENT` 且 `fraction == null`；测试里读 `controller.pendingRequest.value` 后 `controller.onTrashResult(true)` → `COMPLETED`）
5. `用户拒绝系统弹窗即停止`（`onTrashResult(false)` → `CANCELLED`）
6. `系统确认只放行一部分时报告失败数`（`queryExisting` 在确认后仍回 1 个 → `COMPLETED` + `failedCount = 1`）
7. `草稿方案不能启动`（`DRAFT` → `start` 返回 false）
8. `同一时刻只跑一个方案`（第一个在等系统确认时第二个 `start` 返回 false）
9. `续跑从已执行集之后开始`（`EXECUTING` + `executedUris = [a]` → 只处理其余）
10. `后端不支持时失败且不碰回收站`（`isSupported = false` → `FAILED`，`trySilentTrash` / `requestTrash` 都没被调用）

- [ ] **Step 2: 确认编译失败** → **Step 3: 实现**

`TrashBackend` 加默认成员（不破坏现有 fake）：

```kotlin
    /** 静默回收当前是否可用（用户开关开 + 持 MANAGE_MEDIA）；默认 false。供执行器决定分批或单次授权形态。 */
    suspend fun canSilentTrash(): Boolean = false
```

`DedupTrashBackend` 覆写：`override suspend fun canSilentTrash(): Boolean = silentTrashEnabled() && trashManager.canManageMedia()`

`CleanupPlanExecutor.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

/** 一次方案执行的阶段。 */
enum class CleanupExecutePhase { RUNNING, WAITING_CONSENT, COMPLETED, CANCELLED, FAILED }

/** 执行进度快照（仅内存；终态值停留在 [CleanupPlanExecutor.progress] 直到下一次执行）。 */
data class CleanupExecuteProgress(
    val planId: String,
    val phase: CleanupExecutePhase,
    /** 执行清单总数 = 勾选集大小。 */
    val total: Int,
    val trashedCount: Int,
    val freedBytes: Long,
    /** 开始执行时已不在媒体库的 uri 数（不算失败）。 */
    val skippedCount: Int = 0,
    /** 系统确认后仍未删除的 uri 数。 */
    val failedCount: Int = 0,
) {
    val isActive: Boolean
        get() = phase == CleanupExecutePhase.RUNNING || phase == CleanupExecutePhase.WAITING_CONSENT
    val processedCount: Int get() = trashedCount + skippedCount + failedCount

    /** 等待系统确认期间为不定进度。 */
    val fraction: Float?
        get() = when {
            phase == CleanupExecutePhase.WAITING_CONSENT -> null
            total <= 0 -> 1f
            else -> (processedCount.toFloat() / total).coerceIn(0f, 1f)
        }
}

/**
 * 清理方案执行器（Agent 清理 spec §4/§15 D1）：批准后串行驱动既有回收站通路。
 * - 静默可用：`TrashBackend.trySilentTrash` 分批（[SILENT_BATCH_SIZE]），批间更新进度、落库、可取消；
 * - 否则 / 漏网：剩余 uri 合成一个系统确认请求，经独占的 [TrashSessionController] 等界面宿主拉起弹窗；
 * - 已回收的不回滚（回收站即撤销通道），CANCEL 只停后续；
 * - 同一时刻只跑一个方案（单授权通道）。
 */
class CleanupPlanExecutor(
    private val plans: CleanupPlanRepository,
    private val backend: TrashBackend,
    private val consent: TrashSessionController,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val onTrashed: suspend (uris: List<String>) -> Unit = {},
    private val onCompleted: suspend (plan: CleanupPlan) -> Unit = {},
    private val batchSize: Int = SILENT_BATCH_SIZE,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val running = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private val _progress = MutableStateFlow<CleanupExecuteProgress?>(null)
    val progress: StateFlow<CleanupExecuteProgress?> = _progress.asStateFlow()

    /** 当前系统确认请求的结局等待句柄；outcome / errorEvent 任一到达即完成。 */
    @Volatile
    private var outcomeAwaiter: CompletableDeferred<TrashOutcome?>? = null

    init {
        // 订阅者必须先于首个请求就位：outcomes 是 replay=0 的 SharedFlow，Cancelled / Unsupported 走 tryEmit
        scope.launch {
            consent.outcomes.collect { outcome -> outcomeAwaiter?.complete(outcome) }
        }
        scope.launch {
            consent.errorEvent.collect { raised ->
                if (raised) {
                    consent.consumeErrorEvent()
                    outcomeAwaiter?.complete(null)
                }
            }
        }
    }

    val isRunning: Boolean get() = running.get()

    /** 启动或续跑：方案须为 APPROVED（首次）或 EXECUTING（续跑）；已有执行在跑返回 false。 */
    suspend fun start(planId: String): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val plan = plans.getPlan(planId)
        if (plan == null ||
            (plan.status != CleanupPlanStatus.APPROVED && plan.status != CleanupPlanStatus.EXECUTING)
        ) {
            running.set(false)
            return false
        }
        cancelRequested.set(false)
        scope.launch { run(plan) }
        return true
    }

    /** 停止后续批次；已回收的不回滚。系统确认弹窗开着时等于撤回该请求。 */
    fun cancel(planId: String) {
        if (!running.get() || _progress.value?.planId != planId) return
        cancelRequested.set(true)
        consent.cancelPendingRequest(tagFor(planId))
    }

    private suspend fun run(plan: CleanupPlan) {
        val planId = plan.id
        try {
            if (plan.status != CleanupPlanStatus.EXECUTING) {
                plans.updateStatus(planId, CleanupPlanStatus.EXECUTING)
            }
            val tally = Tally(plan)
            publish(CleanupExecutePhase.RUNNING, tally, planId)
            val remaining = CleanupPlanOps.remainingUris(plan)
            val existing = withContext(ioDispatcher) { backend.queryExisting(remaining) }.toSet()
            val targets = remaining.filter { uri -> uri in existing }
            tally.skipped = remaining.size - targets.size
            if (!backend.isSupported) {
                settle(planId, CleanupExecutePhase.FAILED, tally)
                return
            }
            val leftovers = if (backend.canSilentTrash()) trashSilently(planId, tally, targets) else targets
            if (leftovers.isNotEmpty() && !cancelRequested.get()) {
                tally.failed = requestConsent(planId, tally, leftovers).size
            }
            val phase = if (cancelRequested.get()) CleanupExecutePhase.CANCELLED else CleanupExecutePhase.COMPLETED
            settle(planId, phase, tally)
        } finally {
            running.set(false)
        }
    }

    /** 静默分批；返回静默没搞定的 uri（留待系统确认）。 */
    private suspend fun trashSilently(planId: String, tally: Tally, targets: List<String>): List<String> {
        var leftovers = emptyList<String>()
        for (batch in targets.chunked(batchSize)) {
            if (cancelRequested.get()) break
            val done = withContext(ioDispatcher) { backend.trySilentTrash(batch) ?: emptyList() }.toSet()
            val hit = batch.filter { uri -> uri in done }
            if (hit.isNotEmpty()) {
                tally.trashed += hit
                plans.appendExecuted(planId, hit)
                onTrashed(hit)
            }
            leftovers += batch.filter { uri -> uri !in done }
            publish(CleanupExecutePhase.RUNNING, tally, planId)
        }
        return leftovers
    }

    /** 发一次系统确认并等结局；返回确认后仍未删除的 uri。 */
    private suspend fun requestConsent(planId: String, tally: Tally, uris: List<String>): List<String> {
        if (consent.pendingRequest.value != null) return uris
        val awaiter = CompletableDeferred<TrashOutcome?>()
        outcomeAwaiter = awaiter
        publish(CleanupExecutePhase.WAITING_CONSENT, tally, planId)
        consent.requestTrash(uris, tagFor(planId))
        return when (val outcome = awaiter.await()) {
            is TrashOutcome.Trashed -> uris - outcome.trashedUris.toSet()
            is TrashOutcome.Cancelled -> {
                cancelRequested.set(true)
                uris
            }
            // null = 授权请求构造失败；Unsupported = 平台不支持——都按「未能删除」结算
            else -> uris
        }
    }

    private suspend fun settle(planId: String, phase: CleanupExecutePhase, tally: Tally) {
        val status = when (phase) {
            CleanupExecutePhase.COMPLETED -> CleanupPlanStatus.COMPLETED
            CleanupExecutePhase.CANCELLED -> CleanupPlanStatus.CANCELLED
            CleanupExecutePhase.RUNNING,
            CleanupExecutePhase.WAITING_CONSENT,
            CleanupExecutePhase.FAILED,
            -> null
        }
        if (status != null) plans.updateStatus(planId, status, clock())
        publish(phase, tally, planId)
        if (phase == CleanupExecutePhase.COMPLETED) {
            plans.getPlan(planId)?.let { finalPlan -> onCompleted(finalPlan) }
        }
    }

    private fun publish(phase: CleanupExecutePhase, tally: Tally, planId: String) {
        _progress.value = CleanupExecuteProgress(
            planId = planId,
            phase = phase,
            total = tally.total,
            trashedCount = tally.trashed.size,
            freedBytes = tally.freedBytes(),
            skippedCount = tally.skipped,
            failedCount = tally.failed,
        )
    }

    private class Tally(val plan: CleanupPlan) {
        val total: Int = plan.selectedUris.size
        var trashed: MutableList<String> = plan.executedUris.toMutableList()
        var skipped = 0
        var failed = 0
        private val sizes: Map<String, Long> = plan.groups
            .flatMap { group -> group.members }
            .associate { member -> member.uri to member.sizeBytes }

        fun freedBytes(): Long = trashed.sumOf { uri -> sizes[uri] ?: 0L }
    }

    companion object {
        /** 静默回收每批 uri 数（spec §15 D1；`createTrashRequest` 的 URI 数没有平台上限，保守取值）。 */
        const val SILENT_BATCH_SIZE = 50
        private const val TAG_PREFIX = "cleanup:"
        fun tagFor(planId: String): String = TAG_PREFIX + planId
    }
}
```

- [ ] **Step 4: 跑测试** `--tests "com.mamba.picme.domain.cleanup.CleanupPlanExecutorTest"`、`--tests "com.mamba.picme.domain.trash.*"`（`TrashSessionControllerTest` 21 条须原样通过）。
- [ ] **Step 5: 提交** `feat(cleanup): 清理方案执行器——静默分批 + 系统确认兜底`

---


## Task 6: 任务协议扩展与 `CLEANUP_EXECUTE` 适配器

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/usertask/UserTask.kt`、`UserTaskMapping.kt`、`UserTaskRegistry.kt`
- Modify: `shared/src/commonTest/kotlin/com/mamba/picme/domain/usertask/UserTaskMappingTest.kt`、`UserTaskRegistryTest.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/usertask/CleanupExecuteTaskAdapter.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`（`startUserTaskAdapters()`）
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/taskcenter/UserTaskLabels.kt`、`UserTaskCard.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeHubProjections.kt`（`ORGANIZE_TASK_KINDS`）
- Modify: `iosApp/PoLang/Features/Main/MainTabView.swift`（仅让 iOS 仍可编译）
- Test: `androidApp/src/test/java/com/mamba/picme/domain/usertask/CleanupExecuteTaskAdapterTest.kt`、`androidApp/src/test/java/com/mamba/picme/domain/organize/OrganizeHubProjectionsTest.kt`（补一条）

- [ ] **Step 1: 写失败测试**

shared `UserTaskMappingTest` 追加：

```kotlin
    @Test
    fun `cleanup execute opens the plan page`() {
        assertEquals(UserTaskDestination.CLEANUP_PLAN, UserTaskMapping.destinationFor(UserTaskKind.CLEANUP_EXECUTE))
    }

    @Test
    fun `cleanup execute only supports cancel while active and retry after failure`() {
        assertEquals(setOf(UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.RUNNING))
        assertEquals(setOf(UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.PAUSED))
        assertEquals(setOf(UserTaskAction.RETRY), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.FAILED))
        assertEquals(setOf(UserTaskAction.PAUSE, UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.DEDUP_SCAN, UserTaskStatus.RUNNING))
    }
```

`UserTaskRegistryTest` 追加：`CLEANUP_EXECUTE 行的 supportedActions 不含 PAUSE`（`upsertStatus("cleanup:p1", CLEANUP_EXECUTE, null, RUNNING)` → `tasks.value.single().supportedActions == setOf(CANCEL)`）。

`CleanupExecuteTaskAdapterTest`（照 `DedupScanTaskAdapterTest`：`FakeDao : UserTaskDao` + 真 `RoomUserTaskStore`；`executor` 用真 `CleanupPlanExecutor` + `FakeBackend`，`progressFlow` 直接传 `MutableStateFlow<CleanupExecuteProgress?>`）：

1. `执行中同步为运行态任务并带进度与已处理文本`（RUNNING，`progress = 0.5f`、`progressText = "1/2"`、`destination = CLEANUP_PLAN`、`supportedActions = {CANCEL}`）
2. `带失败数的完成态附 PARTIAL_FAILURES`（COMPLETED + `failedCount = 1` → `errorCode = PARTIAL_FAILURES`、`errorDetail = "1"`）
3. `干净完成与停止分别落 COMPLETED 和 CANCELLED`
4. `启动对账把非当前执行的活动行判为进程终止`（flow 发 `null`，库里有一条别的方案的 RUNNING 行 → 该行 `FAILED` + `PROCESS_TERMINATED`）
5. `取消与重试转发给控制口，暂停恢复忽略`

`OrganizeHubProjectionsTest` 追加：`清理任务进最近区块且进行中优先`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

shared `UserTask.kt`：

```kotlin
enum class UserTaskKind { TAG_SCAN, MODEL_DOWNLOAD, DEDUP_SCAN, CLEANUP_EXECUTE }
enum class UserTaskDestination { TAG_SCAN_CONTROL, MODEL_CENTER, ORGANIZE_HUB, CLEANUP_PLAN }
```

`UserTaskMapping.kt`：`destinationFor` 加分支；新增带 kind 的重载（旧的单参 `actionsFor(status)` 保留）：

```kotlin
    /**
     * 体系可收窄动词集（不超出 [actionsFor]）：一次性清理任务只承诺取消（进行中）与重试（失败后续跑），
     * 没有可恢复的暂停中间态（spec《2026-11-22-agent-cleanup-design》§9）。
     */
    fun actionsFor(kind: UserTaskKind, status: UserTaskStatus): Set<UserTaskAction> {
        val base = actionsFor(status)
        return if (kind == UserTaskKind.CLEANUP_EXECUTE) {
            base - UserTaskAction.PAUSE - UserTaskAction.RESUME
        } else {
            base
        }
    }
```

`UserTaskRegistry.toUserTask`：`supportedActions = UserTaskMapping.actionsFor(kind, status)`。

`CleanupExecuteTaskAdapter.kt`：

```kotlin
package com.mamba.picme.domain.usertask

/** 清理任务的引擎控制口（真实实现转给 `CleanupPlanCoordinator.control`）。 */
fun interface CleanupExecuteControl {
    suspend operator fun invoke(action: String, planId: String)
}

/**
 * `CLEANUP_EXECUTE` 适配器：一个方案一个任务（`cleanup:<planId>`），进度取自 [CleanupPlanExecutor.progress]。
 * 启动对账：进度流为 null 时，活动行对应的方案若不在执行中 → 进程曾死在任务里 → FAILED + RETRY（续跑）。
 */
class CleanupExecuteTaskAdapter(
    private val registry: UserTaskRegistry,
    private val control: CleanupExecuteControl,
    private val scope: CoroutineScope,
    private val progressFlow: Flow<CleanupExecuteProgress?>,
) : UserTaskAdapter {

    override val kind: UserTaskKind = UserTaskKind.CLEANUP_EXECUTE

    override fun start() {
        scope.launch { progressFlow.collect { progress -> sync(progress) } }
    }

    internal suspend fun sync(progress: CleanupExecuteProgress?) {
        when {
            progress != null && progress.isActive -> syncActive(progress)
            progress != null -> syncTerminal(progress)
            else -> reconcileOrphans()
        }
    }

    private suspend fun syncActive(progress: CleanupExecuteProgress) {
        val taskId = taskIdFor(progress.planId)
        registry.upsertStatus(taskId, kind, displayName = null, status = UserTaskStatus.RUNNING)
        registry.updateProgress(
            taskId,
            TaskProgressSnapshot(
                progress = progress.fraction,
                progressText = "${progress.processedCount}/${progress.total}",
                etaMs = null,
            ),
        )
    }

    private suspend fun syncTerminal(progress: CleanupExecuteProgress) {
        val status = when (progress.phase) {
            CleanupExecutePhase.COMPLETED -> UserTaskStatus.COMPLETED
            CleanupExecutePhase.CANCELLED -> UserTaskStatus.CANCELLED
            CleanupExecutePhase.FAILED,
            CleanupExecutePhase.RUNNING,
            CleanupExecutePhase.WAITING_CONSENT,
            -> UserTaskStatus.FAILED
        }
        val partial = progress.phase == CleanupExecutePhase.COMPLETED && progress.failedCount > 0
        registry.upsertStatus(
            id = taskIdFor(progress.planId),
            kind = kind,
            displayName = null,
            status = status,
            errorCode = if (partial) UserTaskErrorCode.PARTIAL_FAILURES else null,
            errorDetail = if (partial) progress.failedCount.toString() else null,
        )
    }

    private suspend fun reconcileOrphans() {
        registry.activeIdsOfKind(kind).forEach { taskId ->
            registry.upsertStatus(taskId, kind, displayName = null, status = UserTaskStatus.FAILED, errorCode = UserTaskErrorCode.PROCESS_TERMINATED)
        }
    }

    override suspend fun perform(taskId: String, action: UserTaskAction) {
        val planId = planIdOf(taskId) ?: return
        val verb = when (action) {
            UserTaskAction.CANCEL -> ACTION_CANCEL
            UserTaskAction.RETRY -> ACTION_RETRY
            UserTaskAction.PAUSE,
            UserTaskAction.RESUME,
            -> return
        }
        control(verb, planId)
    }

    companion object {
        const val ID_PREFIX = "cleanup:"
        const val ACTION_CANCEL = "cancel"
        const val ACTION_RETRY = "retry"

        fun taskIdFor(planId: String): String = ID_PREFIX + planId

        fun planIdOf(taskId: String): String? =
            taskId.takeIf { id -> id.startsWith(ID_PREFIX) && id.length > ID_PREFIX.length }
                ?.removePrefix(ID_PREFIX)
    }
}
```

`AppContainer.startUserTaskAdapters()`（`:939-954` 之后）注册：

```kotlin
        // AI 清理执行（Agent 清理 M2）：一个方案一个任务，进度取自执行器
        userTaskRegistry.registerAdapter(
            CleanupExecuteTaskAdapter(
                registry = userTaskRegistry,
                control = CleanupExecuteControl { action, planId -> cleanupPlanCoordinator.control(action, planId) },
                scope = userTaskScope,
                progressFlow = cleanupPlanExecutor.progress,
            )
        )
```

`UserTaskLabels.userTaskTitleRes`：`UserTaskKind.CLEANUP_EXECUTE -> R.string.user_task_title_cleanup_execute`；`UserTaskCard.kindIcon`：`CLEANUP_EXECUTE` 用整理页同款图标（查 `MainPagerHost.kt` 底栏「整理」用的 `ImageVector`，复用同一个，别引新图标库成员）。

`OrganizeHubProjections.ORGANIZE_TASK_KINDS` 加 `UserTaskKind.CLEANUP_EXECUTE`。

`MainActivity.kt:921-936`：`onOpenUserTaskDestination` 改成接收整个 `UserTask`（`TaskCenterScreen` 的参数类型同步改成 `(UserTask) -> Unit`，`:265` 处传 `task`），新增分支：

```kotlin
                UserTaskDestination.CLEANUP_PLAN -> {
                    CleanupExecuteTaskAdapter.planIdOf(task.id)?.let { planId ->
                        navController.navigate(Screen.CleanupPlan.createRoute(planId), navOptions { launchSingleTop = true })
                    }
                }
```

`MainTabView.swift:218-231`：`switch destination` 加 `case .cleanupPlan: …`，行为同 `.organizeHub`（切到整理页；iOS 方案页随 `/ios-follow`）。其余 Swift 侧（`UserTaskCardView.swift` 的二元三目）不在本批处理，登记到 `docs/01-PRODUCT/IOS_TASK_STATUS.md`（Task 11）。

- [ ] **Step 4: 跑测试**：`./gradlew :shared:jvmTest --console=plain`；`--tests "com.mamba.picme.domain.usertask.*"`、`--tests "com.mamba.picme.features.chat.taskcenter.*"`、`--tests "com.mamba.picme.domain.organize.OrganizeHubProjectionsTest"`。本任务的 Android 编译会依赖 Task 7 的 `cleanupPlanCoordinator` / `cleanupPlanExecutor` 容器成员——**Task 6 与 Task 7 同一批实施**（先做 Task 7 的 Coordinator，再回来接 `startUserTaskAdapters()`）。
- [ ] **Step 5: 提交**（与 Task 7 合并成一个提交也可）`feat(usertask): 新增 CLEANUP_EXECUTE 任务类型与适配器`

---

## Task 7: 协调器与方案页 ViewModel

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlanCoordinator.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`（新组件 + 工厂）
- Test: `androidApp/src/test/java/com/mamba/picme/domain/cleanup/CleanupPlanCoordinatorTest.kt`、`androidApp/src/test/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanViewModelTest.kt`

- [ ] **Step 1: 写失败测试**

`CleanupPlanCoordinatorTest`（fake：`InMemoryCleanupPlanRepository : CleanupPlanRepository`、`FakeOrganizeRepository`（`loadItems()` 返回固定列表）、`CleanupProtectionSource` 用 fake、`FakeBackend`；执行器用真实现 + `backgroundScope`）：

1. `prepareDraft 落一份草稿并作废旧草稿`
2. `prepareDraft 把去重结果里用户改过的保留项并进保护信号`（`userKeptUris = {"b"}` → 方案默认勾选不含 b）
3. `approve 拒绝空勾选与未支持的设备`（`NOTHING_SELECTED` / `UNSUPPORTED`）
4. `approve 在已有执行时返回 BUSY`
5. `approve 把草稿置为 APPROVED 并启动执行`
6. `discard 只作废草稿`
7. `retry 对被停止且有剩余的方案续跑，对已完成的返回 false`
8. `openPlan 复用 30 分钟内的草稿否则重新生成`（`DRAFT_TTL_MS` 边界：`updatedAt` 刚好等于 TTL 时视为过期）

`CleanupPlanViewModelTest`：`toggleMember 在草稿态落库、非草稿态忽略`、`approve 被拒时发事件`、`plan 与 task 流按 planId 取数`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

```kotlin
package com.mamba.picme.domain.cleanup

/** 批准结果（拒绝原因供界面提示）。 */
sealed interface CleanupApproveResult {
    data object Started : CleanupApproveResult
    data class Rejected(val reason: CleanupRejectReason) : CleanupApproveResult
}

enum class CleanupRejectReason { NOT_FOUND, NOT_DRAFT, NOTHING_SELECTED, UNSUPPORTED, BUSY }

/**
 * AI 清理方案的用例层：生成草稿、批准、放弃、停止、续跑。批准是唯一闸门——
 * 这里之前的任何操作都不写媒体库；执行交给 [CleanupPlanExecutor]。
 */
class CleanupPlanCoordinator(
    private val plans: CleanupPlanRepository,
    private val organizeRepository: OrganizeRepository,
    private val protectionSource: CleanupProtectionSource,
    private val executor: CleanupPlanExecutor,
    private val silentTrash: suspend () -> Boolean,
    private val supported: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    fun observePlan(planId: String): Flow<CleanupPlan?> = plans.observePlan(planId)

    /**
     * 按当前媒体库快照生成待审方案；同一时刻只保留一份草稿（其余作废）。
     * [userKeptUris] = 去重结果页里用户手动改过的保留项，并进保护信号后永不默认勾选。
     */
    suspend fun prepareDraft(userKeptUris: Set<String> = emptySet()): CleanupPlan = withContext(ioDispatcher) {
        val now = clock()
        val base = protectionSource.snapshot()
        val plan = CleanupPlanBuilder.build(
            items = organizeRepository.loadItems(),
            now = now,
            protections = base.copy(userKeptUris = base.userKeptUris + userKeptUris),
            id = newId(),
            createdAt = now,
        )
        plans.cancelOtherDrafts(plan.id, now)
        plans.save(plan)
        plan
    }

    /** 首页「方案详情」入口：30 分钟内已有草稿则复用，否则重新生成。 */
    suspend fun openPlan(userKeptUris: Set<String> = emptySet()): CleanupPlan {
        val now = clock()
        val draft = plans.latestOpenPlan()
        return if (draft != null && draft.status == CleanupPlanStatus.DRAFT && now - draft.createdAt <= DRAFT_TTL_MS) {
            draft
        } else {
            prepareDraft(userKeptUris)
        }
    }

    /** 草稿态下改勾选；其它状态忽略。 */
    suspend fun saveSelection(plan: CleanupPlan) = withContext(ioDispatcher) {
        if (plan.status == CleanupPlanStatus.DRAFT) plans.save(plan)
    }

    suspend fun approve(planId: String): CleanupApproveResult {
        val plan = plans.getPlan(planId) ?: return CleanupApproveResult.Rejected(CleanupRejectReason.NOT_FOUND)
        if (plan.status != CleanupPlanStatus.DRAFT) return CleanupApproveResult.Rejected(CleanupRejectReason.NOT_DRAFT)
        if (plan.selectedUris.isEmpty()) return CleanupApproveResult.Rejected(CleanupRejectReason.NOTHING_SELECTED)
        if (!supported()) return CleanupApproveResult.Rejected(CleanupRejectReason.UNSUPPORTED)
        if (executor.isRunning) return CleanupApproveResult.Rejected(CleanupRejectReason.BUSY)
        plans.updateStatus(planId, CleanupPlanStatus.APPROVED)
        return if (executor.start(planId)) {
            CleanupApproveResult.Started
        } else {
            plans.updateStatus(planId, CleanupPlanStatus.DRAFT)
            CleanupApproveResult.Rejected(CleanupRejectReason.BUSY)
        }
    }

    suspend fun discard(planId: String) {
        val plan = plans.getPlan(planId) ?: return
        if (plan.status == CleanupPlanStatus.DRAFT) plans.updateStatus(planId, CleanupPlanStatus.CANCELLED)
    }

    fun cancel(planId: String) = executor.cancel(planId)

    /** 续跑：被停止或被中断的方案，从剩余项继续；没有剩余返回 false。 */
    suspend fun retry(planId: String): Boolean {
        val plan = plans.getPlan(planId) ?: return false
        val resumable = plan.status == CleanupPlanStatus.EXECUTING || plan.status == CleanupPlanStatus.CANCELLED
        if (!resumable || CleanupPlanOps.remainingUris(plan).isEmpty()) return false
        if (executor.isRunning) return false
        plans.updateStatus(planId, CleanupPlanStatus.EXECUTING)
        return executor.start(planId)
    }

    /** 任务适配器的控制口。 */
    suspend fun control(action: String, planId: String) {
        when (action) {
            "cancel" -> cancel(planId)
            "retry" -> retry(planId)
            else -> Logger.w(TAG, "unknown cleanup control action: $action")
        }
    }

    /** 静默回收当前是否可用（方案页「去开启」提示用）。 */
    suspend fun silentTrashAvailable(): Boolean = silentTrash()

    companion object {
        /** 草稿保鲜期：媒体库在这期间大概率已变，超时重新生成。 */
        const val DRAFT_TTL_MS: Long = 30L * 60 * 1000
        private const val TAG = "PoLang:CleanupPlan"
    }
}
```

（`"cancel"` / `"retry"` 直接引用 `CleanupExecuteTaskAdapter.ACTION_CANCEL` / `ACTION_RETRY` 常量，别写字面量。`Logger` 来自 `com.mamba.picme.core.common.Logger`。）

`CleanupPlanViewModel.kt`：

```kotlin
package com.mamba.picme.features.gallery.cleanup

enum class CleanupPlanEvent { BUSY, NOTHING_SELECTED, UNSUPPORTED, NOT_FOUND, NOT_DRAFT }

class CleanupPlanViewModel(
    private val planId: String,
    private val coordinator: CleanupPlanCoordinator,
    registry: UserTaskRegistry,
    coroutineScope: CoroutineScope? = null,
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val _events = Channel<CleanupPlanEvent>(Channel.BUFFERED)
    val events: Flow<CleanupPlanEvent> = _events.receiveAsFlow()

    val plan: StateFlow<CleanupPlan?> = coordinator.observePlan(planId)
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    /** 本方案对应的用户任务（任务中心同一条），用于读实时进度。 */
    val task: StateFlow<UserTask?> = registry.tasks
        .map { tasks -> tasks.firstOrNull { task -> task.id == CleanupExecuteTaskAdapter.taskIdFor(planId) } }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    val silentTrashAvailable: StateFlow<Boolean> = flow { emit(coordinator.silentTrashAvailable()) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), true)

    fun toggleMember(uri: String) = saveSelection { plan -> CleanupPlanOps.toggleMember(plan, uri) }

    fun toggleGroup(group: CleanupPlanGroup, selected: Boolean) =
        saveSelection { plan -> CleanupPlanOps.setGroupSelected(plan, group, selected) }

    fun approve() {
        scope.launch {
            val result = coordinator.approve(planId)
            if (result is CleanupApproveResult.Rejected) _events.send(result.reason.toEvent())
        }
    }

    fun discard() {
        scope.launch { coordinator.discard(planId) }
    }

    fun cancel() {
        coordinator.cancel(planId)
    }

    fun retry() {
        scope.launch { coordinator.retry(planId) }
    }

    private fun saveSelection(transform: (CleanupPlan) -> CleanupPlan) {
        scope.launch {
            val current = plan.value ?: return@launch
            coordinator.saveSelection(transform(current))
        }
    }

    private fun CleanupRejectReason.toEvent(): CleanupPlanEvent = when (this) {
        CleanupRejectReason.NOT_FOUND -> CleanupPlanEvent.NOT_FOUND
        CleanupRejectReason.NOT_DRAFT -> CleanupPlanEvent.NOT_DRAFT
        CleanupRejectReason.NOTHING_SELECTED -> CleanupPlanEvent.NOTHING_SELECTED
        CleanupRejectReason.UNSUPPORTED -> CleanupPlanEvent.UNSUPPORTED
        CleanupRejectReason.BUSY -> CleanupPlanEvent.BUSY
    }
}
```

`AppContainer`（接口 + 实现，全部 `by lazy`）：

```kotlin
    /** AI 清理方案（Agent 清理 M2） */
    val cleanupPlanRepository: CleanupPlanRepository
    val cleanupProtectionSource: CleanupProtectionSource
    /** 静默回收用的后端（带用户开关）；执行器直接调它分批。 */
    val cleanupSilentBackend: TrashBackend
    /** 系统确认用的控制器：后端关闭静默，只走「系统弹窗」一条路；界面宿主在 MainActivity 根挂 TrashAuthEffects。 */
    val cleanupConsentController: TrashSessionController
    val cleanupPlanExecutor: CleanupPlanExecutor
    val cleanupPlanCoordinator: CleanupPlanCoordinator
    fun createCleanupPlanViewModelFactory(planId: String): ViewModelProvider.Factory
```

实现要点（`AppContainerImpl`）：

```kotlin
    override val cleanupPlanRepository: CleanupPlanRepository by lazy {
        RoomCleanupPlanRepository(database.cleanupPlanDao(), ioDispatcher = Dispatchers.IO)
    }
    override val cleanupSilentBackend: TrashBackend by lazy {
        DedupTrashBackend(dedupTrashManager, silentTrashEnabled = { userPreferencesRepository.mediaManageSilentTrashFlow.first() })
    }
    override val cleanupConsentController: TrashSessionController by lazy {
        TrashSessionController(
            backend = DedupTrashBackend(dedupTrashManager, silentTrashEnabled = { false }),
            scope = userTaskScope,
            ioDispatcher = Dispatchers.IO,
        )
    }
    override val cleanupPlanExecutor: CleanupPlanExecutor by lazy {
        CleanupPlanExecutor(
            plans = cleanupPlanRepository,
            backend = cleanupSilentBackend,
            consent = cleanupConsentController,
            ioDispatcher = Dispatchers.IO,
            scope = userTaskScope,
            onTrashed = { uris -> mediaRepository.removeTrashedFromLocalCache(uris) },
            onCompleted = { plan -> chatCleanupReportPublisher.publish(plan) },
        )
    }
    override val cleanupPlanCoordinator: CleanupPlanCoordinator by lazy {
        CleanupPlanCoordinator(
            plans = cleanupPlanRepository,
            organizeRepository = organizeRepository,
            protectionSource = cleanupProtectionSource,
            executor = cleanupPlanExecutor,
            silentTrash = { cleanupSilentBackend.canSilentTrash() },
            supported = { TrashPlatform.current.supportsTrashRequest },
            ioDispatcher = Dispatchers.IO,
        )
    }
```

`mediaRepository` 在容器里的成员名以现有声明为准（`MediaRepository` 接口，`removeTrashedFromLocalCache` 是其 suspend 成员）。`chatCleanupReportPublisher` 在 Task 10 落地；本任务先给一个空实现成员 `val cleanupReportPublisher: CleanupReportPublisher`（接口见 Task 10，`object NoopCleanupReportPublisher`），Task 10 再换成聊天实现。

工厂：`CleanupPlanViewModelFactory(planId, coordinator, registry)`，照 `TaskCenterViewModelFactory`（`AppContainer.kt:345-362`）写。

- [ ] **Step 4: 跑测试** → 全过（含 Task 6 的适配器接线）。**Step 5: 提交** `feat(cleanup): 方案协调器与方案页 ViewModel`

---

## Task 8: 方案详情审批页

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanUiMapper.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanScreen.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanGroups.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanBottomBar.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanReportCard.kt`（战报 PNG + 分享）
- Modify: `androidApp/src/main/java/com/mamba/picme/navigation/Screen.kt`、`MainActivity.kt`（路由 + 根部 `TrashAuthEffects`）
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubHero.kt`（`suggestionTitleRes` 改 internal 供复用）
- Modify: 五个 `strings.xml`（附录 A 的方案页文案）
- Test: `androidApp/src/test/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanUiMapperTest.kt`

**界面规格（393dp 宽；token 与整理首页同源：卡片 `surfaceContainer` 圆角 16 内边距 16、区块间距 20、页边距 16、次级文字 `organizeSecondaryText()`）**

- 顶栏：返回 + 标题「AI 清理方案」。
- 摘要卡：标签「预计释放」13sp 次级 → 大数字 36sp Bold `primary`（`formatBytes(勾选字节)`）→ 副文「已勾选 N 项 · 移入回收站，30 天内可恢复」12sp 次级；`protectedCount > 0` 时再加一行「已自动排除 N 张受保护的照片」。静默不可用时追加提示行 + 「去开启」文字按钮（跳 `Screen.Settings`）。
- 分组列表（`LazyColumn` item = 一个分组）：分组头 = 三态勾选框 + 类目标题（复用 `suggestionTitleRes`；App 转存后缀来源名）+ 副文「M 张 · 可释放 X」+ 右侧已勾选字节（`primary`）；大文件组加「只列出来供你查看，默认不勾选」说明。成员缩略图 64×52 圆角 8，`FlowRow` 间距 6：勾选的右下角绿色对勾，keeper 左上角「保留」小标签且不可点；超过 24 张先显示 24 张 + 「展开全部 N 张」。
- 底栏按状态：DRAFT → 主按钮「批准清理 N 项 · 释放 X」（`selectedUris.isEmpty()` 或不支持或忙碌时禁用）+ 文字按钮「放弃方案」；执行中 → 进度条（等待系统确认时不定态）+ 「正在清理 · 已处理 a / b」或「请…确认」+ 「停止」；COMPLETED → 「清理完成」+「已释放 X · 移入回收站 N 项」（`failedCount > 0` 再加「N 项未能移入回收站…」）+「分享战报」+「完成」；CANCELLED 或被中断的 EXECUTING → 「已停止」/「上次清理被中断…」+「继续清理剩余项」（有剩余才显示）+「完成」。
- 「完成」/ 返回 = `popBackStack`。

- [ ] **Step 1: 写失败测试** `CleanupPlanUiMapperTest`：

```kotlin
private val now = 1L

@Test fun `草稿态给出批准栏且勾选为空时不可批准`()
@Test fun `静默不可用时草稿态显示去开启提示`()
@Test fun `执行中映射为进度栏且等待确认时进度为不定`()
@Test fun `完成后给出分享栏并带上失败数`()
@Test fun `被停止且还有剩余时可续跑，已完成不可续跑`()
@Test fun `被放弃的草稿不显示续跑并给出中性的结束栏`()
@Test fun `已批准但没启动的方案可续跑`()
@Test fun `执行中但执行器没在跑视为被中断可续跑`()
```

被测函数：
```kotlin
/** 方案页底栏形态（纯数据，界面只负责渲染）。 */
sealed interface CleanupPlanBottomBar {
    data class Approve(val selectedCount: Int, val reclaimBytes: Long, val enabled: Boolean) : CleanupPlanBottomBar
    data class Running(val progressText: String?, val indeterminate: Boolean) : CleanupPlanBottomBar
    data class Done(val freedBytes: Long, val trashedCount: Int, val failedCount: Int) : CleanupPlanBottomBar
    data class Stopped(
        val trashedCount: Int,
        val interrupted: Boolean,
        val canRetry: Boolean,
        /** 被放弃的草稿（从未批准）：什么都没跑过，只给中性的「方案已结束」+ 完成。 */
        val discarded: Boolean = false,
    ) : CleanupPlanBottomBar
}

data class CleanupPlanUiState(
    val status: CleanupPlanStatus,
    val selectedCount: Int,
    val reclaimBytes: Long,
    val protectedCount: Int,
    /** 草稿态且静默回收不可用：显示「去开启」提示。 */
    val showSilentHint: Boolean,
    val bottomBar: CleanupPlanBottomBar,
)

/**
 * 方案 → 界面状态（纯函数）。执行态读的是任务中心同一条任务（[task]）：
 * 方案 EXECUTING 而任务不在 RUNNING = 上次执行被进程终止打断（可续跑）。
 */
object CleanupPlanUiMapper {

    fun map(
        plan: CleanupPlan,
        task: UserTask?,
        silentAvailable: Boolean,
        supported: Boolean,
        partialFailures: Int = 0,
    ): CleanupPlanUiState {
        val running = plan.status == CleanupPlanStatus.EXECUTING && task?.status == UserTaskStatus.RUNNING
        val interrupted = plan.status == CleanupPlanStatus.EXECUTING && !running
        // 续跑只认批准凭据：被放弃的草稿也是 CANCELLED，但没人批准过它，永不显示「继续清理」
        val stopped = plan.status == CleanupPlanStatus.CANCELLED
        val canRetry = (interrupted || stopped) &&
            CleanupPlanOps.isResumable(plan) &&
            CleanupPlanOps.remainingUris(plan).isNotEmpty()
        val bottomBar = when {
            plan.status == CleanupPlanStatus.DRAFT -> CleanupPlanBottomBar.Approve(
                selectedCount = plan.selectedUris.size,
                reclaimBytes = plan.totalReclaimBytes,
                enabled = plan.selectedUris.isNotEmpty() && supported,
            )
            running -> CleanupPlanBottomBar.Running(
                progressText = task?.progressText,
                indeterminate = task?.progress == null,
            )
            plan.status == CleanupPlanStatus.COMPLETED -> CleanupPlanBottomBar.Done(
                freedBytes = plan.freedBytes,
                trashedCount = plan.executedUris.size,
                failedCount = partialFailures,
            )
            else -> CleanupPlanBottomBar.Stopped(
                trashedCount = plan.executedUris.size,
                interrupted = interrupted,
                canRetry = canRetry,
                discarded = stopped && !CleanupPlanOps.isResumable(plan),
            )
        }
        return CleanupPlanUiState(
            status = plan.status,
            selectedCount = plan.selectedUris.size,
            reclaimBytes = plan.totalReclaimBytes,
            protectedCount = plan.protectedCount,
            showSilentHint = plan.status == CleanupPlanStatus.DRAFT && !silentAvailable,
            bottomBar = bottomBar,
        )
    }
}
```

测试里 `map(plan, task = null, silentAvailable = …, supported = …)`；手搭 `APPROVED` / `EXECUTING` / `CANCELLED` 方案时记得给 `approvedAt`（修复轮 R6 的批准凭据，续跑只认它）；`task` 用 `UserTask(...)` 直接构造（照 `OrganizeHubProjectionsTest.task(...)` 帮助函数）。「带失败数」用例给 `partialFailures = 1`（界面层从任务的 `errorDetail` 解析，见 Step 4）。

- [ ] **Step 2: 确认失败** → **Step 3: 实现 `CleanupPlanUiMapper.kt`**（纯函数；`progress == null || progress.planId != plan.id` 表示执行器没在跑本方案）

- [ ] **Step 4: 实现 Compose 界面**（每个 `@Composable` ≤ 80 行，超了就拆）

```kotlin
/** 事件 → 文案（在组合作用域里先解析好，collect 里只查表）。 */
internal data class CleanupPlanMessages(
    val busy: String,
    val nothingSelected: String,
    val unsupported: String,
    val notFound: String,
    val notDraft: String,
) {
    fun text(event: CleanupPlanEvent): String = when (event) {
        CleanupPlanEvent.BUSY -> busy
        CleanupPlanEvent.NOTHING_SELECTED -> nothingSelected
        CleanupPlanEvent.UNSUPPORTED -> unsupported
        CleanupPlanEvent.NOT_FOUND -> notFound
        CleanupPlanEvent.NOT_DRAFT -> notDraft
    }
}

/** 任务的 errorDetail 存的是「未能删除数」（见 CleanupExecuteTaskAdapter）。 */
internal fun UserTask?.partialFailureCount(): Int =
    this?.takeIf { task -> task.errorCode == UserTaskErrorCode.PARTIAL_FAILURES }
        ?.errorDetail
        ?.toIntOrNull()
        ?: 0

@Composable
fun CleanupPlanRoute(
    planId: String,
    viewModel: CleanupPlanViewModel,
    onNavigateBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val plan by viewModel.plan.collectAsState()
    val task by viewModel.task.collectAsState()
    val silentAvailable by viewModel.silentTrashAvailable.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val messages = CleanupPlanMessages(
        busy = stringResource(R.string.cleanup_plan_busy),
        nothingSelected = stringResource(R.string.cleanup_plan_nothing_selected),
        unsupported = stringResource(R.string.org_trash_unsupported),
        notFound = stringResource(R.string.cleanup_plan_not_found),
        notDraft = stringResource(R.string.cleanup_plan_not_found),
    )
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event -> snackbarHostState.showSnackbar(messages.text(event)) }
    }
    val current = plan
    if (current == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    val uiState = remember(current, task, silentAvailable) {
        CleanupPlanUiMapper.map(
            plan = current,
            task = task,
            silentAvailable = silentAvailable,
            supported = true,
            partialFailures = task.partialFailureCount(),
        )
    }
    CleanupPlanScreen(
        plan = current,
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onToggleMember = viewModel::toggleMember,
        onToggleGroup = { group, selected -> viewModel.toggleGroup(group, selected) },
        onApprove = viewModel::approve,
        onDiscard = viewModel::discard,
        onCancel = viewModel::cancel,
        onRetry = viewModel::retry,
        onOpenSettings = onOpenSettings,
        onNavigateBack = onNavigateBack,
    )
}
```

`CleanupPlanScreen(plan, uiState, snackbarHostState, …回调)` = `Scaffold(topBar = CleanupPlanTopBar(onNavigateBack), snackbarHost = …, bottomBar = { CleanupPlanBottomBar(uiState.bottomBar, …) }) { padding -> LazyColumn { item { CleanupPlanSummaryCard(uiState, onOpenSettings) }; items(plan.groups) { CleanupPlanGroupSection(group, selected = plan.selectedUris, onToggleMember, onToggleGroup) } } }`。`supported` 在 Android 上恒为 `TrashPlatform.current.supportsTrashRequest`（入口本身在未支持设备上不显示），界面层直接传 `true`。

执行中的进度数据直接来自 `task`（`UserTask.progress` / `progressText`，任务中心同一条），不要在界面另订阅执行器。`CleanupPlanMessages` / `partialFailureCount` / `CleanupPlanRoute` 放 `CleanupPlanScreen.kt`；`CleanupPlanScreen` / `CleanupPlanSummaryCard` / `CleanupPlanTopBar` 同文件；分组头与缩略图在 `CleanupPlanGroups.kt`；底栏四个形态在 `CleanupPlanBottomBar.kt`。

方案行不存在（`viewModel.plan` 发射 `null`）时不要无限转圈：只有「首个发射之前」显示加载圈；发射 `null` 之后显示居中的次级文字 `cleanup_plan_not_found`，顶栏返回键照常可用。`StateFlow<CleanupPlan?>` 的初值就是 `null`，所以「是否已发射」要显式记（例如 ViewModel 暴露 `val loaded: StateFlow<Boolean>` = `plan.map { true }`，初值 false）。「批准清理」防双击：首次点击后本地记 `approveRequested`，忽略后续点击并禁用按钮（第二次 `approve()` 会被协调器以 NOT_DRAFT 拒绝，弹出的提示会盖在正在执行的清理上）。

`Screen.kt` 追加：

```kotlin
    /** AI 清理方案详情审批页（Agent 清理 M2）。 */
    data object CleanupPlan : Screen("cleanup_plan/{planId}") {
        fun createRoute(planId: String): String = "cleanup_plan/$planId"
    }
```

`MainActivity.kt`（`composable(Screen.OrganizeCategories.route) { … }` 之后）：

```kotlin
            composable(Screen.CleanupPlan.route) { entry ->
                val planId = entry.arguments?.getString("planId").orEmpty()
                if (planId.isNotEmpty()) {
                    CleanupPlanRoute(
                        viewModel = viewModel(factory = app.container.createCleanupPlanViewModelFactory(planId)),
                        onNavigateBack = { navController.popBackStack() },
                        onOpenSettings = { navController.navigate(Screen.Settings.route, navOptions { launchSingleTop = true }) },
                    )
                }
            }
```

系统确认宿主（`SilentTrashGuidanceDialog` 挂载处 `MainActivity.kt:221` 旁）——用只负责拉起弹窗的 `TrashConsentLauncher`（R5 修复新增，`features/gallery/components/TrashConsentLauncher.kt`），**不要用 `TrashAuthEffects`**：后者会抢着消费 `errorEvent`，可能让后台执行器永远等不到系统确认的结局：

```kotlin
            // AI 清理的系统回收站确认（Agent 清理 M2）：只负责拉起弹窗，结局由后台执行器消费并结算
            TrashConsentLauncher(controller = app.container.cleanupConsentController)
```

`DedupHubHero.kt`：`private fun suggestionTitleRes` → `internal fun cleanupCategoryLabelRes(kind: CleanupSuggestionKind): Int`（改名并 internal，文件内调用点同步）。

`CleanupPlanReportCard.kt`：照 `features/gallery/swipe/CleanupReportCard.kt` 的画法（Canvas 1080×1350、`cacheDir/share`、`FileProvider` authority `${applicationId}.ota.provider`）新增 `object CleanupPlanReportCard { fun render(context, freedBytes: Long, trashedCount: Int, dateMs: Long = System.currentTimeMillis()): File; fun share(context, file) }`——版面：标题 `cleanup_report_title`、「已释放」标签 + 大数字、`org_cleaned_meta`（N items moved to Trash）一行、底部 `report_app_caption`。

- [ ] **Step 5: 编译 + 跑测试**：`./gradlew :androidApp:compileDebugKotlin --console=plain`、`--tests "com.mamba.picme.features.gallery.cleanup.*"`；detekt 条数不增。
- [ ] **Step 6: 提交** `feat(cleanup): 方案详情审批页`

---


## Task 9: 整理首页接入（主按钮、方案详情入口、开关）

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/repository/UserSettingsRepository.kt`、`data/preferences/UserPreferencesRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubRouting.kt`、`DedupHomeHub.kt`、`DedupHubHero.kt`、`DedupHomeScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeHomeRoute.kt`、`features/main/MainPagerHost.kt`、`MainActivity.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/SettingsViewModel.kt`、`SettingsScreen.kt`（开发者开关）
- Modify: 五个 `strings.xml`
- Test: `androidApp/src/test/java/com/mamba/picme/features/gallery/dedup/DedupHubRoutingTest.kt`（改）、`DedupViewModelTest.kt`（补两条）

- [ ] **Step 1: 写失败测试**

`DedupHubRoutingTest`：新增两条（`suggestionRowOpener`：入口开启 → 每一行把自己的类目交给方案出口、不碰旧出口；入口关闭 → 旧出口、不开方案）；原三条逐类去向用例照旧。另补：`CleanupPlanTest`（单类构建只含该类目、成员预算只花在该类目上）、`CleanupPlanCodecTest`（范围键在 payload 里；没有该键的旧行 = 整份方案）、`CleanupPlanCoordinatorTest`（`openPlan` 只复用同一范围的草稿）。

`DedupViewModelTest` 补：`aiCleanupEnabled 默认跟随开关且平台不支持时恒 false`（注入 `TrashPlatform` 的判定改成构造参数 `aiCleanupSupported: () -> Boolean = { TrashPlatform.current.supportsTrashRequest }` 以便测试）；`currentUserKeptUris 只取 Results 态里 userOverride 组的 keepUri`。

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

开关（`UserSettingsRepository` 接口里给默认实现，免改既有 fake；`UserPreferencesRepository` 覆写）：

```kotlin
    /** 整理首页「让 AI 整理」入口（Agent 清理 M2 回滚闸，默认开）。 */
    val organizeAiCleanupEnabledFlow: Flow<Boolean> get() = flowOf(true)
    suspend fun updateOrganizeAiCleanupEnabled(enabled: Boolean) = Unit
```

```kotlin
        val ORGANIZE_AI_CLEANUP_ENABLED = booleanPreferencesKey("organize_ai_cleanup_enabled")
```

```kotlin
    override val organizeAiCleanupEnabledFlow: Flow<Boolean> = context.dataStore.data
        .catch { exception -> if (exception is IOException) emit(emptyPreferences()) else throw exception }
        .map { preferences -> preferences[PreferencesKeys.ORGANIZE_AI_CLEANUP_ENABLED] ?: true }

    override suspend fun updateOrganizeAiCleanupEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences -> preferences[PreferencesKeys.ORGANIZE_AI_CLEANUP_ENABLED] = enabled }
    }
```

`DedupViewModel`：

```kotlin
    /** 「让 AI 整理」入口是否显示：开关开 ∪ 设备支持系统回收站（API 30+）。 */
    val aiCleanupEnabled: StateFlow<Boolean> = settingsRepository.organizeAiCleanupEnabledFlow
        .map { enabled -> enabled && aiCleanupSupported() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), false)

    /** 去重结果页里用户手动改过的保留项（`DedupGroup.userOverride`）；生成方案时并进保护信号。 */
    fun currentUserKeptUris(): Set<String> = (_uiState.value as? DedupUiState.Results)
        ?.groups
        .orEmpty()
        .filter { group -> group.userOverride }
        .mapTo(mutableSetOf()) { group -> group.keepUri }
```

`DedupHubRouting.suggestionRowOpener(aiEntryEnabled, onOpenTarget, onOpenPlan)`（新增纯函数）：AI 清理入口开启时，点哪条清理建议行就把**该行的类目**交给 `onOpenPlan(kind)`；入口关闭时走 `suggestionTargetOpener` 的 v3 逐类去向。`onOpenPlan` 的类型改为 `(CleanupSuggestionKind?) -> Unit`：类目 null = 整份方案（主按钮 / 区块头「方案详情 ›」），非 null = 只含这一类的方案。

> 2026-11-29 真机验收后的用户决定（覆盖本节初稿，也覆盖首页 spec §8「行点击改进方案详情」的两种读法）：**点哪行就进只含那一类的方案页，批准也只清理这一类。** 初稿把入口开启时的行点击做成「一律进整份方案页」（点「完全重复」却看到全部类目），被用户否掉；中途曾考虑回退到 v3 旧去向，用户明确要的是「单类方案页」。
 实现：`CleanupPlan.scopeCategory`（存 payloadJson，表结构不变）+ `CleanupPlanBuilder.build(category)` 先按类目过滤再吃成员预算 + `CleanupPlanCoordinator.openPlan(userKeptUris, category)` 只复用同一范围的草稿（整份与单类互不顶替，库里是另一范围的草稿就重新生成并作废它）；方案页标题在单类方案下显示类目名。

`DedupHubContent` 追加三个参数（带默认值，避免测试/预览调用点全改）：`aiCleanupEnabled: Boolean = false`、`onStartAiCleanup: () -> Unit = {}`、`onOpenPlan: () -> Unit = {}`；传给 `OrganizeHubHero(suggestions, showAiButton = aiCleanupEnabled && suggestions.totalBytes > 0L, onStartAiCleanup)`、`CleanupSuggestionsSection(suggestions, onOpenTarget = openTarget, showPlanLink = aiCleanupEnabled, onOpenPlan = onOpenPlan)`，`openTarget` 的 `remember` 键补 `onOpenPlan`、`aiCleanupEnabled`。

`DedupHubHero.kt`：

```kotlin
/** Hero 主按钮「让 AI 整理」（M2 接线，spec §5.2）：通栏 44dp 圆角 22 primary；无可清理内容不渲染。 */
@Composable
private fun OrganizeHubAiButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .height(44.dp),
        shape = RoundedCornerShape(22.dp),
    ) {
        Text(
            text = stringResource(R.string.org_ai_cleanup_cta),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onPrimary,
        )
    }
}
```

`OrganizeHubHero` 签名改 `OrganizeHubHero(suggestions: CleanupSuggestions, showAiButton: Boolean = false, onStartAiCleanup: () -> Unit = {})`，在内容 `Row` 之后调用 `if (showAiButton) OrganizeHubAiButton(onStartAiCleanup)`（Hero 文件 `OrganizeHubHero` 函数加几行后仍须 ≤ 80 行，超了把右侧拼贴那段的封面计算抽成私有函数）。文件头注释里「主按钮随 M2 接线，本批不渲染」一句改成「主按钮见 [OrganizeHubAiButton]」。

`CleanupSuggestionsSection` 追加 `showPlanLink: Boolean = false, onOpenPlan: () -> Unit = {}`：

```kotlin
        OrganizeHubSectionHeader(
            title = stringResource(R.string.org_suggest_title),
            actionLabel = if (showPlanLink) stringResource(R.string.org_plan_details) else null,
            onAction = if (showPlanLink) onOpenPlan else null,
        )
```

`DedupHomeRoute` → `OrganizeHomeRoute` → `MainPagerHost` 三层各加同名参数 `aiCleanupEnabled: Boolean = false`、`onStartAiCleanup: () -> Unit = {}`、`onOpenPlan: () -> Unit = {}` 逐层透传（`DedupHomeRoute` 内把 `aiCleanupEnabled` 透传给 `DedupHubContent`）。

`MainActivity`（`MainPagerHost(...)` 调用处 `:384-425`）：

```kotlin
    // AI 清理（Agent 清理 M2）：首页主按钮与「方案详情」同一入口——复用 30 分钟内的草稿，否则按当前快照生成
    val openCleanupPlan: () -> Unit = {
        lifecycleScope.launch {
            val plan = app.container.cleanupPlanCoordinator.openPlan(dedupViewModel.currentUserKeptUris())
            navController.navigate(Screen.CleanupPlan.createRoute(plan.id), navOptions { launchSingleTop = true })
        }
    }
    val aiCleanupEnabled by dedupViewModel.aiCleanupEnabled.collectAsState()
```

`MainPagerHost(... aiCleanupEnabled = aiCleanupEnabled, onStartAiCleanup = openCleanupPlan, onOpenPlan = openCleanupPlan …)`。

点击反馈（`openPlan()` 要读全量媒体行，大库 1–3 s，不能让按钮看起来没反应）：`MainActivity` 用 `var cleanupPlanOpening by remember { mutableStateOf(false) }` 在点击处理器里**同步**置 true，再 `lifecycleScope.launch`，`finally` 里复位；同三层透传 `aiCleanupOpening: Boolean = false`。`OrganizeHubAiButton` 在 opening 时显示 16 dp 的 `CircularProgressIndicator`（`onPrimary` 色）并忽略点击，「方案详情 ›」同样忽略；`openPlan()` 抛异常时记 `Logger.e`（tag `PoLang:CleanupPlan`）并用 Snackbar 提示 `org_ai_cleanup_failed`（附录 A），不让异常漏进 `lifecycleScope`。

去重保留项镜像（保护信号，给拿不到 `DedupViewModel` 的无界面调用方——对话路径的 `prepare_cleanup_plan`）：`AppContainer` 加 `val dedupUserKeptUris: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet())`（KDoc：去重结果里用户改过的保留项的进程内镜像；去重结果本身不落库，随进程消失）；`DedupViewModel` 加构造参数 `userKeptUrisSink: (Set<String>) -> Unit = {}`，`init` 里 `_uiState.map { state -> state.userKeptUris() }.distinctUntilChanged().onEach { kept -> userKeptUrisSink(kept) }.launchIn(scope)`（推导抽成一个私有函数，与 `currentUserKeptUris()` 共用）；`createDedupViewModelFactory` 传 `userKeptUrisSink = { kept -> dedupUserKeptUris.value = kept }`。`DedupViewModelTest` 补：`去重结果里的用户保留项变化时推给 sink`。

开发者开关（照 `cloudAgentEnabled` 的三处先例）：`SettingsViewModel` 加 `val organizeAiCleanupEnabled: StateFlow<Boolean>`（`stateIn(viewModelScope, WhileSubscribed(5000), true)`）与 `fun setOrganizeAiCleanupEnabled(enabled: Boolean)`；`SettingsScreen` 在云端 Agent 开关那一行后面加一个 `DebugOptionRow`（图标复用整理页图标，`iconBlockColor = AppColors.vibrantGreen`——以 `AppColors` 里实际存在的成员名为准）。

- [ ] **Step 4: 跑测试**：`--tests "com.mamba.picme.features.gallery.dedup.*"`、`--tests "com.mamba.picme.features.settings.*"`；编译；detekt 条数不增。
- [ ] **Step 5: 提交** `feat(organize): 整理首页接入 AI 清理主按钮与方案详情入口`

---

## Task 10: 回联战报卡（聊天）

**目标**：方案执行完成后，向当前聊天会话插入一张原生战报卡（释放量 + 各类目处理数，可分享、可进方案页）。会话已删则静默，只留任务中心历史。

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/MessagePart.kt`、`ChatListFlattener.kt`、`ChatMessageProjection.kt`
- Modify: `shared/src/commonTest/.../domain/chat/MessagePartsCodecTest.kt`、`ChatListFlattenerTest.kt`（各补一条）
- Create: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupReportPublisher.kt`（接口）
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/ChatCleanupReportPublisher.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/components/CleanupReportPartBlock.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt`、`MainActivity.kt`（`onOpenCleanupPlan` 透传）、`di/AppContainer.kt`
- Modify: 五个 `strings.xml`
- Test: `androidApp/src/test/java/com/mamba/picme/data/local/cleanup/ChatCleanupReportPublisherTest.kt`

- [ ] **Step 1: 写失败测试**

shared：`MessagePartsCodecTest` 补 `cleanup report part round trips with category counts`；`ChatListFlattenerTest` 补 `cleanup report part flattens to its own content type`（`TYPE_CLEANUP_REPORT`）。

`ChatCleanupReportPublisherTest`（Robolectric in-memory Room）：
1. `发布到当前会话并按类目计数`（会话存在 → `chatMessageDao` 多一条 agent 消息，`parts[0]` 是 `MessagePart.CleanupReport`，`byCategory` 与方案的 executedUris 所在分组一致）
2. `当前会话不存在时静默跳过`
3. `发布后会话 updatedAt 被刷新`

- [ ] **Step 2: 确认失败** → **Step 3: 实现**

shared `MessagePart.kt`（放在 `OpenUiCard` 之后）：

```kotlin
    /**
     * AI 清理战报（Agent 清理 spec §9 回联卡）：`CLEANUP_EXECUTE` 任务终态后由端侧生成插入，
     * 数据同源 `CleanupPlan`（数字由引擎算，不经 LLM）。`byCategory` 键 = `CleanupCategory.name`。
     */
    @Serializable
    @SerialName("data_cleanup_report")
    data class CleanupReport(
        override val partId: String,
        val planId: String,
        val freedBytes: Long,
        val trashedCount: Int,
        val selectedCount: Int,
        val byCategory: Map<String, Int> = emptyMap(),
        val completedAt: Long,
    ) : MessagePart {
        override val category: PartCategory get() = PartCategory.DATA
    }
```

`ChatListFlattener.kt`：`is MessagePart.CleanupReport -> ChatListItem.TYPE_CLEANUP_REPORT` + 常量 `const val TYPE_CLEANUP_REPORT = "cleanup_report"`（带一行 KDoc）。`ChatMessageProjection.kt`：`is MessagePart.CleanupReport -> ChatRowProjection(CleanupReportPartType, "", null)`——在 companion 里加 `const val CleanupReportPartType = "data_cleanup_report"`，照 `OpenUiContract.PART_TYPE` 的写法。

`CleanupReportPublisher.kt`：

```kotlin
package com.mamba.picme.domain.cleanup

/** 方案执行完成后的回联口（实现 = 向当前聊天会话插战报卡）。 */
fun interface CleanupReportPublisher {
    suspend fun publish(plan: CleanupPlan)
}
```

`ChatCleanupReportPublisher.kt`：

```kotlin
class ChatCleanupReportPublisher(
    private val chatMessageDao: ChatMessageDao,
    private val chatSessionDao: ChatSessionDao,
    private val settingsRepository: UserSettingsRepository,
) : CleanupReportPublisher {

    override suspend fun publish(plan: CleanupPlan) {
        val sessionId = settingsRepository.chatCurrentSessionIdFlow.first()
        // 会话已删：静默，只留任务中心历史（spec §13 开放问题的倾向裁定）
        if (chatSessionDao.getSession(sessionId) == null) return
        chatSessionDao.touchSession(sessionId)
        chatMessageDao.insertPartsMessage(
            sessionId = sessionId,
            role = ModelInputRole.ASSISTANT,
            parts = listOf(plan.toReportPart()),
            modelUsed = MODEL_USED,
        )
    }

    companion object {
        const val MODEL_USED = "cleanup_plan"

        /** 只在 COMPLETED 时回联（被停止的方案由方案页与任务中心承接）。 */
        suspend fun CleanupReportPublisher.publishIfCompleted(plan: CleanupPlan) {
            if (plan.status == CleanupPlanStatus.COMPLETED) publish(plan)
        }
    }
}

internal fun CleanupPlan.toReportPart(): MessagePart.CleanupReport {
    val executed = executedUris.toSet()
    val byCategory = groups
        .mapNotNull { group ->
            val count = group.members.count { member -> member.uri in executed }
            if (count == 0) null else group.category.name to count
        }
        .toMap()
    return MessagePart.CleanupReport(
        partId = "p0",
        planId = id,
        freedBytes = freedBytes,
        trashedCount = executedUris.size,
        selectedCount = selectedUris.size,
        byCategory = byCategory,
        completedAt = completedAt ?: createdAt,
    )
}
```

执行器 `onCompleted` 处（Task 7 的容器装配）调用 `{ plan -> chatCleanupReportPublisher.publishIfCompleted(plan) }`。

Android 渲染：`CleanupReportPartBlock.kt`（`features/chat/components/`，照同目录 `ReasoningPartBlock.kt` 的卡片写法）——卡片 `surfaceContainer` 圆角 16 内边距 16：标题 `cleanup_report_title`（titleMedium SemiBold）→ 大数字 `formatBytes(freedBytes)`（28sp Bold `primary`）→ `org_cleaned_meta`（N items moved to Trash，用 `pluralStringResource` 的既有 plurals 如果 `org_cleaned_meta` 本身是 string 就直接格式化）→ 各类目一行（`cleanupCategoryLabelRes` + `× count`）→ 动作行：「查看方案」（文字按钮，`onOpenPlan(planId)`）+「分享战报」（`swipe_share_report`，`CleanupPlanReportCard.render/share`）。

`ChatScreen.kt`：参数追加 `onOpenCleanupPlan: (String) -> Unit = {}`；`when (item.contentType)` 加分支

```kotlin
                                ChatListItem.TYPE_CLEANUP_REPORT -> {
                                    val part = item.part as? MessagePart.CleanupReport ?: return@itemsIndexed
                                    CleanupReportPartBlock(
                                        part = part,
                                        onOpenPlan = onOpenCleanupPlan,
                                    )
                                }
```

`ChatScreen(...)` 的调用处在 `features/main/MainPagerHost.kt`（`MAIN_PAGE_CHAT -> ChatScreen(…)`，不是 MainActivity；那里有 `navController`）：直接在该调用处传 `onOpenCleanupPlan = { planId -> navController.navigate(Screen.CleanupPlan.createRoute(planId), navOptions { launchSingleTop = true }) }`，不需要再往 MainActivity / MainPagerHost 加参数。新增 `MessagePart` 子类型会打破全部穷尽 `when`：除上面两处 shared 站点外，还有 `ChatViewModel.toUiModel()`（`features/chat/ChatViewModel.kt`，映射到 `ChatMessageType.TEXT`，与其它 DATA part 同例）以及编译器报出的其它站点；`MessagePartsCodecTest` 的分类法锁（`sealed descriptor locks the 13-value terminal taxonomy`）改成 14 并加入 `data_cleanup_report`。`SourceChipsRow.kt:51,57` 若有按 part 类型的穷尽分支，按「DATA 类非来源 part」处理。

- [ ] **Step 4: 跑测试**：`./gradlew :shared:jvmTest --console=plain`；`--tests "com.mamba.picme.data.local.cleanup.*"`、`--tests "com.mamba.picme.features.chat.*"`；编译。
- [ ] **Step 5: 提交** `feat(chat): AI 清理回联战报卡 data_cleanup_report`

---

## Task 11: 文档与 Ardot 同步

**Files（全部改）:**
- `docs/08-UI-SPECS/screens/organize.yaml`：§2 hub 的 `ai_cleanup_button` 从「M2 接线后才渲染」改为实际规格（文案键、显示条件 `开关开 && totalBytes > 0 && API 30+`、点击 = `openPlan`）；`suggestions.header` 加 `action`「方案详情 ›」；`row` 点击去向：AI 清理入口开启时**进只含该行类目的方案页**（批准也只清理这一类；`cleanup_plan_page` 一节相应写明单类方案的标题与范围），入口关闭时保持 v3 逐类去向（见 Task 9 的用户决定）；`recent` 的 kinds 加 `CLEANUP_EXECUTE`（副文「释放 X」）；**新增一节 `cleanup_plan_page`**（路由、结构、五态：DRAFT / EXECUTING / WAITING_CONSENT / COMPLETED / STOPPED，token 与操作）；parity 台账行。
- `androidApp/src/main/java/com/mamba/picme/features/gallery/AGENTS.md` §2.4：新增「AI 清理闭环（M2 页面路径）」小节——文件清单、数据流（`CleanupCandidateGrouper` → `CleanupPlanBuilder` → Room → `CleanupPlanExecutor` → `TrashBackend`/`TrashSessionController` → `CLEANUP_EXECUTE` → 战报卡）、保护信号三条、执行两形态、红线（批准前零写、keeper 永不入选、已回收不回滚）。
- `androidApp/AGENTS.md`：路由表加 `CleanupPlan`；任务节加 `CLEANUP_EXECUTE` 与 `CleanupExecuteTaskAdapter`；Room 版本 29 → 30（`cleanup_plan` 表，含 `approvedAt` 批准凭据列）；把 M2 相关的「规划中 / 待接线」表述改成已落地（页面路径 + 对话路径）。
- `shared/AGENTS.md`：`UserTaskKind` / `UserTaskDestination` 值列表与 `actionsFor(kind, status)` 一句；`MessagePart` 子类型表加 `data_cleanup_report`、`data_cleanup_plan`；`intent/` 行「11 意图闭集」改 12（加 `CLEANUP_PHOTOS`）；`inference/remote/tool` 行记三个清理 `@Tool` 与 `CLEANUP_DISPATCH_TIMEOUT_MS`。
- 对话路径文档（与《2026-11-29-cleanup-chat-path》同批）：`docs/04-AGENT-CAPABILITIES/CAPABILITY_REGISTRY.md`（§1 总表与 §1.1 CHAT 行加 `ChatCleanupCapability`，新增一节：三条命令、构造注入、`ChatCleanupTools` 执行面、批准红线）；`docs/04-AGENT-CAPABILITIES/COMMAND_REFERENCE.md` 加 `prepare_cleanup_plan` / `execute_cleanup_plan` / `get_storage_story`；`docs/02-ARCHITECTURE/ADR/ADR-015-intent-routing-contract.md`（L25、L33「11 意图闭集」→ 12，加一句 `CLEANUP_PHOTOS`）；`docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md` §2 总表与 §4.x 加「AI 清理方案摘要卡（data_cleanup_plan）」。
- `PRODUCT.md` §6.6：任务线表格里「用户任务 M2 收编」行改成已落地 `DEDUP_SCAN` + `CLEANUP_EXECUTE`（2026-11-29）；§2.1 能力表整理中心一句补「AI 整理：方案 → 审批 → 执行 → 回联（页面路径）」。
- `docs/01-PRODUCT/FEATURES.md`：整理中心一节加「AI 清理」用户流程一段（两个入口：整理首页主按钮 / 对助手说一句话；批准只发生在方案页）。
- `docs/08-UI-SPECS/screens/task-center.yaml`：kind → 图标 / 标题映射加 `CLEANUP_EXECUTE`。
- `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`：§2 汇总表加一行 + §4.x 新增「AI 清理战报卡（data_cleanup_report）」（协议 JSONC、UI 状态、渲染组件、parts 字段表，照工程师任务卡那节的版式）。
- `docs/01-PRODUCT/IOS_TASK_STATUS.md`：新增 parity 条目——整理首页「让 AI 整理」+ 方案页 + `CLEANUP_EXECUTE` + `data_cleanup_report` / `data_cleanup_plan` 卡 + 对话路径三工具与 `CLEANUP_PHOTOS` 意图（iOS 均未做；iOS `ChatToolManifest` 不含这三个工具）；并记一条产品待决：云端 Agent 会话没有清理设备工具（云端至今只读）；并记 `UserTaskCardView.swift` 的二元三目在 iOS 上把非 TAG 的 kind 都显示成「Model download」（存量问题）。
- `docs/superpowers/specs/2026-11-28-organize-home-redesign-design.md`（头部状态、§8、§10 P2）与 `docs/superpowers/specs/2026-11-22-agent-cleanup-design.md`（§12 M2）：状态改成「页面路径 + 对话路径已落地（2026-11-29）；§15 D5 无快照冷启动见该计划末尾的处置」。逐条核对，不要留「M2 前不显示」这类与代码矛盾的表述；只改状态与事实，不改设计决定。

- [ ] **Step 1: 文档**：按上面清单逐个文件改；跑 `python3 scripts/check_doc_sync.py`（exit 0）。
- [ ] **Step 2: Ardot**（按 `ardot-design-ops` skill；**单会话串行**，操作前确认没有别的会话在动同一个文件；记忆里的坑见 `/tmp/cleanup-m2/ardot-notes.md`）
  1. `organize/hub`（`567:77`）与 `organize/hub_full`（`566:348`）：在 Hero 卡内 Row 下方加主按钮（通栏、高 44、圆角 22、fill `scheme/primary`、文字 16 SemiBold `scheme/onPrimary`），文案 **英文默认** `Let AI tidy up`，绑 `UI Language` 变量（三模式 English / 中文「让 AI 整理」/ 繁體「讓 AI 整理」；变量 id 用 `apply_variables` merge 模式建，绑定写变量 id 不是变量名）。清理建议区块头右侧加「Plan details ›」动作文字（`primary` 13）。`hub_full` 的内容高度相应增加，注意底栏避让。
  2. 新建帧 `organize/cleanup_plan`（393×852，EN 默认 + 语言变量）：顶栏「AI cleanup plan」+ 摘要卡（Estimated space / 大数字 / `N selected · moved to Trash, restorable for 30 days` / 保护提示行 / 静默提示 + `Turn on`）+ 两组分组（每组：勾选框 + 标题 + 副文 + 已选字节；三张 64×52 缩略图，其中一张带 `Keep` 角标）+ 底部主按钮 `Clean up N items · Free X` + `Discard plan`。再建一帧 `organize/cleanup_plan_done`（「Cleanup complete」+ 已释放 + 移入回收站 + `Share report` / `Done`）。
  3. health-check（带 `--ignore-file docs/08-UI-SPECS/screens/refs/ardot/health-ignore.txt`）对这两页归零；新页帧若被报 dup（与 hub 的缩略图行重复）按「≥2 次复用即组件化」评估，本批先登记豁免并写明原因。
  4. 快照入库：`export-ardot-snapshot.py` 对从未渲染过的新帧会漏图（返回 pending）——导出后 `ls docs/08-UI-SPECS/screens/refs/ardot/` 核对 `cleanup-plan.png`、`cleanup-plan-done.png` 与更新后的 `organize-hub.png`、`organize-hub_full.png` 都在；缺的用单帧 `export_nodes`（带 taskId 轮询到出路径）手工拷成语义名，并按「只并入本任务变更」的方式合并 `manifest.json` / `structure.json`（重算 `structureSha256`，方法先在 HEAD 版本上复现出已记录的 sha 再用）。
  5. 语言台账：`docs/08-UI-SPECS/screens/lang/organize.csv` 与 `lang/ledger.json` 补新变量。
- [ ] **Step 3: 提交** `docs(cleanup): AI 整理闭环文档同步 + Ardot 帧`

---

## Task 12: 全量门禁、整体评审与真机验证

- [ ] **Step 1: 全量门禁**
  - `./gradlew :androidApp:compileDebugKotlin --console=plain`
  - `./gradlew :androidApp:testDebugUnitTest --console=plain`（全量，0 失败）
  - `./gradlew :shared:jvmTest --console=plain`、`./gradlew -p server test --console=plain`（server 编译 shared 的枚举变更）
  - `./gradlew :shared:compileKotlinIosArm64 --console=plain`（jvmTest 绿 ≠ Kotlin/Native 绿；shared 新增了意图、命令、part 子类型）
  - detekt 条数不增（基线 = 分支起点 `a3ad6db66` 的条数；先在起点跑一次记下来）+ `python3 scripts/check_detekt_baseline.py main` exit 0
  - 五语键集一致（每个 `strings.xml` 的 `name` 集合相同、无重复）+ `python3 scripts/check_doc_sync.py` exit 0 + `./scripts/check-skill-sync.sh` 无漂移
  - `./gradlew :androidApp:assembleDebug --console=plain`（产物给真机）
- [ ] **Step 2: 整体评审**（fresh 子代理，给整条分支 diff）：删除路径逐行核（批准前零写、keeper、保护信号、`queryExisting` 复算、取消语义、续跑不重复）、Room 迁移、任务对账、导航回调链、五语。有问题回到对应任务修。
- [ ] **Step 3: 真机验证（非破坏性，到审批页为止）**
  - 先 `df -h /System/Volumes/Data`、`adb devices -l` 核对设备序列号、`adb logcat -b crash -d | grep FATAL` 看现状。
  - `adb install -r androidApp/build/outputs/apk/debug/polang-debug.apk`（只覆盖安装，**不卸载**）。
  - 驱动前每一步截图确认屏态；绝不在真机上点「批准清理」——那会把用户的照片移入回收站。验证清单：
    1. 整理首页 Hero 出现「让 AI 整理」；点击 → 进入方案详情页，数字与 Hero 一致（或因保护信号略小并有「已自动排除 N 张」提示）。
    2. 逐项 / 逐组勾选变化时底部按钮的 N 与字节数跟着变；keeper 缩略图点不动。
    3. 返回首页 →「方案详情 ›」直接回到同一份草稿；建议行点击进方案页。
    4. 设置 → 开发者选项里关掉入口 → 首页按钮与「方案详情」消失、建议行恢复旧去向；再打开。
    5. 任务中心：历史里有别的任务即可（本批不在真机造清理任务）；杀进程重开方案页仍能打开草稿（Room 落库）。
    6. 对话路径：聊天里发「帮我清理相册」→ 出现方案摘要卡（数字与方案页一致），助手文字只做说明；点卡上「查看方案」进同一个方案页；再说「执行吧」→ 助手明确说需要先在方案页批准，**没有任何清理发生**。发之前照例看 logcat 近 30 s 有无他人触摸。
  - 执行路径（系统确认弹窗、分批进度、战报卡）由单测覆盖 + 用户自己在知情下点「批准清理」验收；验证脚本里不碰。
- [ ] **Step 4: 写验证记录**（每项命令与结果）追加到本计划末尾的「验证记录」小节，提交。

---

## 附录 A：新增文案（五语同步表）

| key | values（EN） | zh-rCN | zh-rTW | es | fr |
|-----|--------------|--------|--------|----|----|
| `org_ai_cleanup_cta` | Let AI tidy up | 让 AI 整理 | 讓 AI 整理 | Dejar que la IA ordene | Laisser l’IA trier |
| `org_plan_details` | Plan details › | 方案详情 › | 方案詳情 › | Ver plan › | Voir le plan › |
| `cleanup_plan_title` | AI cleanup plan | AI 清理方案 | AI 清理方案 | Plan de limpieza con IA | Plan de tri par IA |
| `cleanup_plan_reclaim_label` | Estimated space | 预计释放 | 預計釋放 | Espacio estimado | Espace estimé |
| `cleanup_plan_summary` | %1$d selected · moved to Trash, restorable for 30 days | 已勾选 %1$d 项 · 移入回收站，30 天内可恢复 | 已勾選 %1$d 項 · 移入回收站，30 天內可恢復 | %1$d seleccionados · se mueven a la papelera, recuperables durante 30 días | %1$d sélectionnés · déplacés vers la corbeille, récupérables pendant 30 jours |
| `cleanup_plan_protected_note` | %1$d protected photos excluded automatically | 已自动排除 %1$d 张受保护的照片 | 已自動排除 %1$d 張受保護的照片 | %1$d fotos protegidas excluidas automáticamente | %1$d photos protégées exclues automatiquement |
| `cleanup_plan_keeper` | Keep | 保留 | 保留 | Conservar | Garder |
| `cleanup_plan_listed_hint` | Listed for reference only — not selected by default | 只列出来供你查看，默认不勾选 | 只列出來供你查看，預設不勾選 | Solo se listan como referencia; no se seleccionan por defecto | Listées à titre indicatif — non sélectionnées par défaut |
| `cleanup_plan_expand` | Show all %1$d | 展开全部 %1$d 张 | 展開全部 %1$d 張 | Mostrar las %1$d | Afficher les %1$d |
| `cleanup_plan_group_sub` | %1$d photos · up to %2$s | %1$d 张 · 可释放 %2$s | %1$d 張 · 可釋放 %2$s | %1$d fotos · hasta %2$s | %1$d photos · jusqu’à %2$s |
| `cleanup_plan_approve` | Clean up %1$d items · Free %2$s | 批准清理 %1$d 项 · 释放 %2$s | 批准清理 %1$d 項 · 釋放 %2$s | Limpiar %1$d elementos · Liberar %2$s | Nettoyer %1$d éléments · Libérer %2$s |
| `cleanup_plan_discard` | Discard plan | 放弃方案 | 放棄方案 | Descartar el plan | Abandonner le plan |
| `cleanup_plan_running` | Cleaning up · %1$d / %2$d done | 正在清理 · 已处理 %1$d / %2$d | 正在清理 · 已處理 %1$d / %2$d | Limpiando · %1$d / %2$d | Nettoyage en cours · %1$d / %2$d |
| `cleanup_plan_waiting_consent` | Confirm in the system dialog to move items to Trash | 请在系统弹窗中确认移入回收站 | 請在系統彈窗中確認移入回收站 | Confirma en el diálogo del sistema para mover a la papelera | Confirmez dans la boîte de dialogue système pour déplacer vers la corbeille |
| `cleanup_plan_stop` | Stop | 停止 | 停止 | Detener | Arrêter |
| `cleanup_plan_done_title` | Cleanup complete | 清理完成 | 清理完成 | Limpieza completada | Tri terminé |
| `cleanup_plan_done_sub` | Freed %1$s · %2$d items moved to Trash | 已释放 %1$s · 移入回收站 %2$d 项 | 已釋放 %1$s · 移入回收站 %2$d 項 | Liberados %1$s · %2$d elementos a la papelera | %1$s libérés · %2$d éléments à la corbeille |
| `cleanup_plan_partial` | %1$d items could not be moved to Trash and stay in the gallery | %1$d 项未能移入回收站，仍保留在相册中 | %1$d 項未能移入回收站，仍保留在相簿中 | %1$d elementos no se pudieron mover a la papelera y siguen en la galería | %1$d éléments n’ont pas pu être déplacés et restent dans la galerie |
| `cleanup_plan_stopped_title` | Stopped | 已停止 | 已停止 | Detenido | Arrêté |
| `cleanup_plan_continue` | Continue with the rest | 继续清理剩余项 | 繼續清理剩餘項 | Continuar con el resto | Continuer avec le reste |
| `cleanup_plan_interrupted` | The last cleanup was interrupted; already cleaned items are skipped | 上次清理被中断，已清理的内容不会重复处理 | 上次清理被中斷，已清理的內容不會重複處理 | La última limpieza se interrumpió; lo ya limpiado no se repite | Le dernier tri a été interrompu ; les éléments déjà traités sont ignorés |
| `cleanup_plan_busy` | Another cleanup is running — wait for it to finish | 已有清理任务在进行，等它结束再试 | 已有清理任務在進行，等它結束再試 | Hay otra limpieza en curso; espera a que termine | Un autre tri est en cours — attendez la fin |
| `cleanup_plan_nothing_selected` | Select at least one item | 请至少勾选一项 | 請至少勾選一項 | Selecciona al menos un elemento | Sélectionnez au moins un élément |
| `cleanup_plan_not_found` | Plan not found or replaced | 方案不存在或已被替换 | 方案不存在或已被替換 | El plan no existe o fue reemplazado | Plan introuvable ou remplacé |
| `cleanup_plan_silent_hint` | Turn on “Delete Without Asking” so cleanups run without confirming each time | 开启「删除不再询问」后，清理无需逐次确认 | 開啟「刪除不再詢問」後，清理無需逐次確認 | Activa «Eliminar sin preguntar» para que la limpieza no pida confirmación cada vez | Activez « Supprimer sans demander » pour ne plus confirmer à chaque fois |
| `cleanup_plan_silent_action` | Turn on | 去开启 | 去開啟 | Activar | Activer |
| `cleanup_plan_card_closed` | Plan closed | 方案已结束 | 方案已結束 | Plan cerrado | Plan terminé |
| `org_ai_cleanup_failed` | Couldn’t open the cleanup plan. Please try again. | 打开清理方案失败，请重试 | 開啟清理方案失敗，請重試 | No se pudo abrir el plan de limpieza. Inténtalo de nuevo. | Impossible d’ouvrir le plan de tri. Réessayez. |
| `cleanup_report_title` | AI cleanup finished | AI 清理完成 | AI 清理完成 | Limpieza con IA terminada | Tri par IA terminé |
| `cleanup_report_open_plan` | View plan | 查看方案 | 查看方案 | Ver el plan | Voir le plan |
| `user_task_title_cleanup_execute` | AI cleanup | AI 清理 | AI 清理 | Limpieza con IA | Tri par IA |
| `dev_organize_ai_cleanup_title` | AI cleanup on Organize home | 整理首页 AI 整理入口 | 整理首頁 AI 整理入口 | Limpieza con IA en Organizar | Tri par IA sur Organiser |
| `dev_organize_ai_cleanup_summary` | When off, the Organize home hides “Let AI tidy up” and the plan link | 关闭后整理首页不显示「让 AI 整理」和「方案详情」 | 關閉後整理首頁不顯示「讓 AI 整理」和「方案詳情」 | Si está desactivado, Organizar oculta «Dejar que la IA ordene» y el enlace al plan | Désactivé, Organiser masque « Laisser l’IA trier » et le lien vers le plan |

复用（不新增）：`done`、`cancel`、`org_trash_unsupported`、`org_trash_note`、`org_cleaned_meta`、`org_cleaned_freed`、`swipe_share_report`、`report_app_caption`、`org_suggest_*`（类目与行副文）、`appSourceLabelRes`（来源名）。`ChatMessageType` 不加值（Room `type` 列写的是 part 鉴别字符串，不经该枚举）。

XML 里 `%` 要写成 `%%`（本表没有裸 `%`）；`’` `“ ”` `« »` 直接写 Unicode，不要用 HTML 实体；英文 `—` 保留。

---

## 验证记录

（Task 12。2026-11-29 至 11-30。）

### 全量门禁（合并 main 之后，HEAD `7186ebd22`）

| 门禁 | 命令 | 结果 |
|------|------|------|
| androidApp 单测 | `./gradlew :androidApp:testDebugUnitTest` | 2380 通过 / 0 失败 / 0 错误（1 条跳过是既有的 `CloudAgentChatViewModelTest`）；终审修复前（`5291a5043`）是 2329 |
| shared 单测 + Kotlin/Native | `./gradlew :shared:jvmTest :shared:compileKotlinIosArm64` | 943 / 0 / 0（修复前 934）；K/N 编译通过 |
| server 单测 | `./gradlew -p server test` | 733 / 0 / 0 |
| detekt | `./gradlew :androidApp:detekt` + `python3 scripts/check_detekt_baseline.py main` | 加权条数 63（与分支起点相同）；基线对比 1190 → 1190，无新增豁免 |
| 五语键集 | 脚本比对五份 `strings.xml` | 各 1805 个 `<string>`，无重复、无空值；四语相对英文 missing = 0、extra = 0 |
| 文档一致性 | `python3 scripts/check_doc_sync.py` | exit 0 |
| 命令镜像 | `./scripts/check-skill-sync.sh` | 无漂移 |

### 整体评审与修复

三个只读评审各审一块（删除安全与数据 / 对话路径·协议·D5·hub 快照 / 界面·五语·文档），逐条追代码。每轮修复先写失败测试再改；修完由评审复核，复核带出的新问题进下一轮。

| 轮次 | 提交 | 修了什么 |
|------|------|----------|
| F1 | `9d409f1bb` | 对方案行的改动在 `CleanupPlanCoordinator` 里串行（`editDraft` / `rebuild` / `approve` / `retry` 同一把锁）——后台重建不再冲掉刚取消的勾选；协调器与执行器都并入去重结果页的用户保留项（此前重建后会变回默认勾选）；`CleanupPlanOps.applyLateProtections` 在复用 / 批准 / 执行器启动时补保护信号；`approve` 拒绝过期草稿（`EXPIRED`，`cleanup_plan_expired` 五语）；`retry` 对「没有剩余」不再直接返回 false（交给执行器补成 COMPLETED），加平台闸，启动抛异常时复原状态；作废同范围旧草稿改用 `discardDraft` |
| F2 | `5824aeee8` | `openPlan` 复用草稿在锁内重读；清理对话：慢路径给等待的其它会话补卡，停止的方案能被 `execute` 找到并补记完成；`ChatLocalOnlyRequests` 扩词 + 接续指令规则；`startScan` 清掉过期的后台扫描结果；方案页「分享战报」移出主线程 |
| F3 | `cc633b208` | 执行器的保护闸移进 `run`（读失败落 FAILED，不再占死运行槽）；`approve(planId, seen)` 只执行用户在页面上看过的候选；`rebuild` 读媒体库移到锁外（页面点按不排队）；方案页对「可续跑但没有剩余」的方案自动补记完成；`loaded` 首帧语义 |
| F4 | `63c5c9f71` | 发起方在生成起飞时就登记（预算内被取消不再重复出卡）；空 planId 遇到被停止的方案先让模型向用户确认；接续指令判定改成中文整句、拉丁整词匹配；`hasCleanupCards` 按类型精确查；工具失败结论只带异常类名（[PRIVACY]）；自动补记每个页面只起一次 |

复核结论：删除安全评审两轮复核后剩余问题全部 RESOLVED；对话路径与界面评审的原问题 RESOLVED。

**已知、没有修的**（影响小，或属于设计取舍）：停止清理时「挂起等待 → 发系统确认请求」之间的几条指令窗口里弹窗仍可能弹出（只在弹窗里由用户确认，不会多删）；扫描服务起不来时 `scanStartedHere` 可能滞留，下一次后台扫描会接管整理页；英文等语言的计数没有用 plurals（沿用整理首页惯例）；审阅超过 30 分钟的草稿点「批准清理」会被判过期，要回整理页重新打开；续跑时在内存里剔除的迟到保护项不写回方案行（战报的「已选」会略大于「已回收」）。

### 真机验证（Xiaomi M2002J9E，Android 12，debug 包；全程没有点过「批准清理」）

下面是终审修复前（`8d1a32c4f`）的结果；修复后的装机复测见下一节。

| 项 | 结果 |
|----|------|
| 生成耗时 | `plan prepared scope=all groups=244 selected=587 hook=1ms protections=10ms items=0ms build=740ms save=55ms cancelOtherDrafts=240ms snapshot=true`——hub 快照在计算 2 分钟后仍被复用（按上游存活判活） |
| 首页入口 | Hero「让 AI 整理」与「方案详情 ›」都进整份方案；Hero 数字 293.5 MB 与方案页一致，「已自动排除 24 张受保护的照片」 |
| 点行进单类方案 | 完全重复 47.2 MB / 92 项、视觉重复 77.6 MB / 144 项、过期截图 146.0 MB / 232 项，标题 = 类目名；各范围各留一份草稿，勾选改动互不影响 |
| 方案页交互 | 节头取消勾选 591 → 499、294.2 → 247.0 MB；点一张重复缩略图 500；keeper 缩略图点不动；「展开全部 82 组」；底栏在系统导航栏之上 |
| 草稿落库 | 返回首页再点「方案详情 ›」是同一份草稿；杀进程重开仍能打开；「放弃方案」后是中性「方案已结束」+「完成」，之后重新生成 |
| 回滚开关 | 设置 → 远程模型关掉「整理首页 AI 整理入口」：主按钮与「方案详情」消失，建议行回到旧去向（完全重复 → 去重配置弹层）；打开后恢复 |
| 对话路径 | 聊天「帮我清理相册」→ `prepare_cleanup_plan` → 方案卡排在回复上方；「执行吧」→ `execute_cleanup_plan` 被拒，零执行，并重新插入方案卡；云端 Agent 开着也走本地 |
| D5 | 日志链 `dedup results stale, starting background analysis` → `pre-analysis [cleanup_plan]` → `DedupScanService` → `plan refreshed after dedup analysis`；聊天里出现「重复照片分析完成，方案已更新」的方案卡 |
| 返回 | 触摸模式下方案页、类目详情页返回都回整理页；任务中心返回回聊天页（见下方「排查记录」） |

真机测出并已修：方案页 `Key "EXACT_DUP" was already used` 崩溃（节改按类目 × 来源分桶）→ `b0a9c9433`；底栏压在系统导航栏下、节副标题把 keeper 算进去、已结束的方案仍显示绿色勾与「批准清理」→ R8；后台去重扫描接管整理首页 → `6cdd13d8f`；hub 快照 2 分钟后失效 → `48469a159`；云端开关开着时清理请求被云端编排接走 → `931301f4a`。

### 合并 main 后的装机复测（2026-11-30）

（装机复测进行中，结果在本节追加。）

### 排查记录：方案页返回落到相册页

真机上方案页按返回 8 次落到相册页而不是整理页，一度当成回归。鉴别结论：**不是本分支的问题，是自动化把窗口带出了触摸模式**。

- 主界面是 `HorizontalPager`（`beyondViewportPageCount = 4`，五页常驻组合）。窗口不在触摸模式时（Android `isInTouchMode = false` → Compose 键盘输入模式），二级页弹回会把焦点迁到树的第一个可聚焦节点（在相册页），Pager 跟着焦点滚过去。
- 最小复现：在整理页按 `KEYCODE_TAB` 立刻跳到相册页；此后从整理页进方案页或类目详情页再返回都落到相册页——与功能无关。
- 发一次真实触摸即恢复：之后方案页返回 10 次以上都回整理页；冷启动、重装同包后也正常。自动化全程只用无障碍 `ACTION_CLICK` 和注入按键，没有真实触摸，所以窗口不会自己回到触摸模式。

**没有在真机上验证的**：执行路径（批准 → 系统确认弹窗 → 分批进度 → 战报卡）只有单测；方案页 D5 横幅的三态（分析中 / 过旧 / 可更新）只有单测与映射测试；iOS 未实现。
