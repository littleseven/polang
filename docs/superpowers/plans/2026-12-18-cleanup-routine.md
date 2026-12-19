# 地区化精细清理与周期提醒 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 端实现地区头部 App 的精细清理策略、AI/手动双入口、周期分析与 Chat 去重提醒，验证后发布 debug 遛狗包，再进行 iOS 对等。

**Architecture:** `AppSourceCatalog` 与周期/提醒策略使用纯 Kotlin；现有 `CleanupCandidateGrouper` 继续统一首页和方案账。AlarmManager 只唤醒，`CleanupRoutineCoordinator` 只分析和产生 pending；Chat 激活时独立发布提醒 Artifact，方案审批与回收站链路不变。不给冻结的 `ChatViewModel` 加字段或方法。

**Tech Stack:** Kotlin / Jetpack Compose / Room 既有 CleanupPlan JSON / DataStore / AlarmManager / shared KMP kotlinx.serialization / JUnit。

**工作区：** `.worktrees/cleanup-routine`，分支 `feat/cleanup-routine`。以下路径均相对该 worktree。

**设计输入：** `docs/superpowers/specs/2026-12-18-cleanup-routine-design.md`。基线 `:androidApp:testDebugUnitTest` 已通过。

---

## 文件结构

- `domain/organize/AppSourceCatalog.kt`：App/地区/目录/角色目录与路径裁定。
- `domain/organize/CleanupSourcePolicy.kt`：角色预选策略、宽限期与 keeper 优先级。
- `domain/routine/CleanupRoutineModels.kt`：周期配置、摘要、pending 与动作状态。
- `domain/routine/CleanupRoutineSchedule.kt`：周/月下届纯函数。
- `domain/routine/CleanupReminderPolicy.kt`：提醒阈值与抑制裁决。
- `domain/routine/CleanupRoutineRepository.kt`：周期状态存储接口。
- `domain/routine/CleanupRoutineCoordinator.kt`：运行周期、生成摘要、发布 pending、执行卡片动作。
- `data/preferences/DataStoreCleanupRoutineRepository.kt`：DataStore 持久化，不存 URI/路径/OCR。
- `service/organize/CleanupRoutineScheduler.kt` / `CleanupRoutineReceiver.kt`：非精确闹钟与系统事件重排。
- `features/gallery/routine/CleanupRoutineSheet.kt`：周期设置 UI。
- `features/chat/components/CleanupReminderPartBlock.kt`：提醒卡及持久动作态。
- `data/local/cleanup/ChatCleanupReminderPublisher.kt`：Artifact 发布与 `deliveredCycleId` 幂等。

---

### Task 1: 地区化 App 来源目录

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/organize/AppSourceCatalog.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/AppSource.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeResources.kt`
- Modify: `androidApp/src/main/res/values/strings.xml` 及 `values-zh-rCN`、`values-zh-rTW`、`values-es`、`values-fr` 的 `strings.xml`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/AppSourceCatalogTest.kt`

- [ ] **Step 1: 写失败测试**

```kotlin
package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSourceCatalogTest {
    @Test
    fun `package segment wins over DCIM and aliases do not substring match`() {
        assertEquals(AppSource.WHATSAPP, resolveAppSource("DCIM/WhatsApp/Media/WhatsApp Images").source)
        assertEquals(AppSource.OTHER, resolveAppSource("Pictures/MYQQFILES").source)
        assertEquals(AppSource.QQ, resolveAppSource("Android/media/com.tencent.mobileqq/Tencent/QQfile_recv").source)
    }

    @Test
    fun `origin distinguishes received sent saved and unknown`() {
        assertEquals(AppOrigin.RECEIVED, resolveAppSource("WhatsApp/Media/WhatsApp Images").origin)
        assertEquals(AppOrigin.SENT_COPY, resolveAppSource("WhatsApp/Media/WhatsApp Images/Sent").origin)
        assertEquals(AppOrigin.SAVED, resolveAppSource("Pictures/Instagram").origin)
        assertEquals(AppOrigin.UNKNOWN, resolveAppSource("Android/media/com.zhiliaoapp.musically/new-cache").origin)
    }

    @Test
    fun `regional catalog covers the approved apps`() {
        val expected = setOf(
            AppSource.WECHAT, AppSource.QQ, AppSource.DOUYIN, AppSource.XIAOHONGSHU,
            AppSource.KUAISHOU, AppSource.WEIBO, AppSource.WHATSAPP, AppSource.TELEGRAM,
            AppSource.INSTAGRAM, AppSource.MESSENGER, AppSource.FACEBOOK, AppSource.TIKTOK,
            AppSource.SNAPCHAT, AppSource.X, AppSource.PINTEREST, AppSource.SIGNAL,
            AppSource.LINE, AppSource.KAKAO_TALK, AppSource.ZALO, AppSource.VIBER,
        )
        assertEquals(expected, AppSourceCatalog.rules.map { it.source }.toSet())
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.AppSourceCatalogTest"`
Expected: 编译失败，`AppSourceCatalog` / `resolveAppSource` / 新枚举不存在。

