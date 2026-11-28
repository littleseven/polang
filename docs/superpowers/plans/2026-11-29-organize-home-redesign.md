# 整理首页重设计（Organize Home v3）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把整理页「整理」Tab 首页从「Hero + 存储叙事卡 + 两个通栏按钮 + 六张长类目卡」重排为「Hero（可安全清理）→ 清理建议列表 → 索引就绪度 → 自己整理瓷贴 → 空间去哪了 → 最近」，Hero 数字与清理建议逐行对账。

**Architecture:** 领域层新增纯函数 `CleanupSuggestions`（对同一份 `OrganizeItem` 快照做一次 O(n) 分组，不二次聚类）与 hub 投影函数 `OrganizeHubProjections`；UI 层按区块拆成小文件，`DedupHubContent` 只做组装；从首页下移的六张完整类目卡进新的「全部类目」页，去重配置进底部弹层，二者内容零改动；新出口经 `MainPagerHost → OrganizeHomeRoute → DedupHomeRoute` 三层透传。设计依据：`docs/superpowers/specs/2026-11-28-organize-home-redesign-design.md`（下称 spec），视觉 SSOT = Ardot 帧 `proposal-organize-hybrid`（节点 `566:348`）。

**Tech Stack:** Kotlin / Jetpack Compose (Material3) / StateFlow / Coil / JUnit4。

**工作区:** 开工前用 superpowers:using-git-worktrees 建隔离工作区，分支 `feat/organize-home-v3`（自 main）。⚠️ main 工作区有未提交的无关改动（OpenUI 裸引号修复 + 本 spec/plan），不要带进分支；spec 与 plan 按绝对路径读 main 里的文件即可。

**全程硬规则（来自仓库 CLAUDE.md / detekt-config.yml）:**
- lambda 参数显式命名，禁用隐式 `it`；禁通配导入；`com.mamba.picme.*` 一律 import、不写全限定名；4 空格缩进；行宽 ≤ 160。
- detekt 阈值：方法 ≤ 80 行、每文件函数 ≤ 15、嵌套深度 ≤ 5、圈复杂度 ≤ 20。新代码不得新增 detekt baseline 豁免。
- 新增用户可见文案必须五语同步：`values/`（EN）、`values-zh-rCN/`、`values-zh-rTW/`、`values-es/`、`values-fr/` 的 `strings.xml`。
- 测试命令别接 `| tail`（会吞退出码），要截断就先重定向到文件。

**验证命令速查:**

```bash
# 单测（JVM，无需设备）
./gradlew :androidApp:testDebugUnitTest --tests "<全限定类名>" > /tmp/test.log 2>&1; echo "exit=$?"
# 编译
./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"
# 质量
./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1   # 自动修可修项（含未使用 import）
./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"
python3 scripts/check_detekt_baseline.py origin/main      # baseline 只减不增
# 装机（真机已连接）
./gradlew :androidApp:assembleDebug > /tmp/build.log 2>&1; echo "exit=$?"
adb install -r androidApp/build/outputs/apk/debug/polang-debug.apk
```

---

## 背景知识（执行者零上下文必读）

- 整理页 = 主页面 Pager 页 1，`OrganizeHomeRoute`（`features/gallery/organize/OrganizeHomeRoute.kt`）承载「整理 | 扫描」胶囊双 Tab；整理 Tab 是 `DedupHomeRoute`（`features/gallery/dedup/DedupHomeScreen.kt`），其 `DedupUiState.Config` 态渲染 hub（`DedupHubContent`，`features/gallery/dedup/DedupHomeHub.kt`）。
- hub 数据来自 `DedupViewModel`（`features/gallery/dedup/DedupViewModel.kt`）：`organizeRepository.observeItems()` 每次发射在 `map` 里用同一份 `items` 算 `OrganizeCategorizer.board(items, now)` 与 `StorageStory.of(items, board, now)`，经 `organizeBoardStory` 一个 `StateFlow` 下发。
- `OrganizeItem`（`domain/organize/OrganizeModels.kt`）是每个媒体的扁平快照，已带 `exactDupGroupKey` / `exactDupGroupSize` / `similarDupGroupSize`（由 `DuplicateGrouper.group` 经 `OrganizeRepositoryImpl.mergeRows` 合入）。
- 置信分级（`ConfidenceGrader`）：DUPLICATES 里精确组成员恒 HIGH，视觉相似成员为 MEDIUM（手工面不预选）。
- 字节格式化：`formatBytes(Long)`（`features/gallery/dedup/DedupComponents.kt`，internal）或 `FormatBytes.format(Long)`（`core/common`）。
- 字阶：`MaterialTheme.typography` 里 `titleMedium` = 17sp Medium、`bodyMedium` = 14sp、`bodySmall` = 12sp、`labelLarge` = 14sp Medium、`labelSmall` = **10sp**（不要用它做 12–13sp 说明文字）。
- 卡片底色统一 `MaterialTheme.colorScheme.surfaceContainer`；圆角用 `AppShapes.lg`（16dp）或等值的 `RoundedCornerShape(16.dp)`。
- 类目名 / 图标：`organizeCategoryLabelRes(category)`、`organizeCategoryIcon(category)`；来源名 / 图标：`appSourceLabelRes(source)`、`appSourceIcon(source)`（都在 `features/gallery/organize/OrganizeResources.kt`）。
- 本批**不做**：M2 方案闭环（「让 AI 整理」按钮 M2 前不显示，也不预埋 `onStartAiCleanup` 回调与开关——M2 接线时再加）、扫描 Tab 重排、iOS（Android 定稿后走 `/ios-follow`）。

**实现相对 spec 的三处口径细化（已同步回 spec，属建造者决定）：**

1. `CleanupSuggestions.of(items, now)` 只吃 `items` 与 `now`——过期截图行直接按 StorageStory 的同一规则从 items 重算（为的是跳过已被重复行取走的项、保证逐行可加），不需要再传 board / story。
2. `APP_NOISE` 行本期只剔除收藏项（`isFavorite`）；「滑动整理 KEEP 抑制期内不进建议」需要 DataStore 里的抑制历史，纯函数拿不到，留给 M2 方案面（spec D4 保护信号）兜底。
3. 看板未加载（`stateIn` 初值）时整个「自己整理」区块不渲染（加载完成后出现），而不是只出两个动作格——加载窗口极短，单独出一格反而闪动。

## 文件结构

**新建**

| 文件 | 职责 |
|------|------|
| `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupSuggestions.kt` | 清理建议纯函数：五类冗余行 + Hero 总量 |
| `androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeHubProjections.kt` | hub 投影纯函数：索引带状态、最近任务、占比、瓷贴清单 |
| `androidApp/src/test/java/com/mamba/picme/domain/organize/CleanupSuggestionsTest.kt` | 上者的 JVM 单测 |
| `androidApp/src/test/java/com/mamba/picme/domain/organize/OrganizeHubProjectionsTest.kt` | 同上 |
| `features/gallery/organize/OrganizeHubTokens.kt` | 页面级 token：次级文字色、轨道色、区块间距、数据色 |
| `features/gallery/dedup/DedupHubParts.kt` | 共用小件：区块头、分隔线、进度条、卡片容器、封面图 |
| `features/gallery/dedup/DedupHubHero.kt` | Hero + 清理建议列表 |
| `features/gallery/dedup/DedupHubIndexStrip.kt` | 索引就绪度状态带 |
| `features/gallery/dedup/DedupHubTiles.kt` | 自己整理瓷贴网格 + 月份选择对话框 |
| `features/gallery/dedup/DedupHubStorage.kt` | 空间去哪了卡 |
| `features/gallery/dedup/DedupHubRecent.kt` | 最近（整理相关任务） |
| `features/gallery/organize/OrganizeCategoriesScreen.kt` | 全部类目页 |

**修改**

| 文件 | 改动 |
|------|------|
| `domain/organize/DuplicateGrouper.kt`、`OrganizeModels.kt`、`data/repository/OrganizeRepositoryImpl.kt` | 视觉簇补组标识 `similarDupGroupKey` |
| `domain/swipe/SwipeMonths.kt` | `SwipeMonth` 增封面 uri |
| `features/gallery/dedup/DedupViewModel.kt` | 增 `cleanupSuggestions` 流 |
| `features/gallery/dedup/DedupHomeHub.kt` | 重写 `DedupHubContent`；删旧 Hero / 存储叙事区 / 按月入口按钮；类目卡等改 internal |
| `features/gallery/dedup/DedupHomeScreen.kt` | hub 新参数、去重配置底部弹层 |
| `features/gallery/organize/OrganizeHomeRoute.kt`、`features/main/MainPagerHost.kt`、`MainActivity.kt`、`navigation/Screen.kt` | 新出口与路由 |
| 五个 `strings.xml` | 新文案 |
| `docs/08-UI-SPECS/screens/organize.yaml`、`features/gallery/AGENTS.md`、`androidApp/AGENTS.md`、`PRODUCT.md` | 文档同步 |

> 路径前缀约定：下文 `domain/…`、`features/…`、`data/…`、`navigation/…` 均相对 `androidApp/src/main/java/com/mamba/picme/`；测试相对 `androidApp/src/test/java/com/mamba/picme/`。

---

### Task 1: 视觉重复簇补组标识

`OrganizeItem` 现在只知道自己在某个视觉簇里（`similarDupGroupSize`），没有簇标识，无法按簇数「组」并扣保留张。给 `DuplicateGrouper` 加 `similarGroupKey`，一路透传到 `OrganizeItem`。

**Files:**
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/DuplicateGrouperTest.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/DuplicateGrouper.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeModels.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/repository/OrganizeRepositoryImpl.kt`

- [ ] **Step 1: 写失败测试**

在 `DuplicateGrouperTest` 类末尾（最后一个 `}` 之前）追加：

```kotlin
    @Test
    fun `similar group key is shared by cluster members and null for others`() {
        // 组标识供清理建议按簇计组并扣 keeper：簇内成员共享同一键（取簇内首个成员 uri），非成员为 null
        val base = 0b000011110000111100001111000011110000111100001111000011110000L
        val groups = DuplicateGrouper.group(
            listOf(row("a", phash = base), row("b", phash = base xor 0b11L), row("c"))
        )
        assertEquals("a", groups.getValue("a").similarGroupKey)
        assertEquals("a", groups.getValue("b").similarGroupKey)
        assertEquals(null, groups.getValue("c").similarGroupKey)
    }
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.DuplicateGrouperTest" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "Unresolved reference|BUILD" /tmp/test.log`
Expected: `exit=1`，`Unresolved reference: similarGroupKey`

- [ ] **Step 3: 实现**

`DuplicateGrouper.kt` 的 `DupInfo` 增字段，`group()` 里记录簇标识。改后的完整文件：

```kotlin
package com.mamba.picme.domain.organize

import com.mamba.picme.core.common.PerceptualHash

/**
 * dedup_hash 缓存 → 重复组成员信息（纯函数）：
 * 精确组 = 同 MD5 且成员 ≥2；相似组 = pHash 汉明距离 ≤ [PerceptualHash.SIMILAR_HAMMING_THRESHOLD]
 * 并查集聚类且成员 ≥2（全库单一阈值，不按内容类型分桶）。
 * 已知限制：去重 2.0 的 `DedupScanner`（`clusterVisualByContentType`）按内容类型分桶、截图桶用更严阈值，
 * 本函数不分桶 → 两边簇数可能不同，首页「视觉重复」行与去重结果页不保证逐组一致，后续对齐。
 * 输入仅依赖 data 层投影出的 uri/md5/phash 三元组，不依赖 Room 实体（保持 domain 纯净）。
 * 前置：[inputs] 的 uri 唯一（dedup_hash 表 PK 保证）；重复 uri 会被静默折叠。
 * 相似组标识 = 簇内输入序首个成员的 uri；生产侧（`OrganizeRepositoryImpl.queryDuplicateInfo`）输入按 uri 排序，
 * 故为簇内最小 uri。
 */
object DuplicateGrouper {

    data class HashInput(val uri: String, val md5: String?, val phash: Long?)

    data class DupInfo(
        val exactGroupSize: Int = 0,
        val similarGroupSize: Int = 0,
        /** 精确组标识（组内共享 MD5）；仅 exactGroupSize ≥ 2 时非空，供聚合侧按组去重扣 keeper。 */
        val exactGroupKey: String? = null,
        /**
         * 相似组标识（簇内输入序首个成员的 uri；生产侧输入按 uri 排序 → 簇内最小 uri）；
         * 仅 similarGroupSize ≥ 2 时非空，供清理建议按簇计组并扣 keeper。
         */
        val similarGroupKey: String? = null,
    )

    fun group(inputs: List<HashInput>): Map<String, DupInfo> {
        val exactByUri = inputs
            .filter { input -> input.md5 != null }
            .groupBy { input -> input.md5!! }
            .filterValues { group -> group.size >= 2 }
            .flatMap { (md5, group) -> group.map { input -> input.uri to (group.size to md5) } }
            .toMap()

        val phashUris = inputs.mapNotNull { input ->
            input.phash?.let { phash -> input.uri to phash }
        }
        val similarSizeByUri = mutableMapOf<String, Int>()
        val similarKeyByUri = mutableMapOf<String, String>()
        if (phashUris.size >= 2) {
            // clusterByHamming 返回成员下标簇（仅保留 size≥2 的组），按下标回映 uri
            val clusters = PerceptualHash.clusterByHamming(
                hashes = phashUris.map { pair -> pair.second },
                threshold = PerceptualHash.SIMILAR_HAMMING_THRESHOLD,
            )
            clusters.forEach { cluster ->
                // 组标识取簇内首个成员（输入序）的 uri；生产侧输入按 uri 排序 → 即簇内最小 uri，同簇成员共享同一键
                val groupKey = phashUris[cluster.first()].first
                cluster.forEach { index ->
                    similarSizeByUri[phashUris[index].first] = cluster.size
                    similarKeyByUri[phashUris[index].first] = groupKey
                }
            }
        }

        return inputs.associate { input ->
            val exact = exactByUri[input.uri]
            input.uri to DupInfo(
                exactGroupSize = exact?.first ?: 0,
                similarGroupSize = similarSizeByUri[input.uri] ?: 0,
                exactGroupKey = exact?.second,
                similarGroupKey = similarKeyByUri[input.uri],
            )
        }
    }
}
```

`OrganizeModels.kt` 的 `OrganizeItem`：在 `displayName` 字段之后（`exactDupGroupKey` 之后亦可，保持在最后一个带默认值的位置之前不要动既有顺序）追加一个带默认值的字段：

```kotlin
    /** 文件名（Room `fileName` 列穿透）；截图重要度分级（screenshotImportanceOf）包名解析主信号。 */
    val displayName: String? = null,
    /** 视觉相似簇标识（簇内首个成员 uri）；null = 不在相似簇。供清理建议按簇计组并扣 keeper。 */
    val similarDupGroupKey: String? = null,
)
```

`OrganizeRepositoryImpl.kt` 的 `mergeRows` 里 `OrganizeItem(...)` 构造：在 `exactDupGroupKey = dup?.exactGroupKey,` 下一行加：

```kotlin
                similarDupGroupKey = dup?.similarGroupKey,
```

- [ ] **Step 4: 跑测试确认通过**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.*" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "FAILED|BUILD" /tmp/test.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`（既有 organize 域测试全部仍绿）

- [ ] **Step 5: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/organize/DuplicateGrouper.kt \
  androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeModels.kt \
  androidApp/src/main/java/com/mamba/picme/data/repository/OrganizeRepositoryImpl.kt \
  androidApp/src/test/java/com/mamba/picme/domain/organize/DuplicateGrouperTest.kt
git commit -m "feat(organize): 视觉相似簇补组标识 similarDupGroupKey

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: 清理建议纯函数 CleanupSuggestions