- [ ] **Step 3: 实现目录与裁定**

```kotlin
enum class AppRegion { SYSTEM, CHINA, GLOBAL, JAPAN, KOREA, VIETNAM, EASTERN_EUROPE }
enum class AppOrigin { CAMERA, RECEIVED, SENT_COPY, SAVED, CREATED, STICKER, DOWNLOAD, SCREENSHOT, UNKNOWN }

data class ResolvedAppSource(
    val source: AppSource,
    val origin: AppOrigin,
    val region: AppRegion,
    val matchedRuleId: String,
    val capturedAt: Long = 0L,
)

data class AppSourceRule(
    val id: String,
    val source: AppSource,
    val region: AppRegion,
    val packageNames: Set<String>,
    val folderAliases: Set<String>,
    val receivedFolders: Set<String> = emptySet(),
    val savedFolders: Set<String> = emptySet(),
    val createdFolders: Set<String> = emptySet(),
    val stickerFolders: Set<String> = emptySet(),
)

fun resolveAppSource(relativePath: String?): ResolvedAppSource {
    val path = relativePath.orEmpty().replace('\\', '/').uppercase(Locale.ROOT)
    val segments = path.split('/').filter { it.isNotEmpty() }.toSet()
    if (segments.any { it == "SCREENSHOTS" || it == "截屏" }) {
        return ResolvedAppSource(AppSource.SCREENSHOTS, AppOrigin.SCREENSHOT, AppRegion.SYSTEM, "system.screenshot")
    }
    val rule = AppSourceCatalog.rules.firstOrNull { candidate ->
        candidate.packageNames.any { it.uppercase(Locale.ROOT) in segments } ||
            candidate.folderAliases.any { it.uppercase(Locale.ROOT) in segments }
    }
    if (rule != null) {
        val origin = when {
            "SENT" in segments -> AppOrigin.SENT_COPY
            rule.createdFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.CREATED
            rule.stickerFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.STICKER
            rule.savedFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.SAVED
            rule.receivedFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.RECEIVED
            else -> AppOrigin.UNKNOWN
        }
        return ResolvedAppSource(rule.source, origin, rule.region, rule.id)
    }
    if ("DCIM" in segments) return ResolvedAppSource(AppSource.CAMERA, AppOrigin.CAMERA, AppRegion.SYSTEM, "system.camera")
    if ("DOWNLOAD" in segments) return ResolvedAppSource(AppSource.DOWNLOAD, AppOrigin.DOWNLOAD, AppRegion.SYSTEM, "system.download")
    return ResolvedAppSource(AppSource.OTHER, AppOrigin.UNKNOWN, AppRegion.SYSTEM, "system.other")
}
```

`AppSourceCatalog.rules` 为每个获批 App 写一条完整规则，包名分别为：微信 `com.tencent.mm`；QQ `com.tencent.mobileqq`；抖音 `com.ss.android.ugc.aweme`；小红书 `com.xingin.xhs`；快手 `com.smile.gifmaker`；微博 `com.sina.weibo`；WhatsApp `com.whatsapp`；Telegram `org.telegram.messenger`；Instagram `com.instagram.android`；Messenger `com.facebook.orca`；Facebook `com.facebook.katana`；TikTok `com.zhiliaoapp.musically`；Snapchat `com.snapchat.android`；X `com.twitter.android`；Pinterest `com.pinterest`；Signal `org.thoughtcrime.securesms`；LINE `jp.naver.line.android`；KakaoTalk `com.kakao.talk`；Zalo `com.zing.zalo`；Viber `com.viber.voip`。目录别名使用各产品公开媒体目录名；只有明确接收语义的目录进入 `receivedFolders`，用户保存/创作目录分别进入 `savedFolders` / `createdFolders`，其余未识别子目录一律落 `AppOrigin.UNKNOWN`。

保留 `appSourceOf` 为 `resolveAppSource(path).source` 的兼容委托。所有新品牌在五语资源中使用相同品牌名；`appSourceLabelRes` 和 `appSourceIcon` 穷举新增值。

- [ ] **Step 4: 跑目录及既有来源测试**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.*" --tests "com.mamba.picme.features.gallery.organize.OrganizeSourceViewModelTest"`
Expected: PASS；旧 `AppSourceTest` 的宽泛 QQ 反例如有新增断言同步保留。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/organize/AppSource.kt androidApp/src/main/java/com/mamba/picme/domain/organize/AppSourceCatalog.kt androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeResources.kt androidApp/src/main/res/values*/strings.xml androidApp/src/test/java/com/mamba/picme/domain/organize/AppSourceCatalogTest.kt
git commit -m "feat(organize): add regional app source catalog"
```

---

### Task 2: 精细预选策略与方案 AppOrigin

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupSourcePolicy.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/CleanupCandidateGroups.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlan.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/CleanupPlanCodec.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanGroups.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/CleanupSourcePolicyTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/CleanupCandidateGrouperTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/local/cleanup/CleanupPlanCodecTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanBucketUiTest.kt`

- [ ] **Step 1: 写失败测试**

```kotlin
package com.mamba.picme.domain.organize

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupSourcePolicyTest {
    private val now = 200L * DAY

    @Test
    fun `received waits ninety days and saved never preselects`() {
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.RECEIVED, now - 89L * DAY), now, viewedAt = null))
        assertTrue(shouldPreselectAppMedia(sourceAt(AppOrigin.RECEIVED, now - 90L * DAY), now, viewedAt = null))
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.SAVED, now - 90L * DAY), now, viewedAt = null))
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.RECEIVED, now - 90L * DAY), now, viewedAt = now - DAY))
    }

    @Test
    fun `sent requires a non sent survivor`() {
        assertTrue(shouldPreselectAppMedia(sourceAt(AppOrigin.SENT_COPY, now - 100L * DAY), now, null, true))
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.SENT_COPY, now - 100L * DAY), now, null, false))
    }

    private fun sourceAt(origin: AppOrigin, capturedAt: Long) = ResolvedAppSource(
        source = AppSource.WHATSAPP,
        origin = origin,
        region = AppRegion.GLOBAL,
        matchedRuleId = "whatsapp.media",
        capturedAt = capturedAt,
    )

    companion object {
        private const val DAY = 24L * 3600 * 1000
    }
}
```

新增方案测试固定：89/90 天边界、Saved/Created/Unknown 不预选、Sent 有/无原图、整组 Sent 留一、keeper 优先非 Sent、旧 JSON 无 `origin` 解码为 null、方案 bucket 以 `category + sourceApp + origin` 分节。

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.CleanupSourcePolicyTest" --tests "com.mamba.picme.data.local.cleanup.CleanupPlanCodecTest" --tests "com.mamba.picme.features.gallery.cleanup.CleanupPlanBucketUiTest"`
Expected: 编译失败，策略函数与 `origin` 字段不存在。

- [ ] **Step 3: 实现策略与模型穿透**

```kotlin
const val APP_MEDIA_GRACE_MS: Long = 90L * 24 * 3600 * 1000

fun shouldPreselectAppMedia(
    resolved: ResolvedAppSource,
    now: Long,
    viewedAt: Long?,
    hasNonSentSurvivor: Boolean = false,
): Boolean {
    if (viewedAt != null) return false
    return when (resolved.origin) {
        AppOrigin.RECEIVED, AppOrigin.STICKER -> now - resolved.capturedAt >= APP_MEDIA_GRACE_MS
        AppOrigin.SENT_COPY -> hasNonSentSurvivor
        AppOrigin.CAMERA, AppOrigin.SAVED, AppOrigin.CREATED,
        AppOrigin.DOWNLOAD, AppOrigin.SCREENSHOT, AppOrigin.UNKNOWN -> false
    }
}
```

`OrganizeItem` 经 `resolvedSourceOf(item)` 扩展函数把真实 `captureDate` 填入 `ResolvedAppSource.capturedAt`。只有目录明确为接收/表情专用的规则进入可预选集合，普通 Instagram/Facebook 等保存目录始终仅列出。`CleanupCandidateGroup`、`CleanupPlanGroup` 增加 `origin: AppOrigin? = null`；codec 用 `optString("origin", "")` 安全解码。bucket key 改为 `Triple(category, sourceApp, origin)`，标题追加 `appOriginLabelRes(origin)`。

重复 keeper 比较器先比较 `origin == SENT_COPY` 的降序优先级，再沿用 `SIZE_THEN_URI`；用户 `mustKeep` 不变。App 转存组成员含全部相关照片，`preselectedUris` 只收策略通过且保护闸通过的成员。

- [ ] **Step 4: 跑清理全量相关测试**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.organize.*" --tests "com.mamba.picme.domain.cleanup.*" --tests "com.mamba.picme.data.local.cleanup.*" --tests "com.mamba.picme.features.gallery.cleanup.*"`
Expected: PASS；Hero 与方案预选合计对账。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/organize androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlan.kt androidApp/src/main/java/com/mamba/picme/data/local/cleanup/CleanupPlanCodec.kt androidApp/src/main/java/com/mamba/picme/features/gallery/cleanup/CleanupPlanGroups.kt androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeResources.kt androidApp/src/main/res/values*/strings.xml androidApp/src/test/java/com/mamba/picme/domain/organize androidApp/src/test/java/com/mamba/picme/domain/cleanup androidApp/src/test/java/com/mamba/picme/data/local/cleanup androidApp/src/test/java/com/mamba/picme/features/gallery/cleanup
git commit -m "feat(cleanup): apply origin-aware selection policies"
```

---

### Task 3: AI/手动双入口与来源滑动队列

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHubHero.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeHubProjections.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/organize/OrganizeSourceScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/navigation/Screen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/MainActivity.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/swipe/SwipeReviewViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/swipe/SwipeQueueBuilder.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/organize/OrganizeHubProjectionsTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/swipe/SwipeQueueBuilderTest.kt`

- [ ] **Step 1: 写失败测试**