Hero 数字与清理建议列表的唯一数据源。五类行按把握度降序；一个媒体只进一行；`totalBytes` = 预选行字节和。视频、低质量两类永不进入。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupSuggestions.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/CleanupSuggestionsTest.kt`

- [ ] **Step 1: 写失败测试**

新建 `CleanupSuggestionsTest.kt`：

```kotlin
package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CleanupSuggestionsTest {

    @Test
    fun `exact duplicates count groups and deduct one keeper per group`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1"),
                item("b", size = 20, exactGroupKey = "m1"),
                item("c", size = 10, exactGroupKey = "m1"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.EXACT_DUP, row.kind)
        assertEquals(1, row.count)
        // 60 − 组内最大 30（keeper，与 board 的 DUPLICATES 口径一致）
        assertEquals(30L, row.bytes)
        assertEquals(30L, row.potentialBytes)
        assertTrue(row.preselected)
        assertEquals(CleanupSuggestionTarget.DedupSheet, row.target)
        assertEquals("content://media/external/a", row.coverUri)
        assertEquals(30L, result.totalBytes)
    }

    @Test
    fun `visual duplicates deduct a keeper per cluster`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, similarGroupKey = "k"),
                item("b", size = 20, similarGroupKey = "k"),
                item("c", size = 10, similarGroupKey = "k"),
            )
        )
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, result.rows.single().kind)
        assertEquals(1, result.rows.single().count)
        assertEquals(30L, result.rows.single().bytes)
        assertEquals(30L, result.rows.single().potentialBytes)
        assertEquals(30L, result.totalBytes)
    }

    @Test
    fun `visual cluster holding exact members keeps no extra keeper`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1", similarGroupKey = "k"),
                item("b", size = 20, exactGroupKey = "m1", similarGroupKey = "k"),
                item("d", size = 5, similarGroupKey = "k"),
            )
        )
        assertEquals(
            listOf(CleanupSuggestionKind.EXACT_DUP, CleanupSuggestionKind.VISUAL_DUP),
            result.rows.map { row -> row.kind },
        )
        // 精确行：50 − 30；视觉行只剩 d，keeper 已由精确行扣过
        assertEquals(20L, result.rows[0].bytes)
        assertEquals(5L, result.rows[1].bytes)
        assertEquals(25L, result.totalBytes)
    }

    @Test
    fun `screenshot visual clusters are listed but not preselected`() {
        val result = suggestions(
            listOf(
                item("a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "k"),
                item("b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "k"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, row.kind)
        assertEquals(1, row.count)
        assertEquals(0L, row.bytes)
        // 仅列出仍有展示数值：18 − keeper 10
        assertEquals(8L, row.potentialBytes)
        assertFalse(row.preselected)
        // 仅列出的视觉行：显示值 = 潜在量（与 Hero 对账：Hero 只加预选行，此行贡献 0）
        assertEquals(8L, row.displayBytes)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `stale screenshots are photos over a year old and skip duplicates`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val fresh = suggestions(
            listOf(
                item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("new", size = 10, path = "Pictures/Screenshots/new.png", captureDate = NOW),
            )
        )
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, fresh.rows.single().kind)
        assertEquals(1, fresh.rows.single().count)
        assertEquals(10L, fresh.rows.single().bytes)
        assertEquals(
            CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT),
            fresh.rows.single().target,
        )
        // 同一张过期截图若在精确组里，归完全重复行，不再重复计数
        val duplicated = suggestions(
            listOf(
                item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old, exactGroupKey = "m1"),
                item("old-copy", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old, exactGroupKey = "m1"),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP), duplicated.rows.map { row -> row.kind })
    }

    @Test
    fun `app noise keeps non favorite photos from low value sources only`() {
        val result = suggestions(
            listOf(
                item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
                item("im-fav", size = 7, path = "Pictures/WeChat/fav.jpg", isFavorite = true),
                item("im-video", size = 7, path = "Pictures/WeChat/v.mp4", isVideo = true),
                item("cam", size = 7, path = "DCIM/Camera/c.jpg"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.APP_NOISE, row.kind)
        assertEquals(1, row.count)
        assertEquals(7L, row.bytes)
        assertEquals(7L, row.potentialBytes)
        assertEquals(listOf(AppSource.WECHAT), row.sources)
        assertEquals(CleanupSuggestionTarget.SourceList, row.target)
    }

    @Test
    fun `large photos are listed but never preselected and videos never appear`() {
        val result = suggestions(
            listOf(
                item("big", size = 30_000_000L, pixelArea = 60_000_000L),
                item("big-video", size = 200_000_000L, isVideo = true),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.LARGE_PHOTO), result.rows.map { row -> row.kind })
        assertEquals(1, result.rows.single().count)
        assertEquals(0L, result.rows.single().bytes)
        assertEquals(30_000_000L, result.rows.single().potentialBytes)
        assertFalse(result.rows.single().preselected)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `rows are ordered by certainty and total is the sum of preselected rows`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val result = suggestions(
            listOf(
                item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
                item("big", size = 30_000_000L, pixelArea = 60_000_000L),
                item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("v-a", size = 30, similarGroupKey = "k"),
                item("v-b", size = 20, similarGroupKey = "k"),
                item("x", size = 30, exactGroupKey = "m1"),
                item("y", size = 20, exactGroupKey = "m1"),
            )
        )
        assertEquals(
            listOf(
                CleanupSuggestionKind.EXACT_DUP,
                CleanupSuggestionKind.VISUAL_DUP,
                CleanupSuggestionKind.STALE_SCREENSHOT,
                CleanupSuggestionKind.APP_NOISE,
                CleanupSuggestionKind.LARGE_PHOTO,
            ),
            result.rows.map { row -> row.kind },
        )
        assertEquals(20L + 20L + 10L + 7L, result.totalBytes)
    }

    @Test
    fun `each media belongs to at most one row`() {
        val result = suggestions(
            listOf(
                item("im-dup", size = 7, path = "Pictures/WeChat/a.jpg", exactGroupKey = "m1"),
                item("im-dup-copy", size = 7, path = "DCIM/Camera/a.jpg", exactGroupKey = "m1"),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP), result.rows.map { row -> row.kind })
    }

    @Test
    fun `empty library yields no suggestions`() {
        val result = suggestions(emptyList())
        assertTrue(result.rows.isEmpty())
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `videos sharing duplicate keys produce no rows`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val result = suggestions(
            listOf(
                item("v-a", size = 30, isVideo = true, exactGroupKey = "m1"),
                item("v-b", size = 20, isVideo = true, exactGroupKey = "m1"),
                item("v-c", size = 10, isVideo = true, similarGroupKey = "k"),
                item("v-d", size = 5, isVideo = true, similarGroupKey = "k"),
                item("v-stale", size = 10, path = "Pictures/Screenshots/v.png", isVideo = true, captureDate = old),
                item("v-im", size = 7, path = "Pictures/WeChat/v.mp4", isVideo = true),
                item("v-big", size = 200_000_000L, pixelArea = 60_000_000L, isVideo = true),
            )
        )
        // 「只收照片」在 of() 入口单点成立：含录屏在内的一切视频不进任何一行，重复行亦然
        assertTrue(result.rows.isEmpty())
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `mixed visual row counts listed-only clusters into potential bytes only`() {
        val result = suggestions(
            listOf(
                item("p-a", size = 30, similarGroupKey = "photos"),
                item("p-b", size = 20, similarGroupKey = "photos"),
                item("s-a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "shots"),
                item("s-b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "shots"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, row.kind)
        assertEquals(2, row.count)
        // 可预选簇：50 − 30；仅列出的截图簇 18 − 10 只进展示数值
        assertEquals(20L, row.bytes)
        assertEquals(28L, row.potentialBytes)
        assertTrue(row.preselected)
        assertEquals("content://media/external/p-a", row.coverUri)
        assertEquals(20L, result.totalBytes)
    }

    @Test
    fun `screenshots without capture date never count as stale`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val result = suggestions(
            listOf(
                item("unknown", size = 10, path = "Pictures/Screenshots/unknown.png", captureDate = 0L),
                item("old", size = 4, path = "Pictures/Screenshots/old.png", captureDate = old),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, row.kind)
        assertEquals(1, row.count)
        assertEquals(4L, row.bytes)
        assertEquals(4L, row.potentialBytes)
        assertEquals("content://media/external/old", row.coverUri)
    }

    @Test
    fun `document visual clusters are listed only`() {
        val result = suggestions(
            listOf(
                item("doc-a", size = 12, similarGroupKey = "docs").copy(labels = "receipt"),
                item("doc-b", size = 8, similarGroupKey = "docs").copy(labels = "receipt"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, row.kind)
        assertEquals(1, row.count)
        assertEquals(0L, row.bytes)
        // 20 − keeper 12：只进展示数值
        assertEquals(8L, row.potentialBytes)
        assertFalse(row.preselected)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `preselected row displays the bytes counted in the hero`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1"),
                item("b", size = 20, exactGroupKey = "m1"),
                item("c", size = 10, exactGroupKey = "m1"),
            )
        )
        val row = result.rows.single()
        // 预选行：显示值 = 计入 Hero 的可释放量（60 − keeper 30；真机对账：Hero 与各行显示值之和必须相等）
        assertEquals(30L, row.displayBytes)
        assertEquals(row.bytes, row.displayBytes)
        assertEquals(row.displayBytes, result.totalBytes)
    }

    @Test
    fun `listed only row displays its potential bytes`() {
        val result = suggestions(
            listOf(item("big", size = 30_000_000L, pixelArea = 60_000_000L)),
        )
        val row = result.rows.single()
        // 仅列出行（大文件照片）：bytes = 0 不计入 Hero，仍显示潜在量供用户参考
        assertEquals(0L, row.bytes)
        assertEquals(30_000_000L, row.displayBytes)
        assertEquals(row.potentialBytes, row.displayBytes)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `mixed visual row displays bytes only so the hero reconciles with the list`() {
        val result = suggestions(
            listOf(
                item("p-a", size = 30, similarGroupKey = "photos"),
                item("p-b", size = 20, similarGroupKey = "photos"),
                item("s-a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "shots"),
                item("s-b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "shots"),
            )
        )
        val row = result.rows.single()
        // 真机缺陷：行显示 potentialBytes（含仅列出的截图簇）→ 四行之和 321.1 ≠ Hero 305.4。
        // 混合视觉行已预选 → 显示值 = bytes（20），不含仅列出簇的 8
        assertTrue(row.preselected)
        assertEquals(28L, row.potentialBytes)
        assertEquals(20L, row.displayBytes)
        assertEquals(row.bytes, row.displayBytes)
        assertEquals(row.displayBytes, result.totalBytes)
    }

    @Test
    fun `shuffled input yields identical rows`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val items = listOf(
            item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
            item("big", size = 30_000_000L, pixelArea = 60_000_000L),
            item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
            item("v-a", size = 30, similarGroupKey = "k"),
            item("v-b", size = 20, similarGroupKey = "k"),
            item("s-a", size = 10, path = "Pictures/Screenshots/s.png", similarGroupKey = "shots"),
            item("s-b", size = 8, path = "Pictures/Screenshots/t.png", similarGroupKey = "shots"),
            item("x", size = 30, exactGroupKey = "m1"),
            item("y", size = 20, exactGroupKey = "m1"),
        )
        val reference = suggestions(items)
        // 基线：20（精确）+ 20（视觉可预选簇）+ 10（过期截图）+ 7（App 转存）
        assertEquals(57L, reference.totalBytes)
        repeat(SHUFFLE_ROUNDS) { round ->
            val shuffled = suggestions(items.shuffled(Random(round.toLong())))
            assertEquals(reference.rows, shuffled.rows)
            assertEquals(reference.totalBytes, shuffled.totalBytes)
        }
    }

    private fun suggestions(items: List<OrganizeItem>): CleanupSuggestions =
        CleanupSuggestions.of(items, now = NOW)

    @Suppress("LongParameterList") // 测试夹具工厂：与 OrganizeItem 构造参数一一对应（未用到的可选信号走默认值），非生产 API
    private fun item(
        name: String,
        size: Long = 10L,
        path: String? = "DCIM/Camera",
        isVideo: Boolean = false,
        captureDate: Long = NOW,
        isFavorite: Boolean = false,
        exactGroupKey: String? = null,
        similarGroupKey: String? = null,
        pixelArea: Long? = null,
    ): OrganizeItem = OrganizeItem(
        uri = "content://media/external/$name",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = size,
        relativePath = path,
        ocrText = null,
        pixelArea = pixelArea,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        isFavorite = isFavorite,
        exactDupGroupKey = exactGroupKey,
        similarDupGroupKey = similarGroupKey,
    )

    companion object {
        private const val NOW = 1_764_000_000_000L

        /** 乱序轮数：固定种子逐轮洗牌，保证可复现。 */
        private const val SHUFFLE_ROUNDS = 20
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.CleanupSuggestionsTest" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "Unresolved reference|BUILD" /tmp/test.log | head -5`
Expected: `exit=1`，`Unresolved reference: CleanupSuggestions`

- [ ] **Step 3: 实现**

新建 `CleanupSuggestions.kt`：

```kotlin
package com.mamba.picme.domain.organize

import com.mamba.picme.domain.dedup.DedupContentType

/**
 * 清理建议行种类。声明序 = 把握度降序（对齐 Agent 清理 spec §7 的建议清单序），
 * 与该 spec 的 CleanupCategory 一一对应。
 */
enum class CleanupSuggestionKind { EXACT_DUP, VISUAL_DUP, STALE_SCREENSHOT, APP_NOISE, LARGE_PHOTO }

/** 清理建议行的点击去向（沿用现有可达路径，不新开导航）。 */
sealed interface CleanupSuggestionTarget {
    /** 去重配置底部弹层（尺度 / 保留规则 / 开始扫描）。 */
    data object DedupSheet : CleanupSuggestionTarget

    data class Category(val category: OrganizeCategory) : CleanupSuggestionTarget

    /** 展开完整来源列表（空间卡内的 hub 内展开形态）。 */
    data object SourceList : CleanupSuggestionTarget
}

/** 一行清理建议。 */
data class CleanupSuggestion(
    val kind: CleanupSuggestionKind,
    /** 组数（重复两类）或张数（其余三类）。 */
    val count: Int,
    /** 计入 Hero 的字节：预选行 = 可释放量；未预选行 = 0。 */
    val bytes: Long,
    /** 行展示用数值：该行全部成员的潜在可释放量（含仅列出的簇 / 张）。 */
    val potentialBytes: Long,
    /** 是否计入 Hero 总量（LARGE_PHOTO 恒 false；VISUAL_DUP 无可预选簇时为 false）。 */
    val preselected: Boolean,
    val coverUri: String?,
    val target: CleanupSuggestionTarget,
    /** APP_NOISE 行涉及的来源（副文「来自微信等」）；其余行为空。 */
    val sources: List<AppSource> = emptyList(),
) {
    /**
     * 行显示数值：预选行显示计入 Hero 的可释放量（= [bytes]），仅列出（未预选）行显示潜在量
     * （= [potentialBytes]）。Hero = 预选行显示值之和，故列表与 Hero 逐行对账。
     */
    val displayBytes: Long get() = if (preselected) bytes else potentialBytes
}

/**
 * 整理首页 v3 的清理建议（spec《2026-11-28-organize-home-redesign-design》§6.1）：
 * Hero 主数字与清理建议列表的唯一数据源。只收冗余、只收照片（在 [of] 入口单点过滤）——
 * 低质量两类与一切视频（含录屏）不进建议；一个媒体最多进一行（按把握度先到先得）。
 * 纯函数，`now` 注入保证测试确定性。
 */
data class CleanupSuggestions(
    val rows: List<CleanupSuggestion>,
    /** 预选行字节和 = Hero「可安全清理」。 */
    val totalBytes: Long,
) {
    companion object {
        val EMPTY = CleanupSuggestions(rows = emptyList(), totalBytes = 0L)

        /** 截图 / 文档的视觉组只列出不预选（去重 2.0 `autoPreselected` 语义）。 */
        private val LISTED_ONLY_CONTENT_TYPES = setOf(
            DedupContentType.SCREENSHOT,
            DedupContentType.DOCUMENT,
        )

        /**
         * 「只收照片」契约在入口单点成立：一切视频（含录屏）在此过滤，
         * 对五行（含重复两行）一律生效，各行函数不再各自判 `isVideo`。
         */
        fun of(items: List<OrganizeItem>, now: Long): CleanupSuggestions {
            val photos = items.filter { item -> !item.isVideo }
            val consumed = HashSet<String>()
            val rows = listOf(
                exactDuplicatesRow(photos, consumed),
                visualDuplicatesRow(photos, consumed),
                staleScreenshotRow(photos, consumed, now),
                appNoiseRow(photos, consumed),
                largePhotoRow(photos, consumed),
            ).filterNotNull()
            return CleanupSuggestions(
                rows = rows,
                totalBytes = rows.filter { row -> row.preselected }.sumOf { row -> row.bytes },
            )
        }

        /** 完全重复：同 MD5 组，每组扣一张 keeper（组内字节最大者，同 board 口径）。 */
        private fun exactDuplicatesRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val groups = photos
                .filter { item -> item.exactDupGroupKey != null }
                .groupBy { item -> item.exactDupGroupKey }
            val bytes = groups.values.sumOf { group ->
                group.sumOf { item -> item.sizeBytes } - group.maxOf { item -> item.sizeBytes }
            }
            return buildRow(
                kind = CleanupSuggestionKind.EXACT_DUP,
                count = groups.size,
                members = groups.values.flatten(),
                bytes = bytes,
                potentialBytes = bytes,
                target = CleanupSuggestionTarget.DedupSheet,
                consumed = consumed,
            )
        }

        /**
         * 视觉重复：pHash 簇。精确组成员已归完全重复行，这里只看簇内其余成员；
         * 簇内已有精确成员时 keeper 由完全重复行扣过，不再多扣。
         * `bytes` 只累计可预选簇；仅列出簇（全截图 / 全文档）的潜在量只进 `potentialBytes`。
         */
        private fun visualDuplicatesRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val clusters = photos
                .filter { item -> item.exactDupGroupKey == null && item.similarDupGroupKey != null }
                .groupBy { item -> item.similarDupGroupKey }
            if (clusters.isEmpty()) return null
            val clustersWithExactMember: Set<String?> = photos
                .filter { item -> item.exactDupGroupKey != null && item.similarDupGroupKey != null }
                .map { item -> item.similarDupGroupKey }
                .toSet()
            var bytes = 0L
            var potentialBytes = 0L
            clusters.values.forEach { cluster ->
                val keeper = if (cluster.first().similarDupGroupKey in clustersWithExactMember) {
                    0L
                } else {
                    cluster.maxOf { item -> item.sizeBytes }
                }
                val reclaim = cluster.sumOf { item -> item.sizeBytes } - keeper
                potentialBytes += reclaim
                val listedOnly = cluster.all { item -> item.dedupContentType() in LISTED_ONLY_CONTENT_TYPES }
                if (!listedOnly) bytes += reclaim
            }
            return buildRow(
                kind = CleanupSuggestionKind.VISUAL_DUP,
                count = clusters.size,
                members = clusters.values.flatten(),
                bytes = bytes,
                potentialBytes = potentialBytes,
                target = CleanupSuggestionTarget.DedupSheet,
                consumed = consumed,
            )
        }

        /**
         * 过期截图：与 [StorageStory] 建议行同一规则（≥365 天、剔除保护档；仅照片由 [of] 保证），
         * 并跳过已被重复行取走的项。
         */
        private fun staleScreenshotRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
            now: Long,
        ): CleanupSuggestion? {
            val members = photos.filter { item ->
                item.uri !in consumed &&
                    appSourceOf(item.relativePath) == AppSource.SCREENSHOTS &&
                    item.captureDate > 0L &&
                    now - item.captureDate >= StorageStory.STALE_SCREENSHOT_AGE_MS &&
                    !screenshotImportanceOf(item).isProtectedTier
            }
            val bytes = members.sumOf { item -> item.sizeBytes }
            return buildRow(
                kind = CleanupSuggestionKind.STALE_SCREENSHOT,
                count = members.size,
                members = members,
                bytes = bytes,
                potentialBytes = bytes,
                target = CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT),
                consumed = consumed,
            )
        }

        /** App 转存：低价值 IM 来源的照片，剔除收藏项。 */
        private fun appNoiseRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val members = photos.filter { item ->
                item.uri !in consumed &&
                    !item.isFavorite &&
                    appSourceOf(item.relativePath).defaultTier == SourceTier.LOW_VALUE
            }
            val bytes = members.sumOf { item -> item.sizeBytes }
            val row = buildRow(
                kind = CleanupSuggestionKind.APP_NOISE,
                count = members.size,
                members = members,
                bytes = bytes,
                potentialBytes = bytes,
                target = CleanupSuggestionTarget.SourceList,
                consumed = consumed,
            )
            return row?.copy(
                sources = members
                    .map { item -> appSourceOf(item.relativePath) }
                    .distinct()
                    .sortedBy { source -> source.ordinal },
            )
        }

        /** 大文件照片：只列出、不预选（spec：大文件引导用户自己看）；`potentialBytes` = 该类合计。 */
        private fun largePhotoRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val members = photos.filter { item -> item.uri !in consumed && isLargePhoto(item) }
            return buildRow(
                kind = CleanupSuggestionKind.LARGE_PHOTO,
                count = members.size,
                members = members,
                bytes = 0L,
                potentialBytes = members.sumOf { item -> item.sizeBytes },
                target = CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES),
                consumed = consumed,
            )
        }

        /**
         * 空成员 → 不出行；否则占用成员并取封面（按 uri 排序取首张，稳定序防缩略图闪换）。
         * 预选规则随行种类固定：大文件照片恒仅列出；视觉重复有可预选簇才预选；其余恒预选。
         */
        private fun buildRow(
            kind: CleanupSuggestionKind,
            count: Int,
            members: List<OrganizeItem>,
            bytes: Long,
            potentialBytes: Long,
            target: CleanupSuggestionTarget,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            if (members.isEmpty()) return null
            consumed += members.map { item -> item.uri }
            val preselected = when (kind) {
                CleanupSuggestionKind.LARGE_PHOTO -> false
                CleanupSuggestionKind.VISUAL_DUP -> bytes > 0L
                CleanupSuggestionKind.EXACT_DUP,
                CleanupSuggestionKind.STALE_SCREENSHOT,
                CleanupSuggestionKind.APP_NOISE,
                -> true
            }
            return CleanupSuggestion(
                kind = kind,
                count = count,
                bytes = bytes,
                potentialBytes = potentialBytes,
                preselected = preselected,
                coverUri = members.minByOrNull { item -> item.uri }?.uri,
                target = target,
            )
        }
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.CleanupSuggestionsTest" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "FAILED|BUILD" /tmp/test.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`，15 个用例全绿

- [ ] **Step 5: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupSuggestions.kt \
  androidApp/src/test/java/com/mamba/picme/domain/organize/CleanupSuggestionsTest.kt
git commit -m "feat(organize): 清理建议纯函数 CleanupSuggestions（Hero 与建议列表同源）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: hub 投影纯函数 OrganizeHubProjections

索引带状态、最近任务、占比、瓷贴清单四个小纯函数，UI 层只做展示。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeHubProjections.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/OrganizeHubProjectionsTest.kt`

- [ ] **Step 1: 写失败测试**

新建 `OrganizeHubProjectionsTest.kt`：

```kotlin
package com.mamba.picme.domain.organize

import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskDestination
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrganizeHubProjectionsTest {

    @Test
    fun `index readiness hides when complete or library is empty`() {
        assertNull(OrganizeHubProjections.indexReadinessOf(percent = 100, scanning = false, totalPhotos = 100))
        assertNull(OrganizeHubProjections.indexReadinessOf(percent = 0, scanning = false, totalPhotos = 0))
    }

    @Test
    fun `index readiness distinguishes running and idle`() {
        assertEquals(
            IndexReadiness.Running(percent = 42),
            OrganizeHubProjections.indexReadinessOf(percent = 42, scanning = true, totalPhotos = 100),
        )
        assertEquals(
            IndexReadiness.Idle(percent = 42),
            OrganizeHubProjections.indexReadinessOf(percent = 42, scanning = false, totalPhotos = 100),
        )
    }

    @Test
    fun `recent tasks keep organize kinds, active first, newest first, at most three`() {
        val tasks = listOf(
            task("done-old", UserTaskKind.DEDUP_SCAN, UserTaskStatus.COMPLETED, updatedAt = 1L),
            task("done-new", UserTaskKind.TAG_SCAN, UserTaskStatus.COMPLETED, updatedAt = 5L),
            task("paused", UserTaskKind.TAG_SCAN, UserTaskStatus.PAUSED, updatedAt = 2L),
            task("running", UserTaskKind.DEDUP_SCAN, UserTaskStatus.RUNNING, updatedAt = 3L),
            task("model", UserTaskKind.MODEL_DOWNLOAD, UserTaskStatus.RUNNING, updatedAt = 9L),
        )
        assertEquals(
            listOf("running", "paused", "done-new"),
            OrganizeHubProjections.recentOrganizeTasks(tasks).map { task -> task.id },
        )
    }

    @Test
    fun `shares are proportional and empty on zero total`() {
        assertEquals(
            listOf(0.5f, 0.25f, 0.25f),
            OrganizeHubProjections.sharesOf(listOf(200L, 100L, 100L)),
        )
        assertEquals(emptyList<Float>(), OrganizeHubProjections.sharesOf(listOf(0L, 0L)))
    }

    @Test
    fun `tiles lead with actions, keep fixed category order and end with more`() {
        val large = card(OrganizeCategory.LARGE_FILES)
        val documents = card(OrganizeCategory.DOCUMENTS)
        val screen = card(OrganizeCategory.SCREEN_CONTENT)
        val duplicates = card(OrganizeCategory.DUPLICATES)
        val board = OrganizeBoard(
            categories = listOf(large, documents, screen, duplicates),
            heroReclaimBytes = 0L,
            heroReviewCount = 0,
        )
        val tiles = OrganizeHubProjections.organizeTilesOf(
            board = board,
            quickTidyCover = "newest",
            monthReviewCover = "cover",
            hasMonths = true,
        )
        assertEquals(
            listOf(
                OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"),
                OrganizeTile.Action(OrganizeTileAction.MONTH_REVIEW, "cover"),
                OrganizeTile.Category(duplicates),
                OrganizeTile.Category(screen),
                OrganizeTile.Category(large),
                OrganizeTile.More,
            ),
            tiles,
        )
    }

    @Test
    fun `zero hit ready categories are skipped, needs scan stays, no months means no month review`() {
        val duplicates = card(OrganizeCategory.DUPLICATES, totalCount = 0, coverage = SignalCoverage.READY)
        val screen = card(OrganizeCategory.SCREEN_CONTENT, totalCount = 0, coverage = SignalCoverage.NEEDS_SCAN)
        val board = OrganizeBoard(
            categories = listOf(duplicates, screen),
            heroReclaimBytes = 0L,
            heroReviewCount = 0,
        )
        val tiles = OrganizeHubProjections.organizeTilesOf(
            board = board,
            quickTidyCover = null,
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(
            listOf(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null), OrganizeTile.Category(screen), OrganizeTile.More),
            tiles,
        )
    }

    @Test
    fun `more tile short labels list exactly the categories without a home tile`() {
        // 「更多类目」副文 org_tile_more_sub（文档 · 人像 · 模糊）= 六大类目中不在首页瓷贴里的那几个：
        // TILE_CATEGORIES 的补集。TILE_CATEGORIES 增删时五语文案须同步，此测试钉死两端一致。
        assertEquals(6, OrganizeCategory.entries.size)
        assertEquals(
            listOf(OrganizeCategory.DOCUMENTS, OrganizeCategory.LOW_QUALITY_PORTRAITS, OrganizeCategory.LOW_QUALITY_PHOTOS),
            OrganizeCategory.entries - OrganizeHubProjections.TILE_CATEGORIES,
        )
    }

    @Test
    fun `newest photo uri picks the latest capture date, ties by smallest uri, photos only`() {
        val items = listOf(
            item("older", captureDate = 100L),
            item("tie-b", captureDate = 300L),
            item("tie-a", captureDate = 300L),
            // 视频即使最新也不当封面；未知时间不参与
            item("video", captureDate = 400L, isVideo = true),
            item("undated", captureDate = 0L),
        )
        assertEquals("content://media/external/tie-a", OrganizeHubProjections.newestPhotoUri(items))
    }

    @Test
    fun `newest photo uri is null without photo candidates`() {
        assertNull(OrganizeHubProjections.newestPhotoUri(emptyList()))
        assertNull(OrganizeHubProjections.newestPhotoUri(listOf(item("video", captureDate = 10L, isVideo = true))))
        assertNull(OrganizeHubProjections.newestPhotoUri(listOf(item("undated", captureDate = 0L))))
    }

    @Test
    fun `newest photo uri skips screenshots even when they are the newest`() {
        val items = listOf(
            // 真机缺陷：最新一张是应用自身的暗色截图，当封面像空白 → 截图不当候选
            item("shot", captureDate = 400L, relativePath = "Pictures/Screenshots/shot.png"),
            item("photo", captureDate = 100L, relativePath = "DCIM/Camera/a.jpg"),
        )
        assertEquals("content://media/external/photo", OrganizeHubProjections.newestPhotoUri(items))
    }

    @Test
    fun `newest photo uri is null when only screenshots are candidates`() {
        val items = listOf(
            item("shot", captureDate = 400L, relativePath = "DCIM/Screenshots/shot.png"),
            item("video", captureDate = 300L, relativePath = "DCIM/Camera/v.mp4", isVideo = true),
        )
        assertNull(OrganizeHubProjections.newestPhotoUri(items))
    }

    @Test
    fun `quick tidy cover takes the first preview of the blur card, then the portrait card`() {
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS, previewUris = listOf("blur-1", "blur-2"))
        val portraits = card(OrganizeCategory.LOW_QUALITY_PORTRAITS, previewUris = listOf("portrait-1"))
        assertEquals("blur-1", OrganizeHubProjections.quickTidyCoverOf(boardOf(blur, portraits)))

        // 模糊卡没有预览 → 低质量人像卡的首张
        val blurWithoutPreviews = card(OrganizeCategory.LOW_QUALITY_PHOTOS)
        assertEquals("portrait-1", OrganizeHubProjections.quickTidyCoverOf(boardOf(blurWithoutPreviews, portraits)))

        // 其它类目的预览不是滑动队列的「废片」桶，不当封面
        val duplicates = card(OrganizeCategory.DUPLICATES, previewUris = listOf("dup-1"))
        assertNull(OrganizeHubProjections.quickTidyCoverOf(boardOf(duplicates)))
    }

    @Test
    fun `quick tidy cover is null for an empty board or low quality cards without previews`() {
        assertNull(OrganizeHubProjections.quickTidyCoverOf(emptyBoard()))
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS)
        val portraits = card(OrganizeCategory.LOW_QUALITY_PORTRAITS)
        assertNull(OrganizeHubProjections.quickTidyCoverOf(boardOf(blur, portraits)))
    }

    @Test
    fun `quick tidy tile prefers the low quality preview over the newest photo`() {
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS, previewUris = listOf("blur-1"))
        val tiles = OrganizeHubProjections.organizeTilesOf(
            board = boardOf(blur),
            quickTidyCover = "newest",
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "blur-1"), tiles.first())
    }

    @Test
    fun `quick tidy tile falls back to the newest photo cover`() {
        // 低质量两类卡都没有预览 → 回退最新一张非截图照片
        val withoutPreviews = OrganizeHubProjections.organizeTilesOf(
            board = boardOf(card(OrganizeCategory.LOW_QUALITY_PHOTOS), card(OrganizeCategory.LOW_QUALITY_PORTRAITS)),
            quickTidyCover = "newest",
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"), withoutPreviews.first())
        // 空看板 → 同样回退；回退封面也为空时瓷贴无封面（灰底占位）
        val empty = OrganizeHubProjections.organizeTilesOf(
            board = emptyBoard(),
            quickTidyCover = "newest",
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"), empty.first())
        val noCover = OrganizeHubProjections.organizeTilesOf(
            board = emptyBoard(),
            quickTidyCover = null,
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null), noCover.first())
    }

    private fun item(
        name: String,
        captureDate: Long,
        isVideo: Boolean = false,
        relativePath: String? = null,
    ): OrganizeItem = OrganizeItem(
        uri = "content://media/external/$name",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = 1_000L,
        relativePath = relativePath,
        ocrText = null,
        pixelArea = null,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
    )

    private fun card(
        category: OrganizeCategory,
        totalCount: Int = 3,
        coverage: SignalCoverage = SignalCoverage.READY,
        previewUris: List<String> = emptyList(),
    ): CategoryBoard = CategoryBoard(
        category = category,
        totalCount = totalCount,
        totalBytes = 0L,
        highCount = 0,
        highBytes = 0L,
        reviewCount = 0,
        protectedCount = 0,
        previewUris = previewUris,
        coverage = coverage,
    )

    private fun boardOf(vararg cards: CategoryBoard): OrganizeBoard = OrganizeBoard(
        categories = cards.toList(),
        heroReclaimBytes = 0L,
        heroReviewCount = 0,
    )

    private fun emptyBoard(): OrganizeBoard = boardOf()

    private fun task(
        id: String,
        kind: UserTaskKind,
        status: UserTaskStatus,
        updatedAt: Long,
    ): UserTask = UserTask(
        id = id,
        kind = kind,
        displayName = null,
        status = status,
        progress = null,
        progressText = null,
        etaMs = null,
        errorCode = null,
        errorDetail = null,
        supportedActions = emptySet(),
        destination = UserTaskDestination.ORGANIZE_HUB,
        updatedAt = updatedAt,
    )
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.OrganizeHubProjectionsTest" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "Unresolved reference|BUILD" /tmp/test.log | head -5`
Expected: `exit=1`，`Unresolved reference: OrganizeHubProjections`

- [ ] **Step 3: 实现**

新建 `OrganizeHubProjections.kt`：

```kotlin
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
```

- [ ] **Step 4: 跑测试确认通过**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.OrganizeHubProjectionsTest" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "FAILED|BUILD" /tmp/test.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

- [ ] **Step 5: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeHubProjections.kt \
  androidApp/src/test/java/com/mamba/picme/domain/organize/OrganizeHubProjectionsTest.kt
git commit -m "feat(organize): hub 投影纯函数（索引带/最近任务/占比/瓷贴清单）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 4: 五语字符串

五个语言文件各插入同一组键（25 个 string + 4 个 plurals），位置都在 `<string name="org_section_all_media">` 那一行之后。

**Files:**
- Modify: `androidApp/src/main/res/values/strings.xml`
- Modify: `androidApp/src/main/res/values-zh-rCN/strings.xml`
- Modify: `androidApp/src/main/res/values-zh-rTW/strings.xml`
- Modify: `androidApp/src/main/res/values-es/strings.xml`
- Modify: `androidApp/src/main/res/values-fr/strings.xml`

> 旧键（`org_hero_label`、`org_hero_across`、`org_hero_review`、`org_story_ledger`、`org_story_stale_screenshots`、`org_story_app_noise`、`org_categories`）首页不再引用，但**本批不删**——iOS xcstrings 与 Android 的键对齐门禁要求两端同删，留到 `/ios-follow` 批次一起收。

- [ ] **Step 1: EN（默认）`values/strings.xml`**

```xml
    <!-- 整理首页 v3（spec 2026-11-28-organize-home-redesign） -->
    <string name="org_cleanup_safe_label">Safe to clean up</string>
    <string name="org_cleanup_trust">Redundant items only · Restorable within 30 days</string>
    <string name="org_cleanup_empty">Nothing safe to clean up yet</string>
    <string name="org_suggest_title">Cleanup suggestions</string>
    <string name="org_suggest_exact_dup">Exact duplicates</string>
    <string name="org_suggest_visual_dup">Look-alike shots</string>
    <string name="org_suggest_stale">Old screenshots</string>
    <string name="org_suggest_app_noise">Chat app saves</string>
    <string name="org_suggest_large_photo">Large photos</string>
    <plurals name="org_suggest_sub_groups">
        <item quantity="one">%1$d group · one kept per group</item>
        <item quantity="other">%1$d groups · one kept per group</item>
    </plurals>
    <plurals name="org_suggest_sub_years">
        <item quantity="one">%1$d shot · over a year old</item>
        <item quantity="other">%1$d shots · over a year old</item>
    </plurals>
    <plurals name="org_suggest_sub_source">
        <item quantity="one">%1$d shot · from %2$s</item>
        <item quantity="other">%1$d shots · from %2$s</item>
    </plurals>
    <plurals name="org_suggest_sub_large">
        <item quantity="one">%1$d photo · listed only, not selected</item>
        <item quantity="other">%1$d photos · listed only, not selected</item>
    </plurals>
    <string name="org_index_ready">Indexed</string>
    <string name="org_index_percent">%1$d%%</string>
    <string name="org_index_running">Indexing</string>
    <string name="org_index_view">View ›</string>
    <string name="org_index_continue">Resume scan ›</string>
    <string name="org_tools_title">Do it yourself</string>
    <string name="org_tools_all">All categories ›</string>
    <string name="org_all_categories_title">All categories</string>
    <string name="org_tile_quick_tidy_sub">Swipe through likely rejects</string>
    <string name="org_tile_month_sub">One month at a time</string>
    <string name="org_tile_more">More categories</string>
    <string name="org_tile_more_sub">Docs · Portraits · Blur</string>
    <string name="org_storage_title">Where space went</string>
    <string name="org_storage_used">%1$s used</string>
    <string name="org_kind_photo">Photos</string>
    <string name="org_kind_video">Videos</string>
    <string name="org_recent_title">Recent</string>
    <string name="org_recent_all">Recent ›</string>
```

- [ ] **Step 2: 简体中文 `values-zh-rCN/strings.xml`**

```xml
    <!-- 整理首页 v3（spec 2026-11-28-organize-home-redesign） -->
    <string name="org_cleanup_safe_label">可安全清理</string>
    <string name="org_cleanup_trust">仅冗余内容 · 30 天内可恢复</string>
    <string name="org_cleanup_empty">没有可安全清理的内容</string>
    <string name="org_suggest_title">清理建议</string>
    <string name="org_suggest_exact_dup">完全重复</string>
    <string name="org_suggest_visual_dup">视觉重复</string>
    <string name="org_suggest_stale">过期截图</string>
    <string name="org_suggest_app_noise">聊天转存</string>
    <string name="org_suggest_large_photo">大文件照片</string>
    <plurals name="org_suggest_sub_groups">
        <item quantity="other">%1$d 组 · 每组保留一张</item>
    </plurals>
    <plurals name="org_suggest_sub_years">
        <item quantity="other">%1$d 张 · 一年以上</item>
    </plurals>
    <plurals name="org_suggest_sub_source">
        <item quantity="other">%1$d 张 · 来自%2$s</item>
    </plurals>
    <plurals name="org_suggest_sub_large">
        <item quantity="other">%1$d 张 · 仅列出，不预选</item>
    </plurals>
    <string name="org_index_ready">索引就绪</string>
    <string name="org_index_percent">%1$d%%</string>
    <string name="org_index_running">索引中</string>
    <string name="org_index_view">查看 ›</string>
    <string name="org_index_continue">继续扫描 ›</string>
    <string name="org_tools_title">自己整理</string>
    <string name="org_tools_all">全部类目 ›</string>
    <string name="org_all_categories_title">全部类目</string>
    <string name="org_tile_quick_tidy_sub">快速过一遍废片</string>
    <string name="org_tile_month_sub">一个月一个月清</string>
    <string name="org_tile_more">更多类目</string>
    <string name="org_tile_more_sub">文档 · 人像 · 模糊</string>
    <string name="org_storage_title">空间去哪了</string>
    <string name="org_storage_used">已用 %1$s</string>
    <string name="org_kind_photo">照片</string>
    <string name="org_kind_video">视频</string>
    <string name="org_recent_title">最近</string>
    <string name="org_recent_all">最近 ›</string>
```

- [ ] **Step 3: 繁体中文 `values-zh-rTW/strings.xml`（同样的键，顺序一致）**

```xml
    <string name="org_cleanup_safe_label">可安全清理</string>
    <string name="org_cleanup_trust">僅冗餘內容 · 30 天內可恢復</string>
    <string name="org_cleanup_empty">沒有可安全清理的內容</string>
    <string name="org_suggest_title">清理建議</string>
    <string name="org_suggest_exact_dup">完全重複</string>
    <string name="org_suggest_visual_dup">視覺重複</string>
    <string name="org_suggest_stale">過期截圖</string>
    <string name="org_suggest_app_noise">聊天轉存</string>
    <string name="org_suggest_large_photo">大型檔案照片</string>
    <plurals name="org_suggest_sub_groups">
        <item quantity="other">%1$d 組 · 每組保留一張</item>
    </plurals>
    <plurals name="org_suggest_sub_years">
        <item quantity="other">%1$d 張 · 一年以上</item>
    </plurals>
    <plurals name="org_suggest_sub_source">
        <item quantity="other">%1$d 張 · 來自%2$s</item>
    </plurals>
    <plurals name="org_suggest_sub_large">
        <item quantity="other">%1$d 張 · 僅列出，不預選</item>
    </plurals>
    <string name="org_index_ready">索引就緒</string>
    <string name="org_index_percent">%1$d%%</string>
    <string name="org_index_running">索引中</string>
    <string name="org_index_view">查看 ›</string>
    <string name="org_index_continue">繼續掃描 ›</string>
    <string name="org_tools_title">自己整理</string>
    <string name="org_tools_all">全部類目 ›</string>
    <string name="org_all_categories_title">全部類目</string>
    <string name="org_tile_quick_tidy_sub">快速過一遍廢片</string>
    <string name="org_tile_month_sub">一個月一個月清</string>
    <string name="org_tile_more">更多類目</string>
    <string name="org_tile_more_sub">文件 · 人像 · 模糊</string>
    <string name="org_storage_title">空間去哪了</string>
    <string name="org_storage_used">已用 %1$s</string>
    <string name="org_kind_photo">照片</string>
    <string name="org_kind_video">影片</string>
    <string name="org_recent_title">最近</string>
    <string name="org_recent_all">最近 ›</string>
```

- [ ] **Step 4: 西班牙语 `values-es/strings.xml`**

```xml
    <string name="org_cleanup_safe_label">Seguro para limpiar</string>
    <string name="org_cleanup_trust">Solo redundancias · recuperable durante 30 días</string>
    <string name="org_cleanup_empty">Aún no hay nada seguro para limpiar</string>
    <string name="org_suggest_title">Sugerencias de limpieza</string>
    <string name="org_suggest_exact_dup">Duplicados exactos</string>
    <string name="org_suggest_visual_dup">Fotos casi iguales</string>
    <string name="org_suggest_stale">Capturas antiguas</string>
    <string name="org_suggest_app_noise">Guardados de chats</string>
    <string name="org_suggest_large_photo">Fotos pesadas</string>
    <plurals name="org_suggest_sub_groups">
        <item quantity="one">%1$d grupo · se conserva una por grupo</item>
        <item quantity="other">%1$d grupos · se conserva una por grupo</item>
    </plurals>
    <plurals name="org_suggest_sub_years">
        <item quantity="one">%1$d captura · de hace más de un año</item>
        <item quantity="other">%1$d capturas · de hace más de un año</item>
    </plurals>
    <plurals name="org_suggest_sub_source">
        <item quantity="one">%1$d foto · de %2$s</item>
        <item quantity="other">%1$d fotos · de %2$s</item>
    </plurals>
    <plurals name="org_suggest_sub_large">
        <item quantity="one">%1$d foto · solo se muestra, no se selecciona</item>
        <item quantity="other">%1$d fotos · solo se muestran, no se seleccionan</item>
    </plurals>
    <string name="org_index_ready">Indexado</string>
    <string name="org_index_percent">%1$d%%</string>
    <string name="org_index_running">Indexando</string>
    <string name="org_index_view">Ver ›</string>
    <string name="org_index_continue">Reanudar escaneo ›</string>
    <string name="org_tools_title">Hazlo tú mismo</string>
    <string name="org_tools_all">Todas las categorías ›</string>
    <string name="org_all_categories_title">Todas las categorías</string>
    <string name="org_tile_quick_tidy_sub">Desliza entre fotos descartables</string>
    <string name="org_tile_month_sub">Mes a mes</string>
    <string name="org_tile_more">Más categorías</string>
    <string name="org_tile_more_sub">Documentos · Retratos · Borroso</string>
    <string name="org_storage_title">Dónde va el espacio</string>
    <string name="org_storage_used">%1$s usados</string>
    <string name="org_kind_photo">Fotos</string>
    <string name="org_kind_video">Vídeos</string>
    <string name="org_recent_title">Reciente</string>
    <string name="org_recent_all">Reciente ›</string>
```

- [ ] **Step 5: 法语 `values-fr/strings.xml`（撇号必须写成 `\'`）**

```xml
    <string name="org_cleanup_safe_label">À supprimer sans risque</string>
    <string name="org_cleanup_trust">Contenu redondant uniquement · restaurable pendant 30 jours</string>
    <string name="org_cleanup_empty">Rien à supprimer sans risque pour l\'instant</string>
    <string name="org_suggest_title">Suggestions de nettoyage</string>
    <string name="org_suggest_exact_dup">Doublons exacts</string>
    <string name="org_suggest_visual_dup">Photos quasi identiques</string>
    <string name="org_suggest_stale">Captures obsolètes</string>
    <string name="org_suggest_app_noise">Images de messagerie</string>
    <string name="org_suggest_large_photo">Photos volumineuses</string>
    <plurals name="org_suggest_sub_groups">
        <item quantity="one">%1$d groupe · une photo conservée par groupe</item>
        <item quantity="other">%1$d groupes · une photo conservée par groupe</item>
    </plurals>
    <plurals name="org_suggest_sub_years">
        <item quantity="one">%1$d capture · de plus d\'un an</item>
        <item quantity="other">%1$d captures · de plus d\'un an</item>
    </plurals>
    <plurals name="org_suggest_sub_source">
        <item quantity="one">%1$d photo · depuis %2$s</item>
        <item quantity="other">%1$d photos · depuis %2$s</item>
    </plurals>
    <plurals name="org_suggest_sub_large">
        <item quantity="one">%1$d photo · listée, non sélectionnée</item>
        <item quantity="other">%1$d photos · listées, non sélectionnées</item>
    </plurals>
    <string name="org_index_ready">Indexé</string>
    <string name="org_index_percent">%1$d%%</string>
    <string name="org_index_running">Indexation</string>
    <string name="org_index_view">Voir ›</string>
    <string name="org_index_continue">Reprendre l\'analyse ›</string>
    <string name="org_tools_title">Faire soi-même</string>
    <string name="org_tools_all">Toutes les catégories ›</string>
    <string name="org_all_categories_title">Toutes les catégories</string>
    <string name="org_tile_quick_tidy_sub">Balaye les photos à éliminer</string>
    <string name="org_tile_month_sub">Mois par mois</string>
    <string name="org_tile_more">Autres catégories</string>
    <string name="org_tile_more_sub">Docs · Portraits · Flou</string>
    <string name="org_storage_title">Où passe l\'espace</string>
    <string name="org_storage_used">%1$s utilisés</string>
    <string name="org_kind_photo">Photos</string>
    <string name="org_kind_video">Vidéos</string>
    <string name="org_recent_title">Récent</string>
    <string name="org_recent_all">Récent ›</string>
```

- [ ] **Step 6: 验证资源可编译、五文件键一致**

Run:
```bash
./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log
for d in values values-zh-rCN values-zh-rTW values-es values-fr; do printf "%-16s new-keys=%s\n" "$d" "$(grep -cE 'name="org_(cleanup|suggest|index|tools|all_categories|tile|storage|kind|recent)' androidApp/src/main/res/$d/strings.xml)"; done
```
Expected: `exit=0`；五个文件都是 `new-keys=29`

- [ ] **Step 7: 提交**

```bash
git add androidApp/src/main/res/values/strings.xml androidApp/src/main/res/values-zh-rCN/strings.xml \
  androidApp/src/main/res/values-zh-rTW/strings.xml androidApp/src/main/res/values-es/strings.xml \
  androidApp/src/main/res/values-fr/strings.xml
git commit -m "feat(organize): 整理首页 v3 文案五语同步

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 5: 页面 token、共用小件、Hero 与清理建议列表

本任务到 Task 9 都是纯 Compose 区块（本仓库 UI 层无 JVM 单测，逻辑全部抽到 Task 2/3 已测的纯函数里；整体在 Task 10 组装、Task 14 真机验证）。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeHubTokens.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubParts.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubHero.kt`

- [ ] **Step 1: 新建 `OrganizeHubTokens.kt`**

```kotlin
package com.mamba.picme.features.gallery.organize

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 整理首页 v3 页面级 token（spec《2026-11-28-organize-home-redesign-design》§5）。
 * 颜色一律取 Material colorScheme 语义色 + 透明度；圆角 / 间距对齐 Ardot 正典帧
 * `organize/hub`（首屏）/ `organize/hub_full`（长页）。
 */
object OrganizeHubTokens {

    /**
     * 卡内次级文字透明度（onSurface × alpha）。onSurfaceVariant 在 surfaceContainer 上
     * 对比度只有约 3.5:1（Light 更低），不用于卡内说明文字。
     */
    const val SECONDARY_TEXT_ALPHA = 0.62f

    /** 进度轨道透明度（onSurface × alpha）。 */
    const val TRACK_ALPHA = 0.12f

    /** 行尾 chevron 透明度。 */
    const val CHEVRON_ALPHA = 0.45f

    /** 区块间距（Hero / 清理建议 / 索引带 / 自己整理 / 空间 / 最近 之间）。 */
    val sectionGap = 20.dp

    /** 区块头与区块内容的间距。 */
    val headerGap = 12.dp

    /** 空间卡图例的项间距（项 = 色点 + 「类别 大小」）；一行放不下的项整体换到下一行，行距见 [legendLineGap]。 */
    val legendItemGap = 14.dp

    /** 空间卡图例换行后的行间距：中文三项单行不出，EN / ES / FR 等长文案语言第二行与第一行的距离（Ardot 英文帧）。 */
    val legendLineGap = 6.dp

    /** 卡片圆角。 */
    val cardCorner = 16.dp

    /** 卡片内边距（Hero / 空间卡等自带内边距的卡；与 [cardCorner] 数值相同但语义独立，勿互相顶替）。 */
    val cardPadding = 16.dp
}

/**
 * 空间叙事数据色（照片 / 视频 / 截图）。镜像 Ardot 变量 chart/blue、color/lavender、
 * chart/orange 的双模同值，iOS 跟随时按 organize.yaml §7 取同一组值。
 */
object OrganizeDataColors {
    val photo = Color(0xFF64B5F6)
    val video = Color(0xFFD0BCFF)
    val screenshot = Color(0xFFFFB74D)
}

/** 卡内次级文字色。 */
@Composable
internal fun organizeSecondaryText(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.SECONDARY_TEXT_ALPHA)

/** 进度轨道色。 */
@Composable
internal fun organizeTrackColor(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.TRACK_ALPHA)
```

- [ ] **Step 2: 新建 `DedupHubParts.kt`**

```kotlin
package com.mamba.picme.features.gallery.dedup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeTrackColor

/** 13sp 说明文字字阶（区块头动作、状态带、图例、来源行数值）。 */
@Composable
internal fun organizeCaptionStyle(): TextStyle =
    MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp)

/** 列表项标题字阶（瓷贴标题、清理建议行标题）：titleMedium 15sp SemiBold。 */
@Composable
internal fun organizeItemTitleStyle(): TextStyle =
    MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

/**
 * 区块头：标题（17sp SemiBold）+ 可选 [trailing] 插槽（标题右侧、动作文字之前的非点击内容，
 * 如空间卡「已用 X」说明）+ 可选右侧动作文字（13sp primary）。
 */
@Composable
internal fun OrganizeHubSectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = organizeCaptionStyle(),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

/** 区块内 1dp 分隔线。 */
@Composable
internal fun OrganizeHubHairline() {
    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

/** 区块卡片容器：surfaceContainer 底 + 16dp 圆角；[contentPadding] 为卡内边距，[verticalArrangement] 为子项排布。 */
@Composable
internal fun OrganizeHubCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 0.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrganizeHubTokens.cardCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/**
 * 细进度条：轨道 onSurface × 0.12、填充 [color]（默认 primary——索引带；空间卡来源行传照片数据色，
 * primary 只留给动作）；[fraction] 截断到 0..1。
 */
@Composable
internal fun OrganizeProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(organizeTrackColor()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(color),
        )
    }
}

/**
 * 封面图：尺寸与圆角由调用方的 [modifier] 给定；[uri] 为空 → 同形 surfaceVariant 占位。
 * Coil 铁律同 OrgPreviewThumb：size(360) + crossfade(false)，防 recycled bitmap 崩溃。
 */
@Composable
internal fun OrganizeCoverImage(uri: String?, modifier: Modifier = Modifier) {
    val placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceVariant)
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (uri != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(uri)
                    .size(360)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                placeholder = placeholder,
                error = placeholder,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}
```

- [ ] **Step 3: 新建 `DedupHubHero.kt`**

```kotlin
package com.mamba.picme.features.gallery.dedup

import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.CleanupSuggestion
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.CleanupSuggestions
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

/** Hero 主数字字阶。 */
private val HERO_NUMBER_SIZE = 36.sp

/** 拼贴最多取几张建议代表图。 */
private const val COLLAGE_SIZE = 3

/**
 * 拼贴画布尺寸（宽 × 高）与单图外框尺寸（外框 68 = 图 64 + 两侧各 2dp 描边）。
 * 画布 = 最后槽位偏移 + 外框：宽 108 = 40 + 68，高 78 = 10 + 68——再小后帧就溢进卡内边距。
 */
private val COLLAGE_WIDTH = 108.dp
private val COLLAGE_HEIGHT = 78.dp
private val COLLAGE_FRAME_SIZE = 68.dp

/** 拼贴各槽位相对画布左上角的偏移：后 / 中 / 前。 */
private val COLLAGE_OFFSETS = listOf(40.dp to 10.dp, 20.dp to 5.dp, 0.dp to 0.dp)

/**
 * Hero（整理首页 v3）：可安全清理 + 大数字 + 信任副文 + 建议代表图拼贴；
 * 没有可清理内容 → 一行空结果文案（主按钮随 M2 接线，本批不渲染）。
 */
@Composable
internal fun OrganizeHubHero(suggestions: CleanupSuggestions) {
    OrganizeHubCard(contentPadding = OrganizeHubTokens.cardPadding) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.org_cleanup_safe_label),
                    style = organizeCaptionStyle(),
                    color = organizeSecondaryText(),
                )
                if (suggestions.totalBytes > 0L) {
                    Text(
                        text = formatBytes(suggestions.totalBytes),
                        style = TextStyle(
                            fontSize = HERO_NUMBER_SIZE,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.org_cleanup_trust),
                        style = MaterialTheme.typography.bodySmall,
                        color = organizeSecondaryText(),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.org_cleanup_empty),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            val coverUris = suggestions.rows
                .mapNotNull { row -> row.coverUri }
                .distinct()
                .take(COLLAGE_SIZE)
            if (coverUris.isNotEmpty()) {
                CleanupCollage(coverUris = coverUris)
            }
        }
    }
}

/** 建议代表图叠放拼贴：后图在下、前图在上；每张带 2dp 卡底色外框，叠放处自然留缝。 */
@Composable
private fun CleanupCollage(coverUris: List<String>) {
    val frameColor = MaterialTheme.colorScheme.surfaceContainer
    Box(modifier = Modifier.size(COLLAGE_WIDTH, COLLAGE_HEIGHT)) {
        // 不足三张时靠前摆放：1 张 = 前位，2 张 = 中位 + 前位
        val firstSlot = COLLAGE_SIZE - coverUris.size
        coverUris.forEachIndexed { index, uri ->
            val slot = COLLAGE_OFFSETS[firstSlot + index]
            Box(
                modifier = Modifier
                    .offset(x = slot.first, y = slot.second)
                    .size(COLLAGE_FRAME_SIZE)
                    .border(2.dp, frameColor, RoundedCornerShape(13.dp))
                    .padding(2.dp),
            ) {
                OrganizeCoverImage(
                    uri = uri,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
        }
    }
}

/** 清理建议列表：按把握度排序的缩略图行；零行不渲染。 */
@Composable
internal fun CleanupSuggestionsSection(
    suggestions: CleanupSuggestions,
    onOpenTarget: (CleanupSuggestionTarget) -> Unit,
) {
    if (suggestions.rows.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap)) {
        OrganizeHubSectionHeader(title = stringResource(R.string.org_suggest_title))
        OrganizeHubCard {
            suggestions.rows.forEachIndexed { index, suggestion ->
                if (index > 0) {
                    OrganizeHubHairline()
                }
                SuggestionRow(
                    suggestion = suggestion,
                    onClick = { onOpenTarget(suggestion.target) },
                )
            }
        }
    }
}

@Composable
private fun SuggestionRow(suggestion: CleanupSuggestion, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OrganizeCoverImage(
            uri = suggestion.coverUri,
            modifier = Modifier
                .size(56.dp, 44.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(suggestionTitleRes(suggestion.kind)),
                style = organizeItemTitleStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = suggestionSubtitle(suggestion),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            // 预选行显示计入 Hero 的可释放量（displayBytes = bytes），仅列出（未预选）行显示潜在量
            // （displayBytes = potentialBytes）：Hero = 预选行显示值之和，列表与 Hero 逐行对账
            text = formatBytes(suggestion.displayBytes),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            // 「仅列出」行（如大文件照片）数值用次级色：不计入 Hero
            color = if (suggestion.preselected) {
                MaterialTheme.colorScheme.primary
            } else {
                organizeSecondaryText()
            },
        )
    }
}

@StringRes
private fun suggestionTitleRes(kind: CleanupSuggestionKind): Int = when (kind) {
    CleanupSuggestionKind.EXACT_DUP -> R.string.org_suggest_exact_dup
    CleanupSuggestionKind.VISUAL_DUP -> R.string.org_suggest_visual_dup
    CleanupSuggestionKind.STALE_SCREENSHOT -> R.string.org_suggest_stale
    CleanupSuggestionKind.APP_NOISE -> R.string.org_suggest_app_noise
    CleanupSuggestionKind.LARGE_PHOTO -> R.string.org_suggest_large_photo
}

@Composable
private fun suggestionSubtitle(suggestion: CleanupSuggestion): String = when (suggestion.kind) {
    CleanupSuggestionKind.EXACT_DUP,
    CleanupSuggestionKind.VISUAL_DUP,
    -> pluralStringResource(
        R.plurals.org_suggest_sub_groups, suggestion.count, suggestion.count,
    )

    CleanupSuggestionKind.STALE_SCREENSHOT -> pluralStringResource(
        R.plurals.org_suggest_sub_years, suggestion.count, suggestion.count,
    )

    // 来源名先在 map（inline lambda）里解析再 join：joinToString 的 transform 不是 @Composable 上下文，
    // 编译器拒绝在其中调用 stringResource
    CleanupSuggestionKind.APP_NOISE -> {
        val sourceNames = suggestion.sources
            .map { source -> stringResource(appSourceLabelRes(source)) }
            .joinToString(" / ")
        pluralStringResource(
            R.plurals.org_suggest_sub_source,
            suggestion.count,
            suggestion.count,
            sourceNames,
        )
    }

    CleanupSuggestionKind.LARGE_PHOTO -> pluralStringResource(
        R.plurals.org_suggest_sub_large, suggestion.count, suggestion.count,
    )
}
```

- [ ] **Step 4: 编译 + 质量**

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |^w: .*(DedupHubHero|DedupHubParts|OrganizeHubTokens)|BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`，三个新文件无 warning

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "DedupHub|OrganizeHubTokens|BUILD" /tmp/lint.log | head -20`
Expected: `exit=0`，`BUILD SUCCESSFUL`；若报未使用 import，`ktlintFormat` 已自动移除，复查 `git diff` 后保留其修改

- [ ] **Step 5: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeHubTokens.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubParts.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubHero.kt
git commit -m "feat(organize): 首页 token/共用小件 + Hero 与清理建议列表

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 6: 索引就绪度状态带

与扫描 Tab 成果面板的环同一个总进度（`LibraryCompletion`）。无活跃会话时 Service 流为 null，本地按同公式从库统计构造一次。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubIndexStrip.kt`

- [ ] **Step 1: 新建 `DedupHubIndexStrip.kt`**

```kotlin
package com.mamba.picme.features.gallery.dedup

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.domain.organize.IndexReadiness
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.tag.scan.LibraryCompletion
import com.mamba.picme.domain.tag.scan.TagScanOrchestrator
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import kotlinx.coroutines.CancellationException

private const val TAG = "PoLang:OrganizeHub"

/** 状态带圆角与内边距。 */
private val STRIP_CORNER = 12.dp
private val STRIP_PADDING_H = 14.dp
private val STRIP_PADDING_V = 12.dp
private val STRIP_LABEL_GAP = 4.dp

/** 标签行（标签 + 百分比）至多占状态带内容宽度的比例：长语言 + 大字号下进度轨不会被挤到 0。 */
private const val LABEL_MAX_WIDTH_FRACTION = 0.5f

/**
 * 最近一次非空 Service 完成度的记忆容器。普通容器而非 State：只在 composition 内读写，写入不触发重组。
 */
private class ServiceCompletionMemory {
    var last: LibraryCompletion? = null
}

/**
 * 索引就绪度数据获取（与渲染分离）：
 * - Service 流有值（扫描会话活跃）→ 直接用；无值 → 本地按同公式读库（同扫描页口径，仅传输不同），
 *   只在进页与扫描起止时取一次，不轮询。Service 接管期间作废旧的本地读数（那是扫描前口径）。
 * - 扫描结束 Service 流落回 null 的瞬间本地读数尚未到达：先顶上最近一次 Service 值——
 *   状态带不闪没，也不闪回扫描前的旧百分比；本地读数到了再切换。
 * - 读库的取消异常与 Error 照常上抛（不吞），真实失败记日志并按「不渲染」降级。
 */
@Composable
private fun rememberIndexReadiness(): IndexReadiness? {
    val context = LocalContext.current
    val app = context.applicationContext as PoLangApplication
    val libraryCompletion by app.container.tagGenerationLibraryCompletion.collectAsState()
    val isScanning by app.container.tagGenerationIsScanning.collectAsState()
    val hasServiceCompletion = libraryCompletion != null
    var localCompletion by remember { mutableStateOf<LibraryCompletion?>(null) }
    LaunchedEffect(hasServiceCompletion, isScanning) {
        localCompletion = if (hasServiceCompletion) null else readLocalCompletion(context)
    }
    val serviceMemory = remember { ServiceCompletionMemory() }
    if (libraryCompletion != null) {
        serviceMemory.last = libraryCompletion
    }
    val completion = libraryCompletion ?: localCompletion ?: serviceMemory.last
    return completion?.let { value ->
        OrganizeHubProjections.indexReadinessOf(
            percent = value.percentRounded(),
            scanning = isScanning,
            totalPhotos = value.totalPhotos,
        )
    }
}

/** 本地读库构造完成度；取消异常与 Error（OOM / 栈溢出等不该被降级吞掉的严重错误）上抛，真实失败记日志返回 null。 */
private suspend fun readLocalCompletion(context: Context): LibraryCompletion? =
    runCatching { TagScanOrchestrator.getDbStats(AppDatabase.getDatabase(context)) }
        .onFailure { error ->
            if (error is CancellationException || error is Error) throw error
            Logger.w(TAG, "index readiness stats failed", error)
        }
        .getOrNull()
        ?.let { stats ->
            LibraryCompletion(
                totalPhotos = stats.photoCount,
                remainingPass1 = stats.remainingForPass1,
                remainingPass3 = stats.remainingForPass3,
            )
        }

/**
 * 标签行：标签（13sp 次级）+ 百分比（13sp SemiBold primary；spec §5.4 不烘进标签文案）。
 * 让位顺序：百分比不带 weight 先量、永远完整；标签 weight(1f, fill = false) 在余宽内按需取宽，
 * 宽度不够时标签先省略——fill = false 使标签不足余宽时不撑满，百分比仍紧贴其后。
 */
@Composable
private fun IndexStripLabel(readiness: IndexReadiness, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(STRIP_LABEL_GAP),
    ) {
        Text(
            text = stringResource(
                if (readiness is IndexReadiness.Running) {
                    R.string.org_index_running
                } else {
                    R.string.org_index_ready
                },
            ),
            style = organizeCaptionStyle(),
            color = organizeSecondaryText(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = stringResource(R.string.org_index_percent, readiness.percent),
            style = organizeCaptionStyle().copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 索引就绪度状态带（整理首页 v3）：进行中 →「索引中 X%」+「查看」；未完成且空闲 →「索引就绪 X%」+「继续扫描」；
 * 索引完成或库为空不渲染。点击切到扫描 Tab（[onOpenScan]）。数据获取见 [rememberIndexReadiness]。
 */
@Composable
internal fun IndexReadinessStrip(onOpenScan: () -> Unit) {
    val readiness = rememberIndexReadiness()
    if (readiness == null) return
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(STRIP_CORNER))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onOpenScan)
            .padding(horizontal = STRIP_PADDING_H, vertical = STRIP_PADDING_V),
    ) {
        // 标签行按需取宽、至多一半内容宽，进度轨吃掉剩余：不用 weight(fill = false)——
        // 它把未用的份额空在行尾（fill 的轨道吃不到），默认设置下动作文字就不再贴右缘
        val labelMaxWidth = maxWidth * LABEL_MAX_WIDTH_FRACTION
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IndexStripLabel(readiness = readiness, modifier = Modifier.widthIn(max = labelMaxWidth))
            OrganizeProgressBar(
                fraction = readiness.percent / OrganizeHubProjections.COMPLETE_PERCENT.toFloat(),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    if (readiness is IndexReadiness.Running) R.string.org_index_view else R.string.org_index_continue,
                ),
                style = organizeCaptionStyle().copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
```

- [ ] **Step 2: 编译 + 质量**

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "DedupHubIndexStrip|BUILD" /tmp/lint.log | head -10`
Expected: `exit=0`，`BUILD SUCCESSFUL`

- [ ] **Step 3: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubIndexStrip.kt
git commit -m "feat(organize): 索引就绪度状态带

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 7: 自己整理瓷贴网格 + 月份封面

`SwipeMonth` 增封面 uri（该月最新一张），供「滑动整理」「按月回顾」两格封面；月份选择对话框从旧按钮里抽出。

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/swipe/SwipeMonths.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/swipe/SwipeMonthsTest.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubTiles.kt`

- [ ] **Step 1: 写失败测试**

`SwipeMonthsTest` 第一个用例 `availableMonths groups by local month, photos only, newest first` 的期望值改为带封面（数据类新增字段后等值比较需覆盖新字段），并在类末尾追加一个用例：

```kotlin
        assertEquals(
            listOf(
                SwipeMonth(2026, 11, 2, coverUri = "content://media/external/b"),
                SwipeMonth(2026, 9, 1, coverUri = "content://media/external/c"),
                SwipeMonth(2025, 12, 1, coverUri = "content://media/external/d"),
            ),
            months,
        )
```

```kotlin
package com.mamba.picme.domain.swipe

import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class SwipeMonthsTest {

    private fun msOf(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            clear(); set(year, month - 1, day)
        }.timeInMillis

    /** [uri] 为短名，拼成真实 content uri（封面断言用）。 */
    private fun item(
        uri: String,
        captureDate: Long,
        isVideo: Boolean = false,
        relativePath: String? = null,
    ) = OrganizeItem(
        uri = "content://media/external/$uri",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = 1_000_000L,
        relativePath = relativePath,
        ocrText = null,
        pixelArea = null,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
    )

    @Test
    fun `availableMonths groups by local month, photos only, newest first`() {
        val items = listOf(
            item("a", msOf(2026, 11, 3)),
            item("b", msOf(2026, 11, 18)),
            item("c", msOf(2026, 9, 1)),
            item("d", msOf(2025, 12, 31)),
            item("v", msOf(2026, 11, 5), isVideo = true), // 视频不计
        )
        val months = SwipeMonths.availableMonths(items)
        assertEquals(
            listOf(
                SwipeMonth(2026, 11, 2, coverUri = "content://media/external/b"),
                SwipeMonth(2026, 9, 1, coverUri = "content://media/external/c"),
                SwipeMonth(2025, 12, 1, coverUri = "content://media/external/d"),
            ),
            months,
        )
    }

    @Test
    fun `rangeOf december rolls into january of next year`() {
        val (start, end) = SwipeMonths.rangeOf(2025, 12)
        assertEquals(msOf(2025, 12, 1), start)
        assertEquals(msOf(2026, 1, 1), end)
    }

    @Test
    fun `rangeContaining returns the month of the given instant`() {
        val (start, end) = SwipeMonths.rangeContaining(msOf(2026, 11, 19))
        assertEquals(msOf(2026, 11, 1), start)
        assertEquals(msOf(2026, 12, 1), end)
    }

    @Test
    fun `month cover is the newest photo of that month, videos never win`() {
        val items = listOf(
            item("older", msOf(2026, 11, 3)),
            item("newer", msOf(2026, 11, 18)),
            item("newest-video", msOf(2026, 11, 25), isVideo = true),
        )
        assertEquals("content://media/external/newer", SwipeMonths.availableMonths(items).single().coverUri)
    }

    @Test
    fun `cover tie on identical capture date resolves by uri`() {
        val sameInstant = msOf(2026, 11, 18)
        val items = listOf(
            item("tie-b", sameInstant),
            item("tie-a", sameInstant),
            item("earlier", msOf(2026, 11, 3)),
        )
        // 拍摄时间戳（毫秒）完全相同 → uri 字典序最小者当封面（与 OrganizeHubProjections.newestPhotoUri
        // 同一口径，滑动整理封面与月份封面并列时取到同一张）；日期不同仍以日期优先
        assertEquals("content://media/external/tie-a", SwipeMonths.availableMonths(items).single().coverUri)
    }

    @Test
    fun `month cover skips screenshots, a screenshot-only month has no cover but still counts`() {
        val items = listOf(
            item("shot", msOf(2026, 11, 25), relativePath = "Pictures/Screenshots/shot.png"),
            item("photo", msOf(2026, 11, 18), relativePath = "DCIM/Camera/a.jpg"),
            item("shot-only", msOf(2026, 10, 3), relativePath = "Pictures/Screenshots/b.png"),
        )
        // 「按月回顾」瓷贴封面与 newestPhotoUri 同源：截图（常为暗色应用截图）不当封面
        val months = SwipeMonths.availableMonths(items)
        assertEquals(
            listOf(
                SwipeMonth(2026, 11, 2, coverUri = "content://media/external/photo"),
                SwipeMonth(2026, 10, 1, coverUri = null),
            ),
            months,
        )
    }

    @Test
    fun `undated items and empty input yield no months`() {
        assertEquals(emptyList<SwipeMonth>(), SwipeMonths.availableMonths(emptyList()))
        assertEquals(
            emptyList<SwipeMonth>(),
            SwipeMonths.availableMonths(listOf(item("unknown", 0L), item("negative", -1L))),
        )
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.swipe.SwipeMonthsTest" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "Unresolved reference|Cannot find a parameter|FAILED|BUILD" /tmp/test.log | head -5`
Expected: `exit=1`，`Cannot find a parameter named 'coverUri'`

- [ ] **Step 3: 实现 `SwipeMonths.kt`**

把文件里的 `data class SwipeMonth(...)` 与 `availableMonths` 替换为：

```kotlin
/**
 * 月份桶（captureDate 本地时区聚合；month 取 1..12），供 hub「按月回顾」入口与建队过滤。
 * [coverUri] = 该月最新一张照片，供整理首页瓷贴封面。
 */
data class SwipeMonth(
    val year: Int,
    val month: Int,
    val count: Int,
    val coverUri: String? = null,
)
```

```kotlin
package com.mamba.picme.domain.swipe

import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.organize.OrganizeItem
import java.util.Calendar

/**
 * 月份桶（captureDate 本地时区聚合；month 取 1..12），供 hub「按月回顾」入口与建队过滤。
 * [coverUri] = 该月最新一张**非截图**照片，供整理首页「按月回顾」瓷贴封面（整月只有截图时为 null，见 [SwipeMonths.availableMonths]）。
 */
data class SwipeMonth(
    val year: Int,
    val month: Int,
    val count: Int,
    val coverUri: String? = null,
)

object SwipeMonths {

    /**
     * 可用月份（与建队同口径只统计非视频媒体），新→旧；封面 = 该月拍摄时间最新的一张非截图照片——
     * 口径与 [OrganizeHubProjections.newestPhotoUri] 同源（忽略截图；拍摄时间戳完全相同取 uri 字典序最小者），
     * 不是按「日」粒度。整月只有截图时 [SwipeMonth.coverUri] 为 null（月份仍计入，瓷贴出占位）。
     */
    fun availableMonths(items: List<OrganizeItem>): List<SwipeMonth> {
        val cal = Calendar.getInstance()
        return items
            .filter { item -> !item.isVideo && item.captureDate > 0L }
            .groupBy { item ->
                cal.timeInMillis = item.captureDate
                cal.get(Calendar.YEAR) * 100 + (cal.get(Calendar.MONTH) + 1)
            }
            .map { (yearMonth, members) ->
                SwipeMonth(
                    year = yearMonth / 100,
                    month = yearMonth % 100,
                    count = members.size,
                    coverUri = OrganizeHubProjections.newestPhotoUri(members),
                )
            }
            .sortedWith(compareByDescending<SwipeMonth> { month -> month.year }
                .thenByDescending { month -> month.month })
    }

    /** 月份起点毫秒（本地时区，含）。 */
    fun startMsOf(year: Int, month: Int): Long =
        Calendar.getInstance().apply {
            clear(); set(year, month - 1, 1)
        }.timeInMillis

    /** 月份区间 [start, end)（本地时区，12 月跨年 rollover）。 */
    fun rangeOf(year: Int, month: Int): Pair<Long, Long> {
        val start = startMsOf(year, month)
        val end = if (month == 12) startMsOf(year + 1, 1) else startMsOf(year, month + 1)
        return start to end
    }

    /** 包含指定时刻的月份区间。 */
    fun rangeContaining(ms: Long): Pair<Long, Long> {
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        return rangeOf(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.swipe.*" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "FAILED|BUILD" /tmp/test.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

- [ ] **Step 5: 新建 `DedupHubTiles.kt`**

```kotlin
package com.mamba.picme.features.gallery.dedup

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage
import com.mamba.picme.domain.swipe.SwipeMonth
import com.mamba.picme.domain.swipe.SwipeMonths
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeCategoryIcon
import com.mamba.picme.features.gallery.organize.organizeCategoryLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import com.mamba.picme.features.gallery.swipe.swipeMonthLabel

/** 瓷贴封面高度、网格列数、灰底图标封面的图标尺寸。 */
private val TILE_COVER_HEIGHT = 76.dp
private const val TILE_COLUMNS = 2
private val TILE_ICON_SIZE = 28.dp

/**
 * 自己整理：2 列封面瓷贴；末行单格通栏（「更多类目」补位成偶数）。
 * 同行两格等高：行高取本行最高瓷贴的 min intrinsic，矮的一格 fillMaxHeight 拉齐（底色 / 圆角随之外框铺满，
 * 文字块仍紧贴封面顶对齐，下方留空——同 Ardot 英文帧）；中文标题都单行、各行本就同高，版式零变化。
 */
@Composable
internal fun OrganizeTileGrid(tiles: List<OrganizeTile>, onOpenTile: (OrganizeTile) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(TILE_COLUMNS).forEach { rowTiles ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowTiles.forEach { tile ->
                    OrganizeTileView(
                        tile = tile,
                        onClick = { onOpenTile(tile) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/** 单格瓷贴：封面 + 文字块（标题最多两行——长文案语言如 EN「Screenshots & recordings」才放得下；副文恒单行）。 */
@Composable
private fun OrganizeTileView(tile: OrganizeTile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(OrganizeHubTokens.cardCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick),
    ) {
        TileCover(tile)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(tileTitleRes(tile)),
                style = organizeItemTitleStyle(),
                // 两行封顶（长文案语言），仍超出省略号；中文标题全部单行不受影响
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tileSubtitle(tile),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TileCover(tile: OrganizeTile) {
    val coverModifier = Modifier
        .fillMaxWidth()
        .height(TILE_COVER_HEIGHT)
    when (tile) {
        is OrganizeTile.Action -> OrganizeCoverImage(uri = tile.coverUri, modifier = coverModifier)
        is OrganizeTile.Category -> {
            if (tile.card.coverage == SignalCoverage.NEEDS_SCAN) {
                TileIconCover(icon = organizeCategoryIcon(tile.card.category), modifier = coverModifier)
            } else {
                OrganizeCoverImage(uri = tile.card.previewUris.firstOrNull(), modifier = coverModifier)
            }
        }
        // 「更多类目」是泛指，不用某一具体类目（如文档）的图标，改用中性类目字形（spec §5.5）。
        OrganizeTile.More -> TileIconCover(icon = Icons.Rounded.Category, modifier = coverModifier)
    }
}

/** 灰底图标封面（需先扫描的类目 / 更多类目）。 */
@Composable
private fun TileIconCover(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = organizeSecondaryText(),
            modifier = Modifier.size(TILE_ICON_SIZE),
        )
    }
}

@StringRes
private fun tileTitleRes(tile: OrganizeTile): Int = when (tile) {
    is OrganizeTile.Action -> when (tile.kind) {
        OrganizeTileAction.QUICK_TIDY -> R.string.org_quick_tidy
        OrganizeTileAction.MONTH_REVIEW -> R.string.swipe_month_entry
    }
    is OrganizeTile.Category -> organizeCategoryLabelRes(tile.card.category)
    OrganizeTile.More -> R.string.org_tile_more
}

@Composable
private fun tileSubtitle(tile: OrganizeTile): String = when (tile) {
    is OrganizeTile.Action -> stringResource(
        if (tile.kind == OrganizeTileAction.QUICK_TIDY) {
            R.string.org_tile_quick_tidy_sub
        } else {
            R.string.org_tile_month_sub
        },
    )

    is OrganizeTile.Category -> if (tile.card.coverage == SignalCoverage.NEEDS_SCAN) {
        stringResource(R.string.org_needs_scan)
    } else {
        stringResource(
            R.string.org_cat_meta,
            tile.card.totalCount,
            formatBytes(tile.card.totalBytes),
        )
    }

    // 副文 = 其余类目的短名串联（专用文案 org_tile_more_sub）：真机上完整类目名串联
    // 「文档与票据 · 低质量人像 · …」单行截断，改用可整行放下的短标签。
    // 短标签清单 = 六大类目中不在首页瓷贴里的那几个，即 OrganizeHubProjections.TILE_CATEGORIES
    // 在 OrganizeCategory 全集里的补集（现为 文档 · 人像 · 模糊，由 OrganizeHubProjectionsTest 钉死）；
    // TILE_CATEGORIES 增删时本键的五语文案必须同步改
    OrganizeTile.More -> stringResource(R.string.org_tile_more_sub)
}

/**
 * 月份选择对话框（原「按月回顾」OutlinedButton 的弹窗部分，文案与行为零改动）。
 * 选中 → [onPick] 带月份起点进滑动整理按月建队。
 */
@Composable
internal fun SwipeMonthPickerDialog(
    swipeMonths: List<SwipeMonth>,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.swipe_month_pick_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                swipeMonths.forEach { month ->
                    Text(
                        text = swipeMonthLabel(month.year, month.month) +
                            " · " + pluralStringResource(
                                R.plurals.swipe_month_photos, month.count, month.count,
                            ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onPick(SwipeMonths.startMsOf(month.year, month.month))
                            }
                            .padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
```

- [ ] **Step 6: 编译 + 质量**

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "DedupHubTiles|SwipeMonths|BUILD" /tmp/lint.log | head -10`
Expected: `exit=0`，`BUILD SUCCESSFUL`

- [ ] **Step 7: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/swipe/SwipeMonths.kt \
  androidApp/src/test/java/com/mamba/picme/domain/swipe/SwipeMonthsTest.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubTiles.kt
git commit -m "feat(organize): 自己整理封面瓷贴网格 + 月份封面

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 8: 空间去哪了卡

把现有存储叙事区（纯文字总账行 + 文字建议行）改成「堆叠条 + 图例 + 来源 Top3 行 + 可展开来源列表 + 新鲜度脚注」。两条文字建议行上移并入清理建议（Task 5），这里不再重复。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubStorage.kt`

- [ ] **Step 1: 新建 `DedupHubStorage.kt`**

```kotlin
package com.mamba.picme.features.gallery.dedup

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.core.common.FormatBytes
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.organize.SourceLedger
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.features.gallery.organize.OrganizeDataColors
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.appSourceIcon
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import com.mamba.picme.service.dedup.DedupScanService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 空间卡来源账 Top3 规则的唯一常量：来源行展示条数（bytes 降序截断，不含 OTHER）
 * 与「查看全部来源」入口阈值（来源总数 > N 才出，见 [shouldShowSourceListEntry]）共用。
 */
private const val SOURCE_TOP_N = 3

/** 来源行数值列宽（固定宽，防长数值挤压进度条）。 */
private val SOURCE_VALUE_WIDTH = 76.dp

/** 堆叠条与图例尺寸。 */
private val STORAGE_BAR_HEIGHT = 10.dp
private val STORAGE_BAR_CORNER = 5.dp
private val LEGEND_DOT_SIZE = 6.dp

/** 来源列表块「滚入视口」等待挂载的上限（毫秒）：正常下一帧重组即挂上；超时 = 空间卡已不在组合中。 */
private const val SOURCES_REVEAL_TIMEOUT_MS = 1_000L

/**
 * 来源列表块的滚动请求：清理建议「聊天转存」行 → 展开来源列表并把该块滚入视口。
 * [BringIntoViewRequester] 只在来源列表块组合期间挂在布局节点上（[attach] 由列表块内的
 * DisposableEffect 调用，离开组合自动复位）。[bringIntoView] 先等挂载再滚：展开态刚写入时列表块要到
 * 下一帧重组才出现，此时直接滚会抛 IllegalStateException（requester 未挂载）；空间卡不渲染（hub 未加载 /
 * 投影降级）时等不到挂载，超时后静默放弃。requester 不对外暴露，滚动必经 [bringIntoView]，守卫不可绕过。
 */
internal class SourcesListScroll {
    private val requester = BringIntoViewRequester()
    private val attached = MutableStateFlow(false)

    /** 来源列表块的 Modifier：requester 挂在列表块而非区块根——用户落到 IM 来源行，不是卡片脚注。 */
    val listModifier: Modifier = Modifier.bringIntoViewRequester(requester)

    /** 由来源列表块内的 DisposableEffect 调用：列表块进入组合 = requester 已挂到布局节点。 */
    fun attach() {
        attached.value = true
    }

    /** 同一 DisposableEffect 的 onDispose 调用：列表块离开组合，requester 随之卸载，复位。 */
    fun detach() {
        attached.value = false
    }

    /** 把来源列表块滚入视口；调用方先写展开态。等不到挂载（见类注释）则超时静默放弃。 */
    suspend fun bringIntoView() {
        val attachedInTime = withTimeoutOrNull(SOURCES_REVEAL_TIMEOUT_MS) {
            attached.first { isAttached -> isAttached }
        }
        if (attachedInTime == true) requester.bringIntoView()
    }
}

/** 堆叠条的一段 / 图例的一项：颜色 + 文案 + 字节。 */
private data class StorageSegment(val color: Color, val labelRes: Int, val bytes: Long)

/** 堆叠条与图例共用的三段清单：取 [StorageStory] 的互斥三段（口径归领域层），字节为 0 的段不出。 */
private fun storageSegmentsOf(story: StorageStory): List<StorageSegment> = listOf(
    StorageSegment(OrganizeDataColors.photo, R.string.org_kind_photo, story.photoPartBytes),
    StorageSegment(OrganizeDataColors.video, R.string.org_kind_video, story.videoPartBytes),
    StorageSegment(OrganizeDataColors.screenshot, R.string.org_source_screenshots, story.screenshotPartBytes),
).filter { segment -> segment.bytes > 0L }

/**
 * 空间去哪了（整理首页 v3）：堆叠条（照片 / 视频 / 截图，互斥三段）+ 图例 + 来源 Top3 行 +
 * 「查看全部来源」展开完整来源列表 + 新鲜度脚注。视频只统计不出建议（口径见 StorageStory）。
 * [sourcesExpanded] 由调用方持有（清理建议「聊天转存」行与本卡开关共用同一展开态）。
 * [sourcesScroll] 只作用于展开后的来源列表块（小标题 + 全部来源行）：清理建议「聊天转存」行经它把
 * 列表块滚入视口，用户落到 IM 来源行而不是卡片脚注；区块根不收 modifier。
 */
@Composable
internal fun OrganizeStorageSection(
    story: StorageStory,
    preAnalysisRanAt: Long,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
    onOpenSource: (AppSource) -> Unit,
    onAnalyzeNow: () -> Unit,
    sourcesScroll: SourcesListScroll,
) {
    val segments = storageSegmentsOf(story)
    Column(verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap)) {
        OrganizeHubSectionHeader(
            title = stringResource(R.string.org_storage_title),
            trailing = {
                // 「已用 X」钉在 story 总账（含截图），不随三段互斥口径变
                Text(
                    text = stringResource(R.string.org_storage_used, FormatBytes.format(story.totalBytes)),
                    style = organizeCaptionStyle(),
                    color = organizeSecondaryText(),
                )
            },
        )
        OrganizeHubCard(
            contentPadding = OrganizeHubTokens.cardPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 三段全为 0（所有尺寸未知）：堆叠条与图例整体不出，不留空条 + 分隔线
            if (segments.isNotEmpty()) {
                StorageBar(segments)
                StorageLegend(segments)
                OrganizeHubHairline()
            }
            StorageSources(story = story, onOpenSource = onOpenSource)
            SourcesToggle(story = story, sourcesExpanded = sourcesExpanded, onToggleSources = onToggleSources)
            if (sourcesExpanded) {
                // 列表块进入组合 = requester 已挂到布局节点（展开请求的滚动等的就是这一刻），离开组合复位。
                // 列表块独立成 Column 以承接 modifier；行距沿用卡内 12dp，视觉与拆出前零差异
                DisposableEffect(sourcesScroll) {
                    sourcesScroll.attach()
                    onDispose { sourcesScroll.detach() }
                }
                Column(
                    modifier = sourcesScroll.listModifier,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.org_sources_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = organizeSecondaryText(),
                    )
                    story.sourceLedgers.forEach { ledger ->
                        SourceLedgerRow(ledger = ledger, onOpenSource = onOpenSource)
                    }
                }
            }
            OrganizeHubHairline()
            FreshnessRow(preAnalysisRanAt = preAnalysisRanAt, onAnalyzeNow = onAnalyzeNow)
        }
    }
}

/** 堆叠条：互斥三段按字节占比分段（占比为 0 的段不在清单里，自然不出）。 */
@Composable
private fun StorageBar(segments: List<StorageSegment>) {
    // 清单内每段字节 > 0 → 总和 > 0，shares 与 segments 同序同长，无需再判 0 占比
    val shares = OrganizeHubProjections.sharesOf(segments.map { segment -> segment.bytes })
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(STORAGE_BAR_HEIGHT),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segments.forEachIndexed { index, segment ->
            Box(
                modifier = Modifier
                    .weight(shares[index])
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(STORAGE_BAR_CORNER))
                    .background(segment.color),
            )
        }
    }
}

/**
 * 图例：色点 + 「类别 大小」，与堆叠条同一清单。FlowRow 按项折行（项间距 / 行距取 OrganizeHubTokens）：
 * EN / ES / FR 等长文案语言三项一行放不下时，放不下的项整体换到下一行（Ardot 英文正典帧即两行），中文仍单行；
 * 每项 maxLines 1 + 省略号只作兜底（单项本身比整行宽时才触发）。
 */
@Composable
private fun StorageLegend(segments: List<StorageSegment>) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OrganizeHubTokens.legendItemGap),
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.legendLineGap),
    ) {
        segments.forEach { segment ->
            LegendItem(color = segment.color, labelRes = segment.labelRes, bytes = segment.bytes)
        }
    }
}

@Composable
private fun LegendItem(color: Color, labelRes: Int, bytes: Long) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(LEGEND_DOT_SIZE)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = stringResource(labelRes) + " " + FormatBytes.format(bytes),
            style = organizeCaptionStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 来源 Top3 行（不含 OTHER；空则不出）。进度条长度相对第一名的字节数。 */
@Composable
private fun StorageSources(story: StorageStory, onOpenSource: (AppSource) -> Unit) {
    val named = story.sourceLedgers
        .filter { ledger -> ledger.source != AppSource.OTHER }
        .take(SOURCE_TOP_N)
    if (named.isEmpty()) return
    val maxBytes = named.maxOf { ledger -> ledger.bytes }.coerceAtLeast(1L)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        named.forEach { ledger ->
            SourceBarRow(
                ledger = ledger,
                fraction = ledger.bytes.toFloat() / maxBytes,
                onClick = { onOpenSource(ledger.source) },
            )
        }
    }
}

/**
 * 「查看全部来源 / 收起」入口：来源种类 > 3 才出（含 OTHER——完整列表是 OTHER 的唯一入口）；
 * 已展开时恒出——清理建议「聊天转存」行会把 [sourcesExpanded] 置真，来源 ≤ 3 时若没有开关就收不回来。
 */
@Composable
private fun SourcesToggle(
    story: StorageStory,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
) {
    val visible = sourcesExpanded || shouldShowSourceListEntry(story.sourceLedgers)
    if (!visible) return
    Text(
        text = stringResource(
            if (sourcesExpanded) R.string.org_sources_collapse else R.string.org_sources_view_all,
        ),
        style = organizeCaptionStyle(),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggleSources)
            .padding(vertical = 4.dp),
    )
}

/** 来源行：来源名 + 迷你进度条 + 数值（右对齐，定宽单行），整行可点进来源详情页。 */
@Composable
private fun SourceBarRow(ledger: SourceLedger, fraction: Float, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text = stringResource(appSourceLabelRes(ledger.source)), style = MaterialTheme.typography.bodyMedium)
        OrganizeProgressBar(
            fraction = fraction,
            // 迷你条填充用照片数据色（与堆叠条 / 图例同一组数据色，对齐 Ardot 帧）；primary 只留给动作
            color = OrganizeDataColors.photo,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = FormatBytes.format(ledger.bytes),
            style = organizeCaptionStyle(),
            color = organizeSecondaryText(),
            maxLines = 1,
            // 定宽 76dp：超长数值省略号收尾，绝不换行把行撑高
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            textAlign = TextAlign.End,
            modifier = Modifier.width(SOURCE_VALUE_WIDTH),
        )
    }
}

/** 来源列表行（「查看全部来源」展开态）：图标 + 来源名 + N items · X + chevron，点击进来源详情页。 */
@Composable
private fun SourceLedgerRow(ledger: SourceLedger, onOpenSource: (AppSource) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onOpenSource(ledger.source) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = appSourceIcon(ledger.source),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(appSourceLabelRes(ledger.source)),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                R.string.org_cat_meta,
                ledger.count,
                FormatBytes.format(ledger.bytes),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「查看全部来源」入口判定（fix round 1 收口为纯函数可测）：非零来源总数（含 OTHER）>
 * [SOURCE_TOP_N] 即出现。计数含 OTHER——完整列表是 OTHER 的唯一入口，
 * 命名来源 ≤3 且无 IM（LOW_VALUE 行不渲染）时不能让 OTHER 不可达。
 */
internal fun shouldShowSourceListEntry(ledgers: List<SourceLedger>): Boolean =
    ledgers.size > SOURCE_TOP_N

/** 新鲜度脚注：上次分析相对时间 + 「立即分析」（去重扫描活性时禁用，口径不变）。 */
@Composable
private fun FreshnessRow(preAnalysisRanAt: Long, onAnalyzeNow: () -> Unit) {
    val sessionProgress by DedupScanService.sessionProgress.collectAsState()
    val dedupScanActive = when (sessionProgress?.state) {
        DedupScanState.RUNNING, DedupScanState.PAUSED -> true
        else -> false
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (preAnalysisRanAt > 0L) {
            Text(
                text = stringResource(
                    R.string.org_story_last_analysis,
                    DateUtils.getRelativeTimeSpanString(preAnalysisRanAt).toString(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        TextButton(onClick = onAnalyzeNow, enabled = !dedupScanActive) {
            Text(stringResource(R.string.org_story_analyze_now), style = organizeCaptionStyle())
        }
    }
}
```

- [ ] **Step 2: 编译**

本文件用到 `OrganizeHubCard` 的 `verticalArrangement` 参数与 `DedupHomeHub.kt` 里的 internal 件（`shouldShowSourceListEntry`、`SourceLedgerRow`）。`SourceLedgerRow` 目前是 private，先改可见性：在 `DedupHomeHub.kt` 里把 `private fun SourceLedgerRow(` 改成 `internal fun SourceLedgerRow(`。

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

- [ ] **Step 3: 质量 + 提交**

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "DedupHubStorage|BUILD" /tmp/lint.log | head -10`
Expected: `exit=0`，`BUILD SUCCESSFUL`

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubStorage.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt
git commit -m "feat(organize): 空间去哪了卡（堆叠条/图例/来源行/可展开来源列表）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 9: 最近（整理相关任务）

数据 = `UserTaskRegistry.tasks` 里的 TAG 扫描与去重扫描任务，经 Task 3 的 `recentOrganizeTasks` 过滤排序，最多 3 行。没有整理类任务时整块不渲染。

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubRecent.kt`

- [ ] **Step 1: 新建 `DedupHubRecent.kt`**

```kotlin
package com.mamba.picme.features.gallery.dedup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.StatusColor
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskStatus
import com.mamba.picme.features.chat.taskcenter.userTaskStatusRes
import com.mamba.picme.features.chat.taskcenter.userTaskTitleRes
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

/** 状态圆点边长。 */
private val STATUS_DOT_SIZE = 8.dp

/**
 * 最近（整理首页 v3）：最多 3 行整理相关任务（进行中优先），点击进任务中心。
 * 无整理类任务时整个区块不渲染。
 * M2 接入 CLEANUP_EXECUTE 等新任务时：须扩展 `UserTaskLabels.kt` 的标题 / 状态映射，
 * 整理相关的新 kind 还要进 [OrganizeHubProjections] 的 `ORGANIZE_TASK_KINDS`，本区块代码才无需改。
 */
@Composable
internal fun RecentOrganizeTasksSection(onOpenTaskCenter: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as PoLangApplication
    val tasks by app.container.userTaskRegistry.tasks.collectAsState()
    val recent = remember(tasks) { OrganizeHubProjections.recentOrganizeTasks(tasks) }
    if (recent.isEmpty()) return
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap),
    ) {
        OrganizeHubSectionHeader(
            title = stringResource(R.string.org_recent_title),
            actionLabel = stringResource(R.string.org_recent_all),
            onAction = onOpenTaskCenter,
        )
        OrganizeHubCard {
            recent.forEachIndexed { index, task ->
                if (index > 0) {
                    OrganizeHubHairline()
                }
                RecentTaskRow(task = task, onClick = onOpenTaskCenter)
            }
        }
    }
}

/** 任务行：状态圆点 + 任务名 / 状态文案（有进度文案则并列）+ chevron。 */
@Composable
private fun RecentTaskRow(task: UserTask, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(STATUS_DOT_SIZE)
                .clip(CircleShape)
                .background(taskDotColor(task.status)),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                // 与任务中心卡片同契约：任务自带 displayName 时优先
                text = task.displayName ?: stringResource(userTaskTitleRes(task.kind)),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val status = stringResource(userTaskStatusRes(task.status))
            Text(
                text = if (task.progressText.isNullOrBlank()) status else status + " · " + task.progressText,
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.CHEVRON_ALPHA),
        )
    }
}

/** 状态圆点色：进行中绿、暂停琥珀、失败红、完成蓝；取消 = 中性（onSurface × CHEVRON_ALPHA，随主题走）。 */
@Composable
private fun taskDotColor(status: UserTaskStatus): Color = when (status) {
    UserTaskStatus.PENDING, UserTaskStatus.RUNNING -> StatusColor.success
    UserTaskStatus.PAUSED -> StatusColor.warningAmber
    UserTaskStatus.FAILED -> StatusColor.error
    UserTaskStatus.COMPLETED -> StatusColor.info
    UserTaskStatus.CANCELLED -> MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.CHEVRON_ALPHA)
}
```

- [ ] **Step 2: 编译 + 质量 + 提交**

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "DedupHubRecent|BUILD" /tmp/lint.log | head -10`
Expected: `exit=0`，`BUILD SUCCESSFUL`

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubRecent.kt
git commit -m "feat(organize): 最近区块（整理相关任务）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 10: 全部类目页与路由

首页不再放六张长类目卡，它们整体迁到新的「全部类目」页（内容零改动：可展开重复卡 + 五张类目卡，含「可释放 / 高置信 / 待确认 / 受保护」）。

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt`（三个组件改 internal）
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeCategoriesScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/navigation/Screen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/MainActivity.kt`

- [ ] **Step 1: 放开三个 hub 组件的可见性**

`DedupHomeHub.kt` 里把下面三个函数的 `private` 改成 `internal`（只改修饰符，函数体不动）：

- `private fun DedupCategoryCard(` → `internal fun DedupCategoryCard(`
- `private fun OrganizeCategoryCard(` → `internal fun OrganizeCategoryCard(`
- `private fun DedupScanOptions(` → `internal fun DedupScanOptions(`

- [ ] **Step 2: 路由 `Screen.kt`**

在 `data object OrganizeSource : Screen("organize_source/{source}") { … }` 之后加：

```kotlin
    /** 全部类目页（整理首页 v3，2026-11-29）：承接从首页下移的六张完整类目卡（含可展开去重卡）。 */
    data object OrganizeCategories : Screen("organize_categories")
```

- [ ] **Step 3: 新建 `OrganizeCategoriesScreen.kt`**

```kotlin
package com.mamba.picme.features.gallery.organize

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.SignalCoverage
import com.mamba.picme.features.gallery.dedup.DedupCategoryCard
import com.mamba.picme.features.gallery.dedup.DedupScanOptions
import com.mamba.picme.features.gallery.dedup.DedupUiState
import com.mamba.picme.features.gallery.dedup.DedupViewModel
import com.mamba.picme.features.gallery.dedup.KeepRulesSheet
import com.mamba.picme.features.gallery.dedup.OrganizeCategoryCard

/**
 * 全部类目页（整理首页 v3）：承接从首页下移的六张完整类目卡。
 * 重复卡可展开原去重配置三件套；「开始扫描」后回首页——hub 切到 Scanning 态展示进度。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizeCategoriesScreen(
    viewModel: DedupViewModel,
    onNavigateBack: () -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    /** 类目「需先扫描」：回首页并预选扫描 Tab（宿主注入）。 */
    onOpenScan: () -> Unit,
) {
    val board by viewModel.organizeBoard.collectAsState()
    val policy by viewModel.policy.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    var dedupExpanded by rememberSaveable { mutableStateOf(false) }
    var showKeepRules by remember { mutableStateOf(false) }
    val duplicatesCard = board.categories.firstOrNull { card -> card.category == OrganizeCategory.DUPLICATES }
    val config = (uiState as? DedupUiState.Config)?.config

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.org_all_categories_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DedupCategoryCard(
                expanded = dedupExpanded,
                onToggle = { dedupExpanded = !dedupExpanded },
                board = duplicatesCard,
            )
            if (dedupExpanded && config != null) {
                DedupScanOptions(
                    config = config,
                    policy = policy,
                    onStartScan = { scanConfig ->
                        viewModel.startScan(scanConfig)
                        onNavigateBack()
                    },
                    onOpenKeepRules = { showKeepRules = true },
                )
            }
            board.categories.forEach { card ->
                // DUPLICATES 由上方可展开卡承接，列表内不重复渲染
                if (card.category == OrganizeCategory.DUPLICATES) return@forEach
                // 零命中且信号已就绪的类目不渲染（已扫描无内容）
                if (card.totalCount == 0 && card.coverage == SignalCoverage.READY) return@forEach
                OrganizeCategoryCard(
                    card = card,
                    onClick = {
                        if (card.coverage == SignalCoverage.NEEDS_SCAN) {
                            onOpenScan()
                        } else {
                            onOpenCategory(card.category)
                        }
                    },
                )
            }
        }
    }
    if (showKeepRules) {
        KeepRulesSheet(viewModel = viewModel, onDismiss = { showKeepRules = false })
    }
}
```

- [ ] **Step 4: 注册路由 `MainActivity.kt`**

在 `composable(route = Screen.OrganizeSource.route, …) { … }` 整段之后追加：

```kotlin
                            composable(Screen.OrganizeCategories.route) {
                                OrganizeCategoriesScreen(
                                    viewModel = dedupViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onOpenCategory = { category ->
                                        navController.navigate(
                                            Screen.OrganizeCategory.createRoute(category.name)
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    // 「需先扫描」：回首页并预选扫描 Tab
                                    onOpenScan = {
                                        navController.popBackStack()
                                        organizeTabRequest = OrganizeTab.SCAN
                                    },
                                )
                            }
```

import 区补一行（按字母序插入 `com.mamba.picme.features.gallery.organize.…` 那一组）：`import com.mamba.picme.features.gallery.organize.OrganizeCategoriesScreen`。

- [ ] **Step 5: 编译 + 质量**

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`。若报 `DedupCategoryCard` / `OrganizeCategoryCard` / `DedupScanOptions` 不可见，回到 Step 1 确认三个 `internal` 已改（`KeepRulesSheet` 定义在 `features/gallery/dedup/DedupSheets.kt`，import 已在代码里）。

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "OrganizeCategoriesScreen|MainActivity|BUILD" /tmp/lint.log | head -10`
Expected: `exit=0`，`BUILD SUCCESSFUL`

- [ ] **Step 6: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeCategoriesScreen.kt \
  androidApp/src/main/java/com/mamba/picme/navigation/Screen.kt \
  androidApp/src/main/java/com/mamba/picme/MainActivity.kt
git commit -m "feat(organize): 全部类目页 + 路由（类目卡自首页下移）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 11: 组装首页并接线

> **修订（第二组评审修复 `0ee344071a` 之后，本节代码片段以此为准）**：`OrganizeHubProjections.organizeTilesOf` 的签名已改为 `(board, quickTidyCover, monthReviewCover, hasMonths)`——「滑动整理」瓷贴封面不再是月份封面的代位，而是最新一张照片。接线方式：`OrganizeBoardWithStory` 增字段 `quickTidyCover: String?`（= `OrganizeHubProjections.newestPhotoUri(items)`，与 board / story / suggestions 在同一次 `map` 内算出；`stateIn` 初值补 `null`）；`DedupViewModel` 按 `cleanupSuggestions` 同样的写法暴露 `val quickTidyCover: StateFlow<String?>`；`DedupHubContent` 增参数 `quickTidyCover: String?`（置于 `swipeMonths` 之后），调用 `organizeTilesOf(board = board, quickTidyCover = quickTidyCover, monthReviewCover = swipeMonths.firstOrNull()?.coverUri, hasMonths = swipeMonths.isNotEmpty())`；调用点按 `suggestions` 的同一路径（`collectAsState` → 具名实参）透传。下文片段里凡与此冲突处以本修订为准。

> **落地记录（`5c06fea83`）**：Task 10/11 已按上文实现，与片段的偏差——(1)「来源 Top-3」规则只留一个常量 `DedupHubStorage.SOURCE_TOP_N`，`SourceLedgerRow` 与 `shouldShowSourceListEntry` 从 `DedupHomeHub.kt` 迁入该文件，旧的 `STORY_SOURCE_TOP_N` 删除；(2) `DedupHubContent` 为守住 detekt `LongMethod`（80 行）把隐私脚注抽成 `OrganizePrivacyNote()`；(3) 任务中心入口复用 `MainPagerHost` 里聊天页已有的 `Screen.TaskCenter` 导航（`launchSingleTop`），没有新增 `MainActivity` 参数；(4) 旧 `OrgHeroCard` / `StorageStorySection` / `StorageStorySourcesArea` / `SwipeMonthReviewEntry` / `orgBrandGradient` 已删；七个旧文案键（`org_hero_label`、`org_hero_across`、`org_hero_review`、`org_categories`、`org_story_ledger`、`org_story_stale_screenshots`、`org_story_app_noise`）已无代码引用，留待文档任务决定去留。全模块单测 1997 条 / 0 失败。

> **收口记录（评审与真机之后，以本段为准）**：
> - **数据流**：ViewModel 只剩一条 `organizeHub: StateFlow<OrganizeHubData>`（`board / story / suggestions / quickTidyCover / swipeMonths` 在同一次 `map` 内算出，`distinctUntilChanged` + `.catch` 降级为 `EMPTY`，单次 `stateIn`）；`swipeMonths` 不再单独订阅 Room（后台标签扫描每隔几秒写库，旧结构每次写入都重算两遍）。仅保留切片 `organizeBoard`（全部类目页在用）。
> - **点击路由**抽成 `DedupHubRouting.kt`（`internal`，`DedupHubRoutingTest` 用记录型 lambda 钉住每个去向）；「聊天转存」行展开来源后的滚动用 `SourcesListScroll`，只在列表块已挂载时才 `bringIntoView`（挂载信号来自列表块自身，避免未挂载调用崩溃）。
> - **建议行数值** = `displayBytes`（预选行显示计入 Hero 的部分，仅列出显示 `potentialBytes`），恢复「Hero = 预选行之和」的对账；**瓷贴封面**：滑动整理取低质量类目首张预览（`quickTidyCoverOf`），否则最新一张非截图照片（`newestPhotoUri` 排除截图，按月回顾封面同口径）；**「更多类目」副文** = `org_tile_more_sub`。
> - **长文案版式**（Ardot 英文模式暴露）：空间卡图例 `FlowRow` 可换行；同一行瓷贴等高（`IntrinsicSize.Min` + `fillMaxHeight`），标题 `maxLines = 2`；来源迷你条用照片数据色（`OrganizeProgressBar` 增 `color` 参数）；来源列表展开后总能收起；去重弹层点「开始扫描」即关。
> - **Ardot**：两帧文字绑 `UI Language` 变量（英文默认），快照 PNG 为英文；进度条弹性宽度、图例可换行、瓷贴等高。
> - **文案**：新增 31 键（含 `org_index_percent`、`org_recent_all`、`org_tile_more_sub`），删除 7 个无引用旧键。全模块单测 2015 条 / 0 失败；detekt 63 条（main 67），无新增。
> - **有意未做**：区块标题入口 / 来源行的点击区域（< 48dp，单列无障碍一轮）；`DedupHomeHub.kt` 拆分；索引带在后台扫描进行中不自动刷新。

重写 `DedupHubContent`，删掉被替代的旧区块；`DedupViewModel` 增 `cleanupSuggestions` 流；新出口经三层透传。

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeHomeRoute.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/main/MainPagerHost.kt`

- [ ] **Step 1: `DedupViewModel` 增清理建议流**

把 `OrganizeBoardWithStory` 改为三产出，并在同一次 `map` 里算出清理建议：

```kotlin
/** board() 单次计算的三产出：hub 看板、存储叙事、清理建议共享同一份 items 快照（不二次聚类）。 */
private data class OrganizeBoardWithStory(
    val board: OrganizeBoard,
    val story: StorageStory?,
    val suggestions: CleanupSuggestions?,
)
```

`organizeBoardStory` 的 `map` 改为：

```kotlin
            .map { items ->
                val now = System.currentTimeMillis()
                val board = OrganizeCategorizer.board(items, now)
                OrganizeBoardWithStory(
                    board = board,
                    story = StorageStory.of(items, board, now),
                    suggestions = CleanupSuggestions.of(items, now),
                )
            }
```

`stateIn` 初值改为 `OrganizeBoardWithStory(OrganizeBoard(emptyList(), 0L, 0), null, null)`，并在 `storageStory` 定义之后加：

```kotlin
    /** 清理建议（整理首页 v3）：Hero 主数字与建议列表同源；null = 未加载（UI 回退 CleanupSuggestions.EMPTY）。 */
    val cleanupSuggestions: StateFlow<CleanupSuggestions?> = organizeBoardStory
        .map { triple -> triple.suggestions }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), null)
```

import 区补：`import com.mamba.picme.domain.organize.CleanupSuggestions`。

- [ ] **Step 2: 重写 `DedupHomeHub.kt` 的 hub 入口**

在 `DedupHomeHub.kt` 里做四件事：

**(a) 删除**这些已被替代的私有成员（整段删除）：`orgBrandGradient`、文件头 KDoc 里「Hero 可释放估算…」到 `DedupHubContent` 结束的旧 `DedupHubContent` 函数、`SwipeMonthReviewEntry`、`OrgHeroCard`、`StorageStorySection`、`StorageStorySourcesArea`。

**(b) 新增**下面三个函数（放在 `DedupCategoryCard` 之前）：

```kotlin
/** 清理建议行点击 → 出口回调；聊天转存行 = 展开来源列表并滚到空间卡（[expandSources]）。 */
private fun suggestionTargetOpener(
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

/** 瓷贴点击 → 出口回调（重复类目与清理建议的重复行同去向：去重配置底部弹层）。 */
private fun tileOpener(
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
```

**(c) 新的 hub 入口**（替换旧 `DedupHubContent`）：

```kotlin
/**
 * 整理首页 v3（spec《2026-11-28-organize-home-redesign-design》§4）：
 * Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理瓷贴 → 空间去哪了 → 最近 → 隐私脚注。
 * Hero 数字与清理建议同源（CleanupSuggestions），逐行对账。看板未加载（stateIn 初值）时
 * Hero / 清理建议 / 瓷贴不渲染（防 0 假数据）；索引带与最近不依赖看板，恒渲染。
 */
@Suppress("LongParameterList") // hub 出口回调集（同 DedupHomeRoute 先例），聚合收口代价高于参数拆包
@Composable
fun DedupHubContent(
    board: OrganizeBoard,
    suggestions: CleanupSuggestions,
    swipeMonths: List<SwipeMonth>,
    storageStory: StorageStory?,
    preAnalysisRanAt: Long,
    onQuickTidy: () -> Unit,
    onOpenMonthReview: (Long) -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    onOpenSource: (AppSource) -> Unit,
    onOpenScan: () -> Unit,
    onOpenAllCategories: () -> Unit,
    onOpenTaskCenter: () -> Unit,
    onOpenDedupSheet: () -> Unit,
    onAnalyzeNow: () -> Unit,
) {
    val boardLoaded = board.categories.isNotEmpty()
    var sourcesExpanded by rememberSaveable { mutableStateOf(false) }
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val storageRequester = remember { BringIntoViewRequester() }
    val tiles = if (boardLoaded) {
        OrganizeHubProjections.organizeTilesOf(
            board = board,
            monthReviewCover = swipeMonths.firstOrNull()?.coverUri,
            hasMonths = swipeMonths.isNotEmpty(),
        )
    } else {
        emptyList()
    }
    val openTarget = suggestionTargetOpener(
        onOpenDedupSheet = onOpenDedupSheet,
        onOpenCategory = onOpenCategory,
        expandSources = {
            sourcesExpanded = true
            scope.launch { storageRequester.bringIntoView() }
        },
    )
    val openTile = tileOpener(
        onQuickTidy = onQuickTidy,
        onOpenDedupSheet = onOpenDedupSheet,
        onOpenCategory = onOpenCategory,
        onOpenScan = onOpenScan,
        onOpenAllCategories = onOpenAllCategories,
        requestMonthPicker = { showMonthPicker = true },
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // Config 态无 bottomBar（Scaffold Unit）：滚动内容自行让出底部虚拟导航栏
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.sectionGap),
    ) {
        if (boardLoaded) {
            OrganizeHubHero(suggestions = suggestions)
            CleanupSuggestionsSection(suggestions = suggestions, onOpenTarget = openTarget)
        }
        IndexReadinessStrip(onOpenScan = onOpenScan)
        if (tiles.isNotEmpty()) {
            OrganizeHubSectionHeader(
                title = stringResource(R.string.org_tools_title),
                actionLabel = stringResource(R.string.org_tools_all),
                onAction = onOpenAllCategories,
            )
            OrganizeTileGrid(tiles = tiles, onOpenTile = openTile)
        }
        storageStory?.let { story ->
            OrganizeStorageSection(
                story = story,
                preAnalysisRanAt = preAnalysisRanAt,
                sourcesExpanded = sourcesExpanded,
                onToggleSources = { sourcesExpanded = !sourcesExpanded },
                onOpenSource = onOpenSource,
                onAnalyzeNow = onAnalyzeNow,
                modifier = Modifier.bringIntoViewRequester(storageRequester),
            )
        }
        RecentOrganizeTasksSection(onOpenTaskCenter = onOpenTaskCenter)
        Text(
            text = stringResource(R.string.org_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (showMonthPicker) {
        SwipeMonthPickerDialog(
            swipeMonths = swipeMonths,
            onPick = onOpenMonthReview,
            onDismiss = { showMonthPicker = false },
        )
    }
}

/** 去重配置底部弹层：原 hub 可展开卡里的三件套（尺度 / 保留规则 / 开始扫描），内容零改动。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DedupOptionsSheet(
    config: DedupScanConfig,
    policy: KeepPolicy,
    onStartScan: (DedupScanConfig) -> Unit,
    onOpenKeepRules: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.org_cat_duplicates),
                style = MaterialTheme.typography.titleMedium,
            )
            DedupScanOptions(
                config = config,
                policy = policy,
                onStartScan = onStartScan,
                onOpenKeepRules = onOpenKeepRules,
            )
        }
    }
}
```

**(d) import 整理**：新增下面 11 行；其余被删函数留下的未使用 import 交给 `ktlintFormat`。

```kotlin
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.rememberCoroutineScope
import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.CleanupSuggestions
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import kotlinx.coroutines.launch
```

同时把文件头 KDoc（`/** 整理中心 hub（F1…）… 布局结构自上而下：… */`）替换为：

```kotlin
/**
 * 整理中心 hub（主页面 Pager 页 1「整理」Tab 的 Config 态）。
 * 首页 v3（spec《2026-11-28-organize-home-redesign-design》，2026-11-29）：自上而下 =
 * Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理封面瓷贴 → 空间去哪了 → 最近 → 隐私 caption。
 * 区块实现分散在同包 DedupHub*.kt；本文件只做组装（DedupHubContent）并保留随类目卡下移到
 * 「全部类目」页继续复用的类目卡 / 去重配置组件。
 * 「重复与相似照片」不再在首页内联展开：点击瓷贴或清理建议的重复行弹出底部弹层
 * （DedupOptionsSheet），展开后仍是原去重 Config 三件套（尺度勾选 + 保留规则 + 开始扫描），功能零回归。
 */
```

- [ ] **Step 3: `DedupHomeScreen.kt` 接新参数与底部弹层**

`DedupHomeRoute` 参数表末尾（`onAnalyzeNow` 之后、`embedded` 之前）加两个参数：

```kotlin
    /** 整理首页「全部类目 / 更多类目」出口（organize_categories 路由）。 */
    onOpenAllCategories: () -> Unit = {},
    /** 整理首页「最近」区块出口（task_center 路由）。 */
    onOpenTaskCenter: () -> Unit = {},
```

`var previewIndex by remember { mutableStateOf<Int?>(null) }` 之后加：

```kotlin
    var showDedupSheet by remember { mutableStateOf(false) }
    // 扫描一开始（离开 Config 态）自动收起去重配置弹层：hub 已切到 Scanning 态
    LaunchedEffect(uiState is DedupUiState.Config) {
        if (uiState !is DedupUiState.Config) showDedupSheet = false
    }
```

`is DedupUiState.Config -> { … }` 分支整体替换为：

```kotlin
                is DedupUiState.Config -> {
                    // 看板流仅 Config 态订阅：Scanning/Results/Cleaned 态不再挂着
                    // 全量 Room+MediaStore 合并聚合
                    val board by viewModel.organizeBoard.collectAsState()
                    val swipeMonths by viewModel.swipeMonths.collectAsState()
                    val storageStory by viewModel.storageStory.collectAsState()
                    val preAnalysisRanAt by viewModel.preAnalysisRanAt.collectAsState()
                    val suggestions by viewModel.cleanupSuggestions.collectAsState()
                    DedupHubContent(
                        board = board,
                        suggestions = suggestions ?: CleanupSuggestions.EMPTY,
                        swipeMonths = swipeMonths,
                        storageStory = storageStory,
                        preAnalysisRanAt = preAnalysisRanAt,
                        onQuickTidy = onQuickTidy,
                        onOpenMonthReview = onOpenMonthReview,
                        onOpenCategory = onOpenCategory,
                        onOpenSource = onOpenSource,
                        onOpenScan = onOpenScan,
                        onOpenAllCategories = onOpenAllCategories,
                        onOpenTaskCenter = onOpenTaskCenter,
                        onOpenDedupSheet = { showDedupSheet = true },
                        onAnalyzeNow = onAnalyzeNow,
                    )
                }
```

`if (showKeepRules) { KeepRulesSheet(…) }` 之前加：

```kotlin
    val config = (uiState as? DedupUiState.Config)?.config
    if (showDedupSheet && config != null) {
        DedupOptionsSheet(
            config = config,
            policy = policy,
            onStartScan = { scanConfig -> viewModel.startScan(scanConfig) },
            onOpenKeepRules = { showKeepRules = true },
            onDismiss = { showDedupSheet = false },
        )
    }
```

import 区补：`import com.mamba.picme.domain.organize.CleanupSuggestions`、`import com.mamba.picme.features.gallery.dedup.DedupOptionsSheet` 可省（同包）——只加前者。

- [ ] **Step 4: 三层透传**

`OrganizeHomeRoute.kt`：参数表 `onAnalyzeNow` 之后加同名两个默认参数（同 Step 3 的两行 + KDoc），`DedupHomeRoute(...)` 调用里加：

```kotlin
                        onOpenAllCategories = onOpenAllCategories,
                        onOpenTaskCenter = onOpenTaskCenter,
```

`MainPagerHost.kt` 的 `MAIN_PAGE_DEDUP -> OrganizeHomeRoute(...)` 调用里加（本页自己持有 `navController`，不必再往 `MainActivity` 加参数）：

```kotlin
                onOpenAllCategories = {
                    navController.navigate(Screen.OrganizeCategories.route, navOptions { launchSingleTop = true })
                },
                onOpenTaskCenter = {
                    navController.navigate(Screen.TaskCenter.route, navOptions { launchSingleTop = true })
                },
```

- [ ] **Step 5: 编译 + 全部单测 + 质量**

Run: `./gradlew :androidApp:compileDebugKotlin > /tmp/compile.log 2>&1; echo "exit=$?"; grep -E "^e: |BUILD" /tmp/compile.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.*" --tests "com.mamba.picme.domain.swipe.*" > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "FAILED|BUILD" /tmp/test.log`
Expected: `exit=0`，`BUILD SUCCESSFUL`

Run: `./gradlew :androidApp:ktlintFormat > /tmp/lint.log 2>&1; ./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "DedupHomeHub|DedupHomeScreen|OrganizeHomeRoute|MainPagerHost|DedupViewModel|BUILD" /tmp/lint.log | head -20`
Expected: `exit=0`，`BUILD SUCCESSFUL`

Run: `python3 scripts/check_detekt_baseline.py origin/main`
Expected: 退出码 0（无新增豁免；有消化存量则打印消化数量）

- [ ] **Step 6: 提交**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupViewModel.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeScreen.kt \
  androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeHomeRoute.kt \
  androidApp/src/main/java/com/mamba/picme/features/main/MainPagerHost.kt
git commit -m "feat(organize): 组装整理首页 v3（Hero/清理建议/索引带/瓷贴/空间/最近）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 12: 文档同步

代码与文档必须同一批次落地（仓库 `[DOC-SYNC]` 约定）。四份文档。

**Files:**
- Modify: `docs/08-UI-SPECS/screens/organize.yaml`（§2 hub、§6 i18n、§7 colors、§8 platform_differences）
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/AGENTS.md`（§2.4）
- Modify: `androidApp/AGENTS.md`（§1.2 路由表）
- Modify: `PRODUCT.md`（能力表两行）

- [ ] **Step 1: `organize.yaml` §2 升 v3**

先把要保留的旧子块另存（下一步要原样贴回）：

```bash
git show HEAD:docs/08-UI-SPECS/screens/organize.yaml | sed -n '213,308p' > /tmp/organize_yaml_cards.yaml
wc -l /tmp/organize_yaml_cards.yaml   # 期望 96（从「固定重复卡」注释到 category_card 的 tap_action）
```

然后用下面内容**整体替换**文件第 89–316 行（从 `# ===…` 分隔线到 `category_card` 块的 `tap_action` 结束，即 §3 标题之前的全部 hub 内容），并在 `all_categories_page:` 的最后一行之后插入 `/tmp/organize_yaml_cards.yaml` 的内容（缩进不变）：

```yaml
# ============================================================================
# 2. hub 屏（整理 Tab 主页，DedupHubContent）—— v3（2026-11-29，spec《2026-11-28-organize-home-redesign-design》）
# ============================================================================
# v3 = 首页重排：Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理封面瓷贴 →
#       空间去哪了 → 最近 → 隐私 caption。六张完整类目卡下移到 §2b 全部类目页。
# 视觉 SSOT：Ardot 帧 organize/hub（首屏）/ organize/hub_full（长页）。
hub:
  version: 3
  layout: column_scrollable            # verticalScroll + navigationBarsPadding（Config 态无 bottomBar）
  padding: 16
  section_gap: 20                      # OrganizeHubTokens.sectionGap（区块之间）
  header_gap: 12                       # 区块头与区块内容之间
  card: { corner_radius: 16, background: surfaceContainer }
  secondary_text: "onSurface × 0.62（卡内说明文字统一用它；onSurfaceVariant 在 surfaceContainer 上对比度约 3.5:1，不用于卡内）"
  caption_font: "bodySmall 改 13sp"
  board_contract:
    not_loaded: "board.categories 为空 = stateIn 初值未加载 → Hero / 清理建议 / 瓷贴均不渲染（防 0 假数据）；索引带与最近不依赖看板"
  data_sources:
    hero_and_suggestions: CleanupSuggestions   # domain/organize/CleanupSuggestions.of(items, now)：与 board / StorageStory 在 DedupViewModel.organizeBoardStory 同一次 map 内算出，同一份 items 快照
    index_readiness: LibraryCompletion          # 与扫描 Tab 成果面板的环同一总进度（AppContainer.tagGenerationLibraryCompletion；无会话时 TagScanOrchestrator.getDbStats 本地同公式构造）
    tiles: "OrganizeBoard + swipeMonths（SwipeMonth.coverUri 作动作格封面）"
    storage: StorageStory
    recent: "UserTaskRegistry.tasks（TAG_SCAN / DEDUP_SCAN）"

  # ---- 1. Hero（可安全清理） ----
  hero:
    show_when: 看板已加载
    content_padding: 16
    layout: "row：左文字列 weight 1 + 右拼贴，间距 12"
    label: { text_key: org_cleanup_safe_label, font: caption, color: secondary_text }
    big_number:
      text: "formatBytes(CleanupSuggestions.totalBytes)"   # = 清理建议预选行字节和（冗余类目、仅照片）；口径变更见 §1.hero_formula_v3
      font: { size: 36, weight: bold }
      color: primary
    trust_line: { text_key: org_cleanup_trust, font: bodySmall, color: secondary_text }
    collage:
      show_when: "建议行封面 uri 去重后非空（≤3 张）"
      images: { size: 64, corner_radius: 12, frame: "2dp 卡底色外框（68dp）" }
      offsets: "后 (40,10) / 中 (20,5) / 前 (0,0)，画布 104×76；不足 3 张靠前摆放"
    empty_state:                       # totalBytes == 0
      text_key: org_cleanup_empty
      font: titleMedium
      note: "不显示拼贴；清理建议列表不渲染"
    ai_cleanup_button:                 # M2 接线后才亮（决定 D2）：onStartAiCleanup → prepare_cleanup_plan → 方案详情审批页；本批不渲染

  # ---- 2. 清理建议 ----
  suggestions:
    show_when: "CleanupSuggestions.rows 非空"
    header: { text_key: org_suggest_title, font: "titleMedium semibold（17sp）" }
    card: { corner_radius: 16, background: surfaceContainer, row_divider: "1dp outlineVariant" }
    row_order: "EXACT_DUP → VISUAL_DUP → STALE_SCREENSHOT → APP_NOISE → LARGE_PHOTO（把握度降序，零命中行不出）"
    row:
      layout: row_center_v
      padding: { start: 12, end: 16, vertical: 12 }
      spacing: 12
      thumb: { size: "56×44", corner_radius: 8, scale: crop, placeholder: surfaceVariant, coil: { size_px: 360, crossfade: false } }
      title: { font: "15sp semibold", max_lines: 1 }
      subtitle:
        EXACT_DUP / VISUAL_DUP: { plurals_key: org_suggest_sub_groups }     # "N 组 · 每组保留一张"
        STALE_SCREENSHOT: { plurals_key: org_suggest_sub_years }           # "N 张 · 一年以上"
        APP_NOISE: { text_key: org_suggest_sub_source }                    # "N 张 · 来自微信 / WhatsApp"（来源名取 org_source_*）
        LARGE_PHOTO: { plurals_key: org_suggest_sub_large }                # "N 张 · 仅列出，不预选"
        font: bodySmall
        color: secondary_text
        max_lines: 2
      value:
        text: "formatBytes(row.potentialBytes)"
        font: { font: bodyMedium, weight: semibold }
        color: "preselected → primary；仅列出行 → secondary_text"
      titles: { EXACT_DUP: org_suggest_exact_dup, VISUAL_DUP: org_suggest_visual_dup, STALE_SCREENSHOT: org_suggest_stale, APP_NOISE: org_suggest_app_noise, LARGE_PHOTO: org_suggest_large_photo }
    tap_action:
      EXACT_DUP / VISUAL_DUP: open_dedup_sheet          # → 去重配置底部弹层（同「重复与相似」瓷贴）
      STALE_SCREENSHOT: open_category_detail(SCREEN_CONTENT)
      APP_NOISE: expand_source_list                     # 展开空间卡完整来源列表并滚动到该卡
      LARGE_PHOTO: open_category_detail(LARGE_FILES)

  # ---- 3. 索引就绪度状态带 ----
  index_strip:
    show_when: "索引未完成且库非空（percent < 100 且 totalPhotos > 0）；完成 / 空库不渲染"
    shape: { corner_radius: 12, background: surfaceContainer, padding: { horizontal: 14, vertical: 12 } }
    layout: "row_center_v，间距 10"
    label:
      running: { text_key: org_index_running, args: percent }   # "索引中 X%"
      idle: { text_key: org_index_ready, args: percent }         # "索引就绪 X%"
      font: caption
    progress: { height: 4, track: "onSurface × 0.12", fill: primary, layout_weight: 1 }
    action:
      running: { text_key: org_index_view }       # "查看 ›"
      idle: { text_key: org_index_continue }      # "继续扫描 ›"
      font: caption semibold
      color: primary
    tap_action: switch_to_scan_tab

  # ---- 4. 自己整理（封面瓷贴） ----
  tools:
    show_when: "瓷贴清单非空（看板已加载即非空）"
    header:
      title_key: org_tools_title
      action: { text_key: org_tools_all, color: primary, action: open_all_categories_page }
    grid: { columns: 2, spacing: 12, corner_radius: 16, background: surfaceContainer, last_row_single_tile: "通栏（更多类目补位成偶数）" }
    tile:
      cover: { height: 76, scale: crop, placeholder: surfaceVariant }
      text_block: { padding: { horizontal: 12, top: 10, bottom: 12 } }
      title: { font: "15sp semibold", max_lines: 1 }
      subtitle: { font: bodySmall, color: secondary_text, max_lines: 1 }
    tiles:                              # 顺序固定（OrganizeHubProjections.organizeTilesOf）
      - quick_tidy: { title_key: org_quick_tidy, subtitle_key: org_tile_quick_tidy_sub, cover: 最近月份封面, action: open_swipe_review }
      - month_review: { show_when: "swipeMonths 非空", title_key: swipe_month_entry, subtitle_key: org_tile_month_sub, cover: 最近月份封面, action: open_month_picker }
      - category: "DUPLICATES / SCREEN_CONTENT / LARGE_FILES 各一格；title = organizeCategoryLabelRes；subtitle = org_cat_meta(totalCount, totalBytes)"
        needs_scan: "灰底 + 类目图标（28dp）封面，subtitle = org_needs_scan"
        tap_action: "DUPLICATES → open_dedup_sheet；其余 → open_category_detail(category)；needs_scan → switch_to_scan_tab"
        hidden_when: "totalCount == 0 且 coverage == READY"
      - more: { title_key: org_tile_more, subtitle: "DOCUMENTS / LOW_QUALITY_PORTRAITS / LOW_QUALITY_PHOTOS 类目名以「 · 」串联", cover: "灰底 + DOCUMENTS 图标", action: open_all_categories_page }
    month_picker:                       # 同 v2（文案与行为零改动）
      title_key: swipe_month_pick_title
      row: "swipeMonthLabel(year, month) + ' · ' + plural(swipe_month_photos, count)"
      row_style: { font: bodyLarge, vertical_padding: 12, role: button }
      cancel_key: cancel
      select_action: "open_swipe_review?monthStart=startMsOf(year, month)"

  # ---- 5. 空间去哪了 ----
  storage:
    show_when: "storageStory != null"
    header:
      title_key: org_storage_title
      trailing: { text_key: org_storage_used, args: "FormatBytes(totalBytes)", font: caption, color: secondary_text }
    card: { corner_radius: 16, padding: 16, background: surfaceContainer, row_spacing: 12 }
    stacked_bar:
      height: 10
      corner_radius: 5
      segment_gap: 2
      segments: [ photo, video, screenshot ]     # 占比 = sharesOf(bytes)，占比 0 的段不出
      colors: { photo: "#64B5F6", video: "#D0BCFF", screenshot: "#FFB74D" }   # OrganizeDataColors，镜像 Ardot chart/blue · color/lavender · chart/orange
    legend:
      layout: "row，间距 14"
      item: "色点 6dp + 「类别 大小」bodySmall"
      labels: { photo: org_kind_photo, video: org_kind_video, screenshot: org_source_screenshots }
    divider: "1dp outlineVariant"
    source_rows:
      show_when: "命名来源（不含 OTHER）非空"
      count: 3                                   # bytes 降序 Top3
      row: "来源名 bodyMedium + 迷你进度条（height 4，长度相对第一名）+ 数值 caption secondary_text 右侧定宽 76dp；整行可点"
      tap_action: open_source_detail(source)
    sources_toggle:
      show_when: "shouldShowSourceListEntry(sourceLedgers)（非零来源含 OTHER > 3）"
      text_key: "org_sources_view_all ↔ org_sources_collapse（展开态）"
      font: caption
      color: primary
      action: toggle_source_list_expanded       # 与清理建议 APP_NOISE 行共用同一展开态
    source_list_expanded:                       # 同 v2（全部非零来源完整行含 OTHER）
      title_key: org_sources_title
      row: "SourceLedgerRow：appSourceIcon 18dp + org_source_* 名称 + org_cat_meta(count, bytes) + chevron；点击进来源详情页"
    freshness_line:                             # 同 v2
      last_analysis: { show_when: "preAnalysisRanAt > 0", text_key: org_story_last_analysis, font: bodySmall, color: secondary_text }
      analyze_now_button: { text_key: org_story_analyze_now, style: text_button（caption 字阶）, disabled_when: "去重会话 RUNNING / PAUSED", action: "同 v2（preAnalysisScheduler.runNowAsync(TRIGGER_MANUAL)）" }
    note: "v2 的两条文字建议行（过期截图 / 聊天转存）已上移并入清理建议，本卡不再重复"

  # ---- 6. 最近 ----
  recent:
    show_when: "recentOrganizeTasks(tasks) 非空"
    header:
      title_key: org_recent_title
      action: { text: "task_center_title + ' ›'", color: primary, action: open_task_center }
    card: { corner_radius: 16, background: surfaceContainer, row_divider: "1dp outlineVariant" }
    row:
      limit: 3                                  # 进行中（PENDING/RUNNING/PAUSED）优先，其余 updatedAt 降序
      layout: "row_center_v，padding { horizontal: 16, vertical: 14 }，间距 12"
      dot: { size: 8, color: "PENDING/RUNNING → StatusColor.success；PAUSED → warningAmber；FAILED → error；COMPLETED → StatusColor.info；CANCELLED → #7F7F7F" }
      title: "user_task_title_tag_scan / user_task_title_dedup_scan（bodyMedium，max_lines 1）"
      subtitle: "user_task_status_*（+ ' · ' + progressText，有则并列；bodySmall secondary_text，max_lines 1）"
      chevron: { icon: keyboard_arrow_right, tint: "onSurface × 0.45" }
      tap_action: open_task_center

  privacy_caption:                     # 同 v2
    text_key: org_privacy_note
    font: bodySmall
    color: onSurfaceVariant
    align: center
    fill_width: true

# ----------------------------------------------------------------------------
# 2b. all_categories_page 屏（全部类目页，OrganizeCategoriesScreen，路由 organize_categories）
#     入口：首页「自己整理」区块头「全部类目 ›」+「更多类目」瓷贴。承接 v2 首页的六张完整类目卡。
# ----------------------------------------------------------------------------
all_categories_page:
  top_bar:
    type: top_app_bar
    title_key: org_all_categories_title
    navigation_icon: { icon: arrow_back, cd_key: back }
  layout: column_scrollable
  padding: 16
  item_spacing: 12
  dedup_category_card:                  # 见下方原样保留的子块（内容同 v2）
  category_card:                         # 见下方原样保留的子块（内容同 v2）
    tap_action_needs_scan: "popBackStack + 预选扫描 Tab（organizeTabRequest = SCAN）"
  dedup_start_scan: "viewModel.startScan(config) 后 popBackStack——首页 hub 切 Scanning 态展示进度"
```

再改三处小节：

**§1 追加口径条目**（`pipeline:` 段末尾、§2 标题之前加一行）：

```yaml
  hero_formula_v3: "首页 Hero（v3）= CleanupSuggestions.totalBytes = 预选行字节和（完全重复 + 视觉重复 + 过期截图 + App 转存，仅照片）；v2 的 hero_formula（六类目 HIGH 非保护并集）与 StorageStory.reclaimBytes 继续服务手工面与 Agent 既有消费方，两处数字含义不同属预期"
```

**§6 i18n 键清单**：`hub:` 一行替换为

```yaml
  hub: [org_cleanup_safe_label, org_cleanup_trust, org_cleanup_empty,
        org_suggest_title, org_suggest_exact_dup, org_suggest_visual_dup, org_suggest_stale,
        org_suggest_app_noise, org_suggest_large_photo, org_suggest_sub_groups, org_suggest_sub_years,
        org_suggest_sub_source, org_suggest_sub_large, org_index_ready, org_index_running, org_index_view,
        org_index_continue, org_tools_title, org_tools_all, org_tile_quick_tidy_sub, org_tile_month_sub,
        org_tile_more, org_storage_title, org_storage_used, org_kind_photo, org_kind_video, org_recent_title,
        org_quick_tidy, org_cat_duplicates, org_cat_screen_content, org_cat_large_files, org_cat_documents,
        org_cat_portraits, org_cat_blurry, org_cat_meta, org_needs_scan, org_privacy_note,
        org_story_last_analysis, org_story_analyze_now, org_sources_view_all, org_sources_collapse, org_sources_title,
        org_source_camera, org_source_wechat, org_source_qq, org_source_whatsapp, org_source_telegram,
        org_source_instagram, org_source_messenger, org_source_download, org_source_screenshots, org_source_other,
        dedup_never_scanned, task_center_title, user_task_title_tag_scan, user_task_title_dedup_scan,
        user_task_status_pending, user_task_status_running, user_task_status_paused, user_task_status_completed,
        user_task_status_failed, user_task_status_cancelled]
  # 注：org_suggest_sub_* 为 plurals 资源（EN/ES/FR 分 one/other，zh 只有 other），其余为 string；
  #     org_hero_label / org_hero_across / org_hero_review / org_story_ledger / org_story_stale_screenshots /
  #     org_story_app_noise / org_categories 首页 v3 起不再引用，键暂留（待 /ios-follow 与 iOS 同删）
  all_categories_page: [org_all_categories_title, org_cat_duplicates, org_cat_meta, dedup_never_scanned,
        org_cat_reclaim, org_confidence_high, org_confidence_review, org_protected_count, org_needs_scan]
```

**§7 colors 追加**（`colors:` 段末尾、其 `note:` 行之前）与 **§8 追加一条**（`platform_differences:` → `capability_matrix:` 列表末尾，与既有条目同形）：

```yaml
  # 整理首页 v3 数据色（空间堆叠条 / 图例；双端同值，代码侧 OrganizeDataColors）
  organizeDataPhoto: "#64B5F6"        # Ardot chart/blue
  organizeDataVideo: "#D0BCFF"        # Ardot color/lavender
  organizeDataScreenshot: "#FFB74D"   # Ardot chart/orange
```

```yaml
    - { feature: "整理首页 v3（Hero / 清理建议 / 索引带 / 瓷贴 / 空间卡 / 最近）+ 全部类目页", android: supported, ios: "TODO（/ios-follow 批次：OrganizeHubView.swift 重写；CleanupSuggestions 需同口径实现——similarDupGroupKey 依赖 Android 侧 DuplicateGrouper，iOS 去重数据面 T8 落地后再对齐）" }
```

- [ ] **Step 2: `features/gallery/AGENTS.md` §2.4**

把以 `- **F1 信号与 hub**:` 开头的条目整体替换为：

```markdown
- **整理首页 v3（2026-11-29，spec《2026-11-28-organize-home-redesign-design》）**：`DedupHubContent`（`DedupHomeHub.kt`，只做组装）自上而下 = Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理封面瓷贴 → 空间去哪了 → 最近 → 隐私 caption；区块实现分散在同包 `DedupHubHero.kt` / `DedupHubIndexStrip.kt` / `DedupHubTiles.kt` / `DedupHubStorage.kt` / `DedupHubRecent.kt` + 共用小件 `DedupHubParts.kt` + 页面 token `organize/OrganizeHubTokens.kt`。新信号 blurScore/exposureScore（`BlurAnalyzer` ≤256px 灰度 Laplacian 方差 + 平均亮度，缺分由 `OrganizeRepositoryImpl.backfillQualitySignals` 后台分批补算回写）与 lastViewedAt（查看器打开回写，60s 节流）不变。**Hero 口径变更（决定 D1）**：Hero 主数字 = `CleanupSuggestions.totalBytes`（`domain/organize/CleanupSuggestions.of(items, now)`，与 board / StorageStory 在 `DedupViewModel.organizeBoardStory` 同一次 map 内算出）= 冗余类目仅照片的预选行字节和（完全重复 / 视觉重复 / 过期截图 / App 转存；大文件照片仅列出不计入；低质量两类与一切视频不进建议），不再用 `OrganizeBoard.heroReclaimBytes`（该值与 `StorageStory.reclaimBytes` 保留给手工面与 Agent 既有消费方）；清理建议行与 Agent 清理 spec 的 CleanupCategory 一一对应，M2 接线后 hub 列表改读方案分组。视觉重复按簇计组依赖 `OrganizeItem.similarDupGroupKey`（`DuplicateGrouper.DupInfo.similarGroupKey` = 簇内首个成员 uri）。六张完整类目卡下移到**全部类目页**（`OrganizeCategoriesScreen`，路由 `organize_categories`，「可释放 / 高置信 / 待确认 / 受保护」明细在此）；「重复与相似」改由**去重配置底部弹层**（`DedupOptionsSheet`）承载，内容零改动；索引带数据 = 扫描 Tab 同一 `LibraryCompletion`（无会话时 `TagScanOrchestrator.getDbStats` 本地同公式构造，进页与扫描起止时取一次）；最近 = `UserTaskRegistry.tasks` 的 TAG/去重任务（`OrganizeHubProjections.recentOrganizeTasks`，≤3 行）。「让 AI 整理」主按钮 M2 接线前不渲染（决定 D2）。UI SSOT：`organize.yaml` §2（v3）+ Ardot `organize/hub`
```

把以 `- **hub 存储叙事区（Agent 清理 M1 2026-11-22）**:` 开头的条目整体替换为：

```markdown
- **空间去哪了卡（原 hub 存储叙事区，Agent 清理 M1 → v3 改版）**：`OrganizeStorageSection`（`DedupHubStorage.kt`）= 堆叠条（照片/视频/截图，占比 `OrganizeHubProjections.sharesOf`，数据色 `OrganizeDataColors`）+ 图例 + 来源账 Top3 行（bytes 降序、不含 OTHER，整行可点进来源详情页）+「查看全部来源」展开完整来源列表（含 OTHER——完整列表是 OTHER 的唯一入口，`shouldShowSourceListEntry`；展开态由 `DedupHubContent` 持有，清理建议「聊天转存」行共用并滚动到本卡）+ 新鲜度行（上次分析 + 「立即分析」，去重扫描活性时禁用，「立即分析」经 `PreAnalysisScheduler.runNow(TRIGGER_MANUAL)`）。v2 的两条文字建议行（过期截图 / 聊天转存）已上移为清理建议行，本卡不再重复。数据 = `domain/organize/StorageStory.of(items, board, now)` 纯函数聚合，字节口径全部来自 `OrganizeItem.sizeBytes`
```

在同节 `- **F2 手势快速整理（F2，`features/gallery/swipe/`）**:` 条目里做两处短语替换：
- `hub「滑动整理」渐变主按钮经 `onQuickTidy` 点亮路由` → `hub「滑动整理」瓷贴（v3，封面 = 最近月份封面）经 `onQuickTidy` 点亮路由`
- `hub 主按钮下「按月回顾」OutlinedButton 唤起月份选择对话框` → `「按月回顾」瓷贴（`SwipeMonth.coverUri` 封面）唤起月份选择对话框（`SwipeMonthPickerDialog`）`

- [ ] **Step 3: `androidApp/AGENTS.md` 路由表**

在 `| `OrganizeSource` | `organize_source/{source}` | …` 一行之后加：

```markdown
| `OrganizeCategories` | `organize_categories` | 全部类目页（整理首页 v3，2026-11-29）— 承接从首页下移的六张完整类目卡（可展开去重卡 + 类目卡，含「可释放 / 高置信 / 待确认 / 受保护」明细）；复用 Activity 级 `DedupViewModel`（看板 / 保留策略 / 扫描）；「开始扫描」后 popBackStack 回首页看扫描进度；类目「需先扫描」= popBackStack + `organizeTabRequest = SCAN`；入口 = 整理首页「全部类目 ›」与「更多类目」瓷贴 |
```

- [ ] **Step 4: `PRODUCT.md` 能力表**

两处 `| **整理中心 v2** | …` 行：名称改 `整理中心 v3`，描述末尾（右括号之后、竖线之前）追加 `；首页 v3（2026-11-29）：可安全清理 Hero + 清理建议 + 索引就绪度 + 封面瓷贴 + 空间去哪了 + 最近`。

- [ ] **Step 5: 文档门禁 + 提交**

Run: `python3 scripts/check_doc_sync.py > /tmp/docsync.log 2>&1; echo "exit=$?"; tail -5 /tmp/docsync.log`
Expected: `exit=0`

Run: `python3 -c "import yaml,sys; yaml.safe_load(open('docs/08-UI-SPECS/screens/organize.yaml')); print('yaml ok')"`
Expected: 打印 `yaml ok`（若本机无 PyYAML：`python3 -m pip install pyyaml` 后重跑）

```bash
git add docs/08-UI-SPECS/screens/organize.yaml \
  androidApp/src/main/java/com/mamba/picme/features/gallery/AGENTS.md \
  androidApp/AGENTS.md PRODUCT.md
git commit -m "docs(organize): 整理首页 v3 文档同步（organize.yaml §2 v3 / AGENTS / PRODUCT）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 13: Ardot 正典化

> **落地记录（2026-11-29）**：`organize/hub`（`567:77`，393×852）与 `organize/hub_full`（`566:348`，长页）已转正；旧 hub `267:24`、提案帧与多余副本删除；快照用单帧导出手工并入（全量 `export-ardot-snapshot.py` 对未渲染过的新帧返回 pending、且会带入别页在途变更）。**语言对齐（原计划漏列，事后补做）**：两帧共 52 处文字按仓库惯例绑到 `UI Language` 变量（英文默认 / 中文 / 繁體），其中 46 个为新建变量（值取自 `strings.xml`，样例数据为手工三语）、3 个既有变量的繁體值由简体改正；胶囊开关的两处手绘标签一并绑定。台账 `docs/08-UI-SPECS/screens/lang/organize.csv`（46 → 130 行）与 `ledger.json`（+46 变量）已同步。绑定语法必须是变量 **id**（`characters:"$343:11"`），写变量名会被当成字面文本。正典快照 PNG 因此是英文（与 main 上旧 hub 快照一致）。对齐时顺带把帧改成能容纳长文案：索引带与来源行的进度条改为弹性宽度、图例可换行、同一行瓷贴等高（标题允许两行）——这三点是**代码侧待跟随**的 i18n 修正（图例 `FlowRow`、瓷贴等高 + 标题 `maxLines = 2`）。建议行「完全重复」的副文样例改为与 app 一致的「每组保留一张」，瓷贴副文改为 app 的「N 个项目 · 大小」口径。`comp-*` 单组件规格帧不在本任务范围。

把定稿帧转正、清掉提案帧、过健康检查、快照入库。全程**单会话串行**操作同一 Ardot 文件（Ardot 桌面客户端须已启动并打开 `polang-ui-spec`）。按 `ardot-design-ops` skill 的 S1/S3 执行，下面给出确定性的操作序列。

**Files:**
- Modify（画布）: `polang-ui-spec` Organize 页（`267:21`）
- Modify: `docs/08-UI-SPECS/screens/refs/ardot/`（快照产物）、`components.json`、`health-ignore.txt`（如需豁免）

- [ ] **Step 1: 核对现场**

```bash
python3 scripts/ardot-scan.py --pages Organize=267:21 --out-dir tmp/organize-v3-ardot > /tmp/ardot-scan.log 2>&1; echo "exit=$?"
grep -c "proposal-organize" tmp/organize-v3-ardot/baseline-Organize.jsonl   # 期望 ≥ 3（A / C / hybrid 三帧）
```

记下三个提案帧 id：A = `566:1`、C = `566:171`、定稿 hybrid = `566:348`（若 id 已变，以扫描结果里 `name` 为准）。

- [ ] **Step 2: 长页正典帧（`organize/hub_full`）**

用 Ardot MCP `batch_edit`（fileUrl `https://ardot.tencent.com/file/715061534788814?node_id=267%3A21`）。操作前先 `batch_read` 定稿帧，确认悬浮底栏、导航条、首屏线三个节点的真实 id（不要猜）：

```
U("566:348",{name:"organize/hub_full",x:3575,y:0})
D("<悬浮底栏 floating_tab 节点 id>")
D("<导航条 system_nav_bar 节点 id>")
D("<首屏线 foldLine 节点 id>")
```

- [ ] **Step 3: 首屏正典帧（`organize/hub`，393×852）**

从长页复制出首屏帧并放回原 `organize/hub` 的网格位；悬浮件从旧 hub 帧拷过来（保留选中态覆写）：

```
hub=C("566:348","267:21",{name:"organize/hub",width:393,height:852,x:0,y:0,clipsContent:true})
tab=C("385:119",hub,{})
nav=C("387:63",hub,{})
D("267:24")
```

`385:119` / `387:63` 是旧 `organize/hub` 帧里的悬浮底栏与导航条实例（已带整理项高亮）。若第 1 步扫描显示这两个 id 已不存在，改用 `I(hub,{type:"ref",ref:"385:95",name:"floating_tab",width:300,height:56,x:46.5,y:734})` 与 `I(hub,{type:"ref",ref:"385:107",name:"system_nav_bar",width:393,height:51,x:0,y:801})`（实例选中态需按 `ardot-design-ops` 的「连事实例」配方补）。

- [ ] **Step 4: 清提案帧与页顶说明**

```
D("566:1")
D("566:171")
```

再删掉页顶三条说明文字（name 为 `caption`、y 为 -30、x 分别为 3575 / 4088 / 4601 的三个 TEXT 节点；先 `batch_read` 取 id 再 `D`）。

- [ ] **Step 5: 建议行与瓷贴组件化**

`components.json` 的规矩是 ≥2 处复用即组件化。按 `ardot-design-ops` 的建组件配方（`C` 选代表 → `U(reusable)` 或 `I(parent,{type:"COMPONENT"})` → 其余出现处替换为 `I(parent,{type:"ref",ref:"<组件id>"})` → `D` 旧手绘节点）各抽一个组件：

- `component/organize_suggestion_row`（清理建议行：缩略图 + 标题/副文 + 数值），挂在 Components 页；hub_full 里 5 行改事实例，文案逐行覆写。
- `component/organize_tile`（封面瓷贴），同样处理 6 格。

若实现时间紧，可改为在 `docs/08-UI-SPECS/screens/refs/ardot/health-ignore.txt` 的「OpenUILayouts 版式范式页」同类写法下登记这两组 dup 豁免，并在该文件写明「待收编」——二选一，不许既不组件化也不登记。

- [ ] **Step 6: 健康检查归零**

```bash
rm -rf tmp/organize-v3-ardot && python3 scripts/ardot-scan.py --pages Organize=267:21 Components --out-dir tmp/organize-v3-ardot > /tmp/ardot-scan.log 2>&1; echo "scan exit=$?"
ls tmp/organize-v3-ardot   # 必须同时有 baseline-Organize.jsonl 与 baseline-Components.jsonl，缺一不可
python3 scripts/ardot-health-check.py --jsonl tmp/organize-v3-ardot/baseline-Organize.jsonl \
  --jsonl tmp/organize-v3-ardot/baseline-Components.jsonl \
  --vars tmp/organize-v3-ardot/vars.jsonl \
  --components docs/08-UI-SPECS/screens/refs/ardot/components.json \
  --out-dir tmp/organize-v3-ardot \
  --ignore-file docs/08-UI-SPECS/screens/refs/ardot/health-ignore.txt > /tmp/ardot-health.log 2>&1; echo "exit=$?"
python3 - <<'PY'
import json
health = json.load(open("tmp/organize-v3-ardot/health.json"))
for key in ("literal", "duplicates", "boolean_gaps", "catalog_drift"):
    hits = [item for item in (health.get(key) or []) if "proposal-organize" in json.dumps(item, ensure_ascii=False)]
    print(key, "proposal-related:", len(hits))
PY
```

Expected: 最后一行起四行全是 `proposal-related: 0`（提案帧已不存在）；`literal` 里不得出现 `organize/hub` 路径。Organize 页存量问题（非本批引入）不在本任务修，但**本批不得新增**——若 `organize/hub` 出现在任何一项里，修到消失。

- [ ] **Step 7: 快照入库**

```bash
python3 scripts/export-ardot-snapshot.py > /tmp/ardot-export.log 2>&1; echo "exit=$?"
ls docs/08-UI-SPECS/screens/refs/ardot/ | grep -E "^organize-hub"
git status --short docs/08-UI-SPECS/screens/refs/ardot/ | head -40
```

Expected: 出现 `organize-hub.png` 与 `organize-hub_full.png`；`git status` 里若有**与本次无关**的 refs PNG 变更（上次快照后画布被别处改过），逐个 `git checkout -- <file>` 还原，不要混进本提交；陈旧的帧 PNG 用 `git rm` 清掉。

- [ ] **Step 8: 提交**

```bash
git add docs/08-UI-SPECS/screens/refs/ardot/
git commit -m "feat(design): 整理首页 v3 Ardot 正典化（organize/hub + hub_full，提案帧清理）

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 14: 真机验证

> **验证记录（2026-11-29，构建 `167c77587`，真机 Xiaomi / Android / v1.0.101，8.1k 媒体）——部分完成**
>
> 已在真机核对通过：
> - 首屏（中文、英文，深色）与 Ardot `organize/hub` 一致：Hero、清理建议四行、索引带、自己整理入口；长文案无截断。
> - **对账**：Hero「可安全清理 305.4 MB」= 47.2 + 79.2 + 154.4 + 24.6（完全重复 / 视觉重复 / 过期截图 / 聊天转存的预选字节）✓；空间卡三段 5.7 GB + 6.6 GB + 215.7 MB = 已用 12.5 GB ✓。
> - 索引带两态：扫描进行中显示「索引中 71% · 查看 ›」（随后台扫描实时变化），空闲态首轮显示「索引就绪 70% · 继续扫描 ›」。
> - 瓷贴：滑动整理与按月回顾封面已区分（低质量类目首张预览 / 最新一张非截图照片），同行等高，「更多类目」副文为短标签。
> - 来源列表：「查看全部」展开 / 「收起」折叠；点「聊天转存」行 → 展开并滚到来源列表（相机 / 其他 / 截图 / 微信 / 下载 / QQ）。
> - 入口：任务中心（后台任务页）、全部类目页（六张类目卡）及其中的「重复与相似照片」展开（扫描范围 / 保留规则 / 开始扫描）。
> - 最近：两条任务行（进行中 · N/50、已完成）+ 隐私脚注。
>
> **未在真机核对**（受下述内存问题影响，App 在验证期间反复崩溃）：瓷贴「重复与相似」→ 去重底部弹层、建议行 → 弹层、月份选择对话框、滑动整理页、类目详情入口、保留规则弹层、层叠弹层（弹层内开保留规则）；法语 / 西语 / 浅色主题截图。
>
> **发现：扫描期间进程反复 OOM（非本分支引入，但首页会触发）**
> - 崩溃签名一致：`java.lang.OutOfMemoryError` @ `MediaDao_Impl.getAllMedia`（相册页全量媒体 Flow，本分支未触碰），Java 堆上限 256 MB。
> - 崩溃缓冲区显示今晚 00:13 / 00:35 / 01:02（**早于本分支任何一次装机**，当时装的是别的构建）已有同签名崩溃；本分支验证期间 04:59 / 05:04 / 05:11 又三次。
> - 实测：Florence-2 标签扫描进行时，**相册页**上 Java 堆已分配约 221–229 MB，首页打开时约 230–261 MB（`dumpsys meminfo` 的 Heap Alloc），余量只剩几 MB；任何页面（相册网格 / 首页缩略图 / 8k 条目的投影流水线 / 切语言重建）的正常分配都可能成为压垮的最后一根稻草。
> - 老首页同样订阅同一条 Room 流且是两条订阅，本分支的 retained 数据与老首页同量级；但这是「扫描内存预算」的问题，应在扫描链路解决（预算 / 分批 / 缩小驻留），不在本分支范围。
> - 真机排查时的两次操作失误已记入记忆：盲点坐标误入类目详情页点掉一个预选勾（未落盘）；`A && B; C` 写法让 BACK 在 ABORT 后仍然执行。

**Files:** 无代码改动；截图留在 `tmp/organize-v3-shots/`（不入库）。

- [ ] **Step 1: 装机**

⚠️ 只用 `adb install -r`，**绝不卸载重装**（相册标签/人脸数据会丢）。若报 `INSTALL_FAILED_VERSION_DOWNGRADE`，把工作区的 `versionCode` 改成与真机已装版本一致后重打包，不要用 `adb uninstall`。

```bash
./gradlew :androidApp:assembleDebug > /tmp/build.log 2>&1; echo "exit=$?"; grep -E "BUILD|FAILED" /tmp/build.log
adb install -r androidApp/build/outputs/apk/debug/polang-debug.apk
mkdir -p tmp/organize-v3-shots
```

- [ ] **Step 2: 进整理页，核对首屏**

```bash
adb shell am start -n com.mamba.picme/.MainActivity; sleep 3
python3 scripts/ui_driver.py click --content-description "相册整理"; sleep 2
adb exec-out screencap -p > tmp/organize-v3-shots/01_home_dark_zh.png
python3 scripts/ui_driver.py dump > tmp/organize-v3-shots/01_home.txt
```

Expected（`01_home.txt` 里逐项 grep 命中）：

| 断言 | grep |
|------|------|
| Hero 标签与主数字 | `可安全清理`，其后紧跟一个字节串（如 `489 MB`） |
| 信任副文 | `仅冗余内容` |
| 清理建议标题 | `清理建议` |
| 建议行（有则出现） | `完全重复` / `视觉重复` / `过期截图` / `聊天转存` / `大文件照片` |
| 索引带（未完成时） | `索引就绪` 或 `索引中` |
| 自己整理 | `自己整理`、`全部类目` |
| 首屏不应再出现 | `预计可释放`、`覆盖`、`按月回顾` 作为独立通栏按钮 |

> ui_driver 若只回一行（无障碍服务崩了）：`adb shell am force-stop com.mamba.picme` 后重新 `am start`，不要去改无障碍设置。

- [ ] **Step 3: 对账（Hero = 预选行之和）**

在 `01_home.txt` 里取 Hero 主数字与各行数值，按字节换算后相加，差值应在格式化舍入内（≤ 各行显示精度之和）。把换算过程写进提交说明或 PR 描述。

- [ ] **Step 4: 入口冒烟（现有入口零丢失）**

逐条执行，每条之后 `python3 scripts/ui_driver.py dump | grep` 断言，再 `python3 scripts/ui_driver.py back` 回到首页：

| # | 操作 | 期望 |
|---|------|------|
| 1 | `click --text "滑动整理"` | 进入手势整理页（出现滑动卡片/月份标题）；返回 |
| 2 | `click --text "按月回顾"` | 弹出月份选择（`选择月份`）；点 `取消` |
| 3 | `click --text "重复与相似照片"` | 弹出去重配置底部弹层（出现扫描尺度行与 `开始扫描`）；返回 |
| 4 | `click --text "截图与录屏"` | 进入类目详情页（标题 `截图与录屏`）；返回 |
| 5 | `click --text "大文件"` | 进入类目详情页；返回 |
| 6 | `click --text "更多类目"` | 进入全部类目页（标题 `全部类目`，六张卡齐全）；返回 |
| 7 | `click --text "全部类目"` | 同 6 |
| 8 | 全部类目页内 `click --text "重复与相似照片"` | 展开去重配置三件套；返回 |
| 9 | `click --text "过期截图"`（有则做） | 进入「截图与录屏」详情；返回 |
| 10 | `click --text "聊天转存"`（有则做） | 页面滚到空间卡且来源列表展开（出现 `来源` 标题） |
| 11 | `click --text "查看全部来源"`（有则做） | 来源列表收起/展开切换 |
| 12 | `click --content-description "保留规则"` | 保留规则弹层；返回 |
| 13 | `click --text "继续扫描"` 或 `click --text "查看"` | 切到扫描 Tab（出现 `扫描整理`） |
| 14 | `click --text "任务中心"`（「最近」区块有则做） | 进入任务中心；返回 |

- [ ] **Step 5: Light / Dark × zh / en 截图**

应用内切换（语言在设置里改，主题同理；系统语言对 app 无效）各截一张首屏：

```bash
# 整理页四态：dark_zh / light_zh / dark_en / light_en
adb exec-out screencap -p > tmp/organize-v3-shots/02_home_<state>.png
```

逐张检查：英/法/西长文案不截断（瓷贴副文、状态带、图例）；Light 下卡内说明文字可读；无溢出、无重叠。

- [ ] **Step 6: 回归既有单测与质量门**

Run: `./gradlew :androidApp:testDebugUnitTest > /tmp/test.log 2>&1; echo "exit=$?"; grep -E "FAILED|BUILD" /tmp/test.log | head -5`
Expected: `exit=0`

Run: `./gradlew :androidApp:ktlintCheck :androidApp:detekt > /tmp/lint.log 2>&1; echo "exit=$?"; grep -E "BUILD" /tmp/lint.log`
Expected: `exit=0`

- [ ] **Step 7: 汇报**

把验证结果（截图路径、对账换算、冒烟 14 条通过情况、发现的问题）汇总给审阅者；有问题开新任务修，不要在验证步骤里顺手改代码。

---

## 验收对照（spec §12）

| spec 验收项 | 覆盖任务 |
|------------|---------|
| 首屏可见 Hero 数字、清理建议全部行、索引带 | Task 11 / Task 14 Step 2 |
| Hero = 预选行字节和 | Task 2 单测（`total is the sum of preselected rows` 等）+ Task 14 Step 3 |
| 内容高度 ≤ 1800dp @393 宽 | Task 14 Step 5 截图核对 |
| 现有入口逐项可达 | Task 10（全部类目页）+ Task 11（底部弹层）+ Task 14 Step 4 |
| 视频与低质量不出现在清理建议 | Task 2 单测（`videos never appear`、`each media belongs to at most one row`） |
| Dark/Light × zh/en 截图 + 状态矩阵佐证 | Task 14 Step 5 + Task 3 单测（索引带/瓷贴显隐） |