```kotlin
private fun item(uri: String, path: String, isVideo: Boolean = false) = OrganizeItem(
    uri = uri,
    isVideo = isVideo,
    captureDate = 1_700_000_000_000L,
    sizeBytes = 1024L,
    relativePath = path,
    ocrText = null,
    pixelArea = null,
    labels = null,
    hasFace = false,
    aestheticScore = null,
    faceQualityScore = null,
)

@Test
fun `source filter includes only the requested app and still excludes video`() {
    val wechat = item("wechat", "Pictures/WeChat")
    val whatsapp = item("whatsapp", "WhatsApp/Media/WhatsApp Images")
    val video = item("video", "Pictures/WeChat", isVideo = true)
    val queue = SwipeQueueBuilder.build(items = listOf(wechat, whatsapp, video), source = AppSource.WECHAT)
    assertEquals(listOf(wechat.uri), queue.map { it.uri })
}

@Test
fun `quick tidy tile is removed but month review remains`() {
    val board = OrganizeBoard(categories = emptyList(), heroReclaimBytes = 0L, heroReviewCount = 0)
    val tiles = OrganizeHubProjections.organizeTilesOf(board, null, null, hasMonths = true)
    val actions = tiles.filterIsInstance<OrganizeTile.Action>()
    assertFalse(actions.any { it.kind == OrganizeTileAction.QUICK_TIDY })
    assertTrue(actions.any { it.kind == OrganizeTileAction.MONTH_REVIEW })
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.swipe.SwipeQueueBuilderTest" --tests "com.mamba.picme.domain.organize.OrganizeHubProjectionsTest"`
Expected: `source` 参数与 QuickTidy 移除断言失败。

- [ ] **Step 3: 实现双按钮和队列过滤**

Hero 按钮行使用以下结构，AI 隐藏时手动按钮 `weight(1f)` 自然占满：

```kotlin
Row(
    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    if (showAiButton) {
        OrganizeHubAiButton(
            onStartAiCleanup = onStartAiCleanup,
            opening = aiCleanupOpening,
            modifier = Modifier.weight(1f),
        )
    }
    OutlinedButton(
        onClick = onQuickTidy,
        modifier = Modifier.weight(1f).height(44.dp),
        shape = RoundedCornerShape(22.dp),
    ) {
        Text(stringResource(R.string.org_manual_cleanup_cta))
    }
}
```

`SwipeQueueBuilder.build` 增加 `source: AppSource? = null`，首段过滤加入 `(source == null || resolveAppSource(item.relativePath).source == source)`。路由改为 `swipe_review?monthStart={monthStart}&source={source}`，`source` 缺省空串；非法值与 `OrganizeSource` 一样弹栈，不得回退全量。`OrganizeSourceScreen` 顶栏 actions 增加 `TextButton`「滑动清理」，回调 `onSwipeSource(viewModel.source)`，MainActivity 导航到带 source 的 SwipeReview。

- [ ] **Step 4: 跑手动入口与滑动回归**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.swipe.*" --tests "com.mamba.picme.features.gallery.swipe.*" --tests "com.mamba.picme.domain.organize.OrganizeHubProjectionsTest"`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery androidApp/src/main/java/com/mamba/picme/domain/organize/OrganizeHubProjections.kt androidApp/src/main/java/com/mamba/picme/domain/swipe androidApp/src/main/java/com/mamba/picme/navigation/Screen.kt androidApp/src/main/java/com/mamba/picme/MainActivity.kt androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt androidApp/src/main/res/values*/strings.xml androidApp/src/test/java/com/mamba/picme/domain/organize/OrganizeHubProjectionsTest.kt androidApp/src/test/java/com/mamba/picme/domain/swipe
git commit -m "feat(organize): promote manual swipe cleanup beside AI"
```

---

### Task 4: 周期模型、存储与时间计算

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/routine/CleanupRoutineModels.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/routine/CleanupRoutineSchedule.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/routine/CleanupRoutineRepository.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/preferences/DataStoreCleanupRoutineRepository.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/routine/CleanupRoutineScheduleTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/preferences/DataStoreCleanupRoutineRepositoryTest.kt`

- [ ] **Step 1: 写时间计算失败测试**

```kotlin
private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
private fun at(value: String): ZonedDateTime = LocalDateTime.parse(value).atZone(zone)

@Test
fun `monthly schedule clamps to the last day and rolls year`() {
    val schedule = CleanupSchedule(cadence = CleanupCadence.MONTHLY, dayOfMonth = 31, hour = 20)
    assertEquals("2026-02-28T20:00", nextCleanupRun(schedule, at("2026-02-01T09:00"))?.toLocalDateTime().toString())
    assertEquals("2027-01-31T20:00", nextCleanupRun(schedule, at("2026-12-31T20:00"))?.toLocalDateTime().toString())
}

@Test
fun `off has no next run`() {
    assertNull(nextCleanupRun(CleanupSchedule(), at("2026-12-18T09:00")))
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.routine.CleanupRoutineScheduleTest"`
Expected: 编译失败，周期模型不存在。

- [ ] **Step 3: 实现模型、时间与 DataStore**

```kotlin
enum class CleanupCadence { OFF, WEEKLY, MONTHLY }
enum class CleanupReminderActionState { PENDING, OPENED, IGNORED, DISABLED }

data class CleanupSchedule(
    val cadence: CleanupCadence = CleanupCadence.OFF,
    val hour: Int = 20,
    val minute: Int = 0,
    val dayOfWeek: Int = 7,
    val dayOfMonth: Int = 1,
)

data class CleanupRoutineSummary(
    val cycleId: String,
    val candidateCount: Int,
    val reclaimBytes: Long,
    val newCandidateCount: Int,
    val deltaBytes: Long,
    val topSources: List<AppSource>,
    val analyzedAt: Long,
)

data class CleanupReminderRecord(
    val summary: CleanupRoutineSummary,
    val state: CleanupReminderActionState = CleanupReminderActionState.PENDING,
    val deliveredCycleId: String? = null,
)
```

仓库提供 `schedule: Flow<CleanupSchedule>`、`snapshot(): CleanupRoutineSnapshot`、`updateSchedule`、`savePending`、`markReminder`、`markDelivered`、`reminderState(cycleId)` 与上次已展示摘要读写。DataStore 使用类型化 key；topSources 以逗号连接枚举名，读失败时 schedule 回 OFF，其他摘要字段回空，不擅自开启任务。时间实现使用 `java.time`，本任务只放 Android domain，禁止为了日期计算引入新库。

```kotlin
fun nextCleanupRun(schedule: CleanupSchedule, now: ZonedDateTime): ZonedDateTime? {
    if (schedule.cadence == CleanupCadence.OFF) return null
    val time = LocalTime.of(schedule.hour, schedule.minute)
    return when (schedule.cadence) {
        CleanupCadence.OFF -> null
        CleanupCadence.WEEKLY -> {
            val daysAhead = (schedule.dayOfWeek - now.dayOfWeek.value).mod(7)
            val first = now.toLocalDate().plusDays(daysAhead.toLong()).atTime(time).atZone(now.zone)
            if (first.isAfter(now)) first else first.plusWeeks(1)
        }
        CleanupCadence.MONTHLY -> {
            val firstMonth = YearMonth.from(now)
            val first = firstMonth.atDay(minOf(schedule.dayOfMonth, firstMonth.lengthOfMonth())).atTime(time).atZone(now.zone)
            if (first.isAfter(now)) {
                first
            } else {
                val nextMonth = firstMonth.plusMonths(1)
                nextMonth.atDay(minOf(schedule.dayOfMonth, nextMonth.lengthOfMonth())).atTime(time).atZone(now.zone)
            }
        }
    }
}
```

- [ ] **Step 4: 跑时间与存储测试**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.routine.*" --tests "com.mamba.picme.data.preferences.DataStoreCleanupRoutineRepositoryTest"`
Expected: 周/月、月末、跨年、DST、OFF、损坏枚举和跨实例状态恢复均 PASS。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/routine androidApp/src/main/java/com/mamba/picme/data/preferences/DataStoreCleanupRoutineRepository.kt androidApp/src/test/java/com/mamba/picme/domain/routine androidApp/src/test/java/com/mamba/picme/data/preferences/DataStoreCleanupRoutineRepositoryTest.kt
git commit -m "feat(routine): add persisted cleanup schedules"
```

---

### Task 5: 周期汇总与提醒抑制策略

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/routine/CleanupReminderPolicy.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/domain/routine/CleanupRoutineCoordinator.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlanRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/RoomCleanupPlanRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/dao/CleanupPlanDao.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/routine/CleanupReminderPolicyTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/routine/CleanupRoutineCoordinatorTest.kt`

- [ ] **Step 1: 写失败策略测试**

```kotlin
@Test
fun `first reminder needs ten items or fifty mib`() {
    assertTrue(shouldCreateReminder(summary(count = 10, bytes = 0), previous = null, lastCompletedAt = null, executing = false, now = NOW))
    assertTrue(shouldCreateReminder(summary(count = 1, bytes = 50L * 1024 * 1024), previous = null, lastCompletedAt = null, executing = false, now = NOW))
    assertFalse(shouldCreateReminder(summary(count = 9, bytes = 49L * 1024 * 1024), previous = null, lastCompletedAt = null, executing = false, now = NOW))
}

@Test
fun `later reminders need a delta and respect completion cooldown`() {
    val previous = summary(count = 100, bytes = 100L * 1024 * 1024)
    assertFalse(shouldCreateReminder(summary(count = 109, bytes = previous.reclaimBytes), previous, null, false, NOW))
    assertFalse(shouldCreateReminder(summary(count = 120, bytes = previous.reclaimBytes), previous, NOW - 6L * DAY, false, NOW))
}

private fun summary(count: Int, bytes: Long) = CleanupRoutineSummary(
    cycleId = "2026-W51",
    candidateCount = count,
    reclaimBytes = bytes,
    newCandidateCount = count,
    deltaBytes = bytes,
    topSources = listOf(AppSource.WECHAT),
    analyzedAt = NOW,
)

private const val NOW = 1_800_000_000_000L
private const val DAY = 24L * 3600 * 1000
```

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.routine.CleanupReminderPolicyTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现策略与协调器**

```kotlin
const val REMINDER_MIN_COUNT = 10
const val REMINDER_MIN_BYTES = 50L * 1024 * 1024
const val COMPLETION_COOLDOWN_MS = 7L * 24 * 3600 * 1000

fun shouldCreateReminder(
    current: CleanupRoutineSummary,
    previous: CleanupRoutineSummary?,
    lastCompletedAt: Long?,
    executing: Boolean,
    now: Long,
): Boolean {
    if (executing) return false
    if (lastCompletedAt != null && now - lastCompletedAt < COMPLETION_COOLDOWN_MS) return false
    val baseline = previous ?: CleanupRoutineSummary(current.cycleId, 0, 0, 0, 0, emptyList(), 0)
    return current.candidateCount - baseline.candidateCount >= REMINDER_MIN_COUNT ||
        current.reclaimBytes - baseline.reclaimBytes >= REMINDER_MIN_BYTES
}
```

协调器 `runDue(cycleId)` 依次刷新元数据、按条件请求去重、读 `loadItems()` 与保护信号、经同一个 `CleanupCandidateGrouper` 计算摘要。`CleanupPlanRepository` 增加 `latestCompletedAt(): Long?` 与 `hasActiveExecution(): Boolean`，DAO 分别用 `MAX(completedAt) WHERE status='COMPLETED'` 和 `EXISTS status='EXECUTING'` 实现，无表迁移。保存 pending 前排下一周期；异常只记日志，不发新卡。

- [ ] **Step 4: 跑协调器及既有方案仓库测试**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.routine.*" --tests "com.mamba.picme.data.local.cleanup.RoomCleanupPlanRepositoryTest"`
Expected: 首次阈值、增量、7 天冷却、执行中抑制、pending 替换、同周期幂等全 PASS。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/routine androidApp/src/main/java/com/mamba/picme/domain/cleanup/CleanupPlanRepository.kt androidApp/src/main/java/com/mamba/picme/data/local/cleanup/RoomCleanupPlanRepository.kt androidApp/src/main/java/com/mamba/picme/data/local/dao/CleanupPlanDao.kt androidApp/src/test/java/com/mamba/picme/domain/routine androidApp/src/test/java/com/mamba/picme/data/local/cleanup/RoomCleanupPlanRepositoryTest.kt
git commit -m "feat(routine): summarize cleanup cycles with reminder suppression"
```

---

### Task 6: AlarmManager 循环调度与组合根

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/service/organize/CleanupRoutineScheduler.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/service/organize/CleanupRoutineReceiver.kt`
- Modify: `androidApp/src/main/AndroidManifest.xml`
- Modify: `androidApp/src/main/java/com/mamba/picme/PoLangApplication.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/service/organize/PreAnalysisScheduler.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/service/organize/CleanupRoutineSchedulerTest.kt`

- [ ] **Step 1: 写调度测试**

用 fake alarm gate 验证：OFF 取消 PendingIntent 且不排期；WEEKLY/MONTHLY 使用 `setAndAllowWhileIdle`；重复设置只更新同一个 request code；receiver 对自定义 action、BOOT、TIME_SET、TIMEZONE_CHANGED 都先重排，只有自定义周期 action 才 `runDue`。

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.service.organize.CleanupRoutineSchedulerTest"`
Expected: 编译失败，调度器不存在。

- [ ] **Step 3: 实现调度与接线**

```kotlin
fun reschedule(schedule: CleanupSchedule, now: ZonedDateTime = ZonedDateTime.now(zone)) {
    alarmManager.cancel(pendingIntent)
    val triggerAt = nextCleanupRun(schedule, now)?.toInstant()?.toEpochMilli() ?: return
    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
}
```

使用独立 request code `10046` 和 action `com.mamba.picme.organize.CLEANUP_ROUTINE_ALARM`。Receiver 监听该 action、BOOT_COMPLETED、TIME_SET、TIMEZONE_CHANGED；所有事件重排，仅周期 action 调 `runDue(cycleId)`。`PreAnalysisScheduler` 增加 `TRIGGER_CLEANUP_ROUTINE`，该触发允许轻量元数据刷新，但 pHash 仍受充电/息屏/TAG/去重互斥守卫。AppContainer 提供 repository/coordinator/scheduler/publisher，Application 启动重排，不自动开启 OFF 用户。

- [ ] **Step 4: 跑调度与既有预分析测试**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.service.organize.*" --tests "com.mamba.picme.domain.organize.PreAnalysisConditionsTest"`
Expected: PASS，未新增精确闹钟调用。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/AndroidManifest.xml androidApp/src/main/java/com/mamba/picme/service/organize androidApp/src/main/java/com/mamba/picme/PoLangApplication.kt androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt androidApp/src/test/java/com/mamba/picme/service/organize
git commit -m "feat(routine): schedule recurring local cleanup analysis"
```

---

### Task 7: shared 清理提醒 part 与 Artifact 契约

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/MessagePart.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/ChatListFlattener.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/artifact/Artifact.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/artifact/ArtifactPresentationPolicy.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/MessagePartsCodecTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/ChatListFlattenerTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/artifact/ArtifactPresentationPolicyTest.kt`

- [ ] **Step 1: 写失败契约测试**

```kotlin
@Test
fun cleanupReminderRoundTrip() {
    val part = MessagePart.CleanupReminder(
        partId = "p0", cycleId = "2026-W51", candidateCount = 12,
        reclaimBytes = 1024, topSources = listOf("WECHAT"), analyzedAt = 123L,
    )
    val decoded = MessagePartsCodec.decode(MessagePartsCodec.encode(listOf(part)))
    assertEquals(part, decoded?.single())
    assertEquals(PartCategory.DATA, part.category)
}
```

另断言 flattener 产出 `TYPE_CLEANUP_REMINDER`、Artifact kind 映射 `CLEANUP_REMINDER`、模型输入剥离 data part。

- [ ] **Step 2: 跑 shared 测试确认失败**

Run: `JITPACK=true ./gradlew :shared:jvmTest --tests "*MessagePartsCodecTest" --tests "*ChatListFlattenerTest" --tests "*ArtifactPresentationPolicyTest"`
Expected: 编译失败，新 part/kind 不存在。

- [ ] **Step 3: 实现契约**

```kotlin
@Serializable
@SerialName("data_cleanup_reminder")
data class CleanupReminder(
    override val partId: String,
    val cycleId: String,
    val candidateCount: Int,
    val reclaimBytes: Long,
    val topSources: List<String> = emptyList(),
    val analyzedAt: Long,
) : MessagePart {
    override val category: PartCategory get() = PartCategory.DATA
}
```

在 `ArtifactKind` / `RendererHint` 增 `CLEANUP_REMINDER`，flattener 增加独立桶，Artifact presentation policy 映射。更新附近过时值域注释为 17 值，不新增任何 LLM 回灌路径。

- [ ] **Step 4: 跑 shared 全量验证**

Run: `JITPACK=true ./gradlew :shared:jvmTest :shared:assemble`
Expected: BUILD SUCCESSFUL，含 iOS metadata 编译。

- [ ] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/domain/chat shared/src/commonMain/kotlin/com/mamba/picme/domain/artifact shared/src/commonTest/kotlin/com/mamba/picme/domain/chat shared/src/commonTest/kotlin/com/mamba/picme/domain/artifact
git commit -m "feat(chat): add cleanup reminder artifact contract"
```

---

### Task 8: Chat 提醒发布器、卡片与动作

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/cleanup/ChatCleanupReminderPublisher.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/components/CleanupReminderPartBlock.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/main/MainPagerHost.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/MainActivity.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Modify: `androidApp/src/main/res/values/strings.xml` 及另外四语
- Test: `androidApp/src/test/java/com/mamba/picme/data/local/cleanup/ChatCleanupReminderPublisherTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/components/CleanupReminderCardUiTest.kt`

- [ ] **Step 1: 写发布与动作失败测试**

发布器测试固定：同 `deliveredCycleId` 第二次发布 0 次；无效 session 不发布且 pending 保留；新 cycle 可发布；artifact/task id 为 `cleanup_reminder:<cycleId>`。卡片 UI 纯函数测试固定：PENDING 显示三动作，OPENED 显示已生成方案，IGNORED 显示已忽略，DISABLED 显示已关闭。

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.data.local.cleanup.ChatCleanupReminderPublisherTest" --tests "com.mamba.picme.features.chat.components.CleanupReminderCardUiTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现发布器与卡片**

发布内容使用 `ArtifactContent.Text(MessagePartsCodec.encodePart(part), "application/x-cleanup-reminder")`，`TaskArtifactDelivery.publish` 后 `markDelivered(cycleId)`；发布失败不写 delivered。`ChatScreen` 新增三个窄参数：提醒状态流/打开/忽略/关闭由 `MainActivity` 注入；`MainPagerHost` 在 Chat 成为 active page 且 sessionId 有效时调用独立 `deliverPending(sessionId)`。不修改 `ChatViewModel`。

「查看本轮方案」先 `markReminder(OPENED)`，复用 MainActivity 现有 `openCleanupPlan(null)`；「本次忽略」和「关闭定期提醒」只改周期状态，不删除历史消息。卡片读取 `CleanupRoutineRepository.reminderState(cycleId)`，品牌来源 id 经 `appSourceLabelRes` 转五语文案。

- [ ] **Step 4: 跑 Chat 与 Artifact 架构守卫**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.data.local.cleanup.*" --tests "com.mamba.picme.features.chat.components.*" && python3 scripts/check_artifact_architecture.py`
Expected: PASS，生产发布仅经 TaskArtifactDelivery。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/data/local/cleanup/ChatCleanupReminderPublisher.kt androidApp/src/main/java/com/mamba/picme/features/chat/components/CleanupReminderPartBlock.kt androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt androidApp/src/main/java/com/mamba/picme/features/main/MainPagerHost.kt androidApp/src/main/java/com/mamba/picme/MainActivity.kt androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt androidApp/src/main/res/values*/strings.xml androidApp/src/test/java/com/mamba/picme/data/local/cleanup/ChatCleanupReminderPublisherTest.kt androidApp/src/test/java/com/mamba/picme/features/chat/components/CleanupReminderCardUiTest.kt
git commit -m "feat(chat): deliver deduplicated cleanup reminder cards"
```

---

### Task 9: 定期整理设置与调试触发

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/routine/CleanupRoutineSheet.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/gallery/routine/CleanupRoutineViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeHub.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/dedup/DedupHomeScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Modify: `androidApp/src/main/res/values/strings.xml` 及另外四语
- Test: `androidApp/src/test/java/com/mamba/picme/features/gallery/routine/CleanupRoutineViewModelTest.kt`

- [ ] **Step 1: 写设置状态失败测试**

验证默认 OFF；选择 WEEKLY 显示星期与时间，MONTHLY 显示日期与时间；保存调用 `updateSchedule + reschedule`；关闭调用取消；测试触发使用当前周期 id 且不改变用户所选时间。

- [ ] **Step 2: 跑测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.features.gallery.routine.CleanupRoutineViewModelTest"`
Expected: 编译失败。

- [ ] **Step 3: 实现设置弹层**

使用现有 `ModalBottomSheet`、分段按钮和既有时间选择组件；无既有时间选择组件时用数字 hour/minute 输入与范围校验，不新增库。保存前校验 `hour in 0..23`、`minute in 0..59`、`dayOfWeek in 1..7`、`dayOfMonth in 1..31`，错误不关闭弹层且不写存储。整理首页「定期整理」行显示 OFF 或下次运行时间。

调试触发入口仅放现有 Debug 页，正式用户页不出现「立即跑本轮」按钮；Debug action 调同一个 `runDue`，保证真机可重复验证幂等。

- [ ] **Step 4: 跑 ViewModel 与五语检查**

Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.features.gallery.routine.*" && python3 -c 'import xml.etree.ElementTree as E; from pathlib import Path; root=Path("androidApp/src/main/res"); dirs=["values","values-zh-rCN","values-zh-rTW","values-es","values-fr"]; keys=[{node.attrib["name"] for node in E.parse(root/d/"strings.xml").getroot() if "name" in node.attrib} for d in dirs]; assert all(keys[0] == current for current in keys[1:]), "five-locale resource key mismatch"'`
Expected: PASS，五语 name 键集合完全一致。

- [ ] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery/routine androidApp/src/main/java/com/mamba/picme/features/gallery/dedup androidApp/src/main/java/com/mamba/picme/features/debug androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt androidApp/src/main/res/values*/strings.xml androidApp/src/test/java/com/mamba/picme/features/gallery/routine
git commit -m "feat(organize): add recurring cleanup settings"
```

---

### Task 10: 文档、全量验证与遛狗包

**Files:**
- Modify: `PRODUCT.md`
- Modify: `docs/01-PRODUCT/FEATURES.md`
- Modify: `androidApp/AGENTS.md`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/AGENTS.md`
- Modify: `shared/AGENTS.md`
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_PROTOCOL_TECH_SPEC.md`
- Modify: `docs/08-UI-SPECS/screens/organize.yaml`
- Modify: `docs/08-UI-SPECS/screens/chat.yaml`
- Modify: `docs/superpowers/README.md`

- [ ] **Step 1: 固化 UI 与长期文档**

更新双按钮、来源角色分节、周期设置、提醒卡、闹钟与隐私边界；`organize.yaml` 和 `chat.yaml` 是后续 iOS 唯一输入。docs/superpowers README 补录本 plan。

- [ ] **Step 2: 全量自动验证**

```bash
./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug
JITPACK=true ./gradlew :shared:jvmTest :shared:assemble
./scripts/ai-gate.sh
```

Expected: 全部 BUILD SUCCESSFUL / PASS，无新增 detekt baseline、Artifact 架构或五语错误。

- [ ] **Step 3: 真机闭环**

```bash
./scripts/auto-dev-loop.sh --quick
```

按 spec §9.2 验证双按钮、来源队列、Received/Sent/Saved、周期重复触发、Chat 单卡、忽略/关闭跨重启、方案批准前零写。保存 zh-CN 与 EN 暗色截图；失败先定位根因，不跳过验收。

- [ ] **Step 4: 提交 Android 交付**

```bash
git add PRODUCT.md docs androidApp/AGENTS.md androidApp/src/main/java/com/mamba/picme/features/gallery/AGENTS.md shared/AGENTS.md
git commit -m "docs: finalize regional cleanup routine behavior"
```

- [ ] **Step 5: 发布遛狗包**

```bash
./scripts/ota-publish.sh
```

Expected: debug APK 构建并上传成功，记录 versionCode、下载地址与上传结果。发布完成后向用户报告，再调用 `ios-follow` 进行 iOS spec 翻译与双端验收；不得在 Android 未验收时提前开始 iOS。
