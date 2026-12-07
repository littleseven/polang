# 合影组合聚类 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 故事页人物分区后新增"合影"分区：按每张照片实际共现的人物集合（≥2 人、恰好该集合）动态分组，支持二人/三人/任意组合，点组合进相册看恰好该组合的照片。

**Architecture:** 零 schema 变更。`face_embeddings` 轻量投影 Flow → domain 纯函数分组（JVM 可测）→ `PersonViewModel.groupPhotoCombos` StateFlow → 合影分区 / 全部合影页 / 相册 `GalleryViewFilter.COMBO` 过滤态三处消费。

**Tech Stack:** Kotlin、Jetpack Compose（FlowRow 双列网格）、Room（Flow DAO）、 kotlinx.coroutines。

**Spec:** `docs/superpowers/specs/2026-12-07-group-photo-combos-design.md`（同 worktree 内）

**工作区：** `.worktrees/group-photo-combos`，分支 `feat/group-photo-combos`。以下所有相对路径相对该 worktree 根。

## Global Constraints

- [I18N] 用户可见文案五语同步（values / values-zh-rCN / values-zh-rTW / values-es / values-fr），禁止硬编码。
- [PERF] 分组计算在 IO/Default 线程；`face_embeddings` 严禁 `SELECT *` 全列全量（2KB/行 BLOB，CursorWindow 2MB 上限）。
- `MediaDao.getMediaByIds`（`data/local/MediaDao.kt:44`）**不分块**——所有 IN 查询调用侧 `chunked(999)`（SQLite 变量上限）。
- domain 层禁止 import data/repository 具体实现；本功能 domain 纯函数连 data entity 也不依赖（自带轻量模型）。
- 不改既有共现搜索语义；人物区 showAll 筛选不作用于合影分区；无 Room 迁移。
- 每 Task 结束提交一个 commit 到 `feat/group-photo-combos`。

## Review Focus

1. 组合照片 >999 张（如"我 & 配偶"）→ IN 查询崩溃：Task 2/7 分块。
2. 扫描期每张照片写 `face_embeddings` → 分组流重算风暴：Task 4 debounce 500ms。
3. 媒体已删但 embedding 行残留 → photoCount 虚高、封面 null：Task 1 `buildCombos` 只计存活媒体行、空组合剔除（有测试）。
4. 重聚类窗口 persons 行缺失 → 标题丢成员：Task 1 缺失成员用占位（未命名）处理（有测试）。
5. 无合影且故事/人物皆空 → 整页空态条件遗漏新槽位：Task 6 空态判据加 `groupPhotosSection == null`。

---

### Task 1: 分组纯函数 GroupPhotoCombos + JVM 测试

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/domain/person/GroupPhotoCombos.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/domain/person/GroupPhotoCombosTest.kt`

**Interfaces:**
- Produces（后续 Task 2/4/5/7 全部依赖）:
```kotlin
data class GroupPhotoFaceRow(val mediaId: Long, val personId: Long)
data class GroupPhotoMediaInfo(val id: Long, val uri: String, val captureDate: Long, val aestheticScore: Float?)
data class GroupPhotoMember(val personId: Long, val name: String?, val isSelf: Boolean, val faceCount: Int)
data class GroupPhotoCombo(
    val memberIds: List<Long>,            // 升序，组合 key
    val members: List<GroupPhotoMember>,  // 展示序：isSelf > 已命名 > faceCount 降序 > personId 升序
    val photoCount: Int,                  // 只计库中存活媒体
    val coverUri: String?,
    val latestCaptureDate: Long,
)
object GroupPhotoCombos {
    fun groupMediaByCombo(rows: List<GroupPhotoFaceRow>): Map<List<Long>, List<Long>>
    fun buildCombos(
        grouped: Map<List<Long>, List<Long>>,
        persons: Map<Long, GroupPhotoMember>,
        media: List<GroupPhotoMediaInfo>,
    ): List<GroupPhotoCombo>
}
```

- [ ] **Step 1: 写失败测试** `GroupPhotoCombosTest`，覆盖：
  - `groupMediaByCombo`：同一 mediaId 多行同 personId 去重；集合 ≥2 才保留（单行/同一人两张脸不成组）；key 为升序成员列表（行序乱序输入结果一致）。
  - `buildCombos` 恰好集合语义：media1={1,2}、media2={1,2}、media3={1,2,3} → 组合 [1,2] 2 张、组合 [1,2,3] 1 张，media3 不进二人组合。
  - 排序：photoCount 降序 → latestCaptureDate 降序。
  - 成员展示序：isSelf 优先 → 已命名优先 → faceCount 降序 → personId 升序。
  - 封面：aestheticScore 最高者（null 排最后），并列 captureDate 最新；`coverUri` = 该行 uri。
  - Review Focus 3：media 投影缺某 mediaId（已删）→ 不计入 photoCount；某组合全部媒体缺失 → 组合剔除。
  - Review Focus 4：persons 缺某 memberId → 成员以 `GroupPhotoMember(id, null, false, 0)` 占位，组合保留。
  - 空输入 → 空列表。
- [ ] **Step 2: 跑测试确认失败**（类不存在编译失败即红灯）
  Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.person.GroupPhotoCombosTest"`
- [ ] **Step 3: 实现** `GroupPhotoCombos.kt`（纯 Kotlin，无 Android/Room import）
- [ ] **Step 4: 跑测试确认全绿**（同 Step 2 命令）
- [ ] **Step 5: Commit** `feat: add group photo combo grouping pure logic`

### Task 2: DAO 查询（组合派生 Flow + 恰好集合查询 + 封面投影）

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/dao/PersonDao.kt`（`getGroupPhotoMediaIds` 附近追加）
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/MediaDao.kt`（`getMediaByIds` 后追加）

**Interfaces:**
- Consumes: Task 1 的 `GroupPhotoFaceRow` / `GroupPhotoMediaInfo`（Room POJO 映射）。
- Produces:
```kotlin
// PersonDao
fun observeGroupPhotoFaceRows(): Flow<List<GroupPhotoFaceRow>>
suspend fun getExactComboMediaIds(personIds: List<Long>, size: Int): List<Long>
// MediaDao
suspend fun getMediaInfoByIds(ids: List<Long>): List<GroupPhotoMediaInfo>
```

- [ ] **Step 1: 加三个查询**，SQL 逐字用 spec §3.1 / §3.2 / §3.3：
  - `observeGroupPhotoFaceRows`：`SELECT mediaId, personId FROM face_embeddings WHERE personId IS NOT NULL AND mediaId IN (SELECT mediaId FROM face_embeddings WHERE personId IS NOT NULL GROUP BY mediaId HAVING COUNT(DISTINCT personId) >= 2)`，返回 `Flow`。
  - `getExactComboMediaIds`：`SELECT mediaId FROM face_embeddings WHERE personId IS NOT NULL GROUP BY mediaId HAVING COUNT(DISTINCT personId) = :size AND COUNT(DISTINCT CASE WHEN personId IN (:personIds) THEN personId END) = :size`。
  - `getMediaInfoByIds`：`SELECT id, uri, captureDate, aestheticScore FROM media_assets WHERE id IN (:ids)`（MediaEntity 的 `uri`/`captureDate` 列名实现时对照实体确认）。
- [ ] **Step 2: 编译验证**（Room 编译期校验 SQL 与 POJO 映射）
  Run: `./gradlew :androidApp:compileDebugKotlin`，Expected: BUILD SUCCESSFUL
- [ ] **Step 3: Commit** `feat: add group photo combo DAO queries`

### Task 3: 五语 strings 键

**Files:**
- Modify: `androidApp/src/main/res/values/strings.xml`、`values-zh-rCN/strings.xml`、`values-zh-rTW/strings.xml`、`values-es/strings.xml`、`values-fr/strings.xml`（各加在 `person_unnamed` 附近）

**Interfaces:**
- Produces: `memory_section_group_photos` / `group_photo_name_separator` / `group_photo_self_name` / `group_photo_card_subtitle` / `group_photo_empty` 五键五语。

- [ ] **Step 1: 加键**（zh-CN 基准）：
  - `memory_section_group_photos` = 合影 / Group photos / 合影 / Fotos de grupo / Photos de groupe
  - `group_photo_name_separator` = "、"（zh 两档）/ " & "（en/es/fr）
  - `group_photo_self_name` = 我 / Me / 我 / Yo / Moi
  - `group_photo_card_subtitle` = "%1$d 人 · %2$d 张" / "%1$d people · %2$d photos" / "%1$d 人 · %2$d 張" / "%1$d personas · %2$d fotos" / "%1$d personnes · %2$d photos"
  - `group_photo_empty` = 扫描照片后，多人合影会按人物组合自动分组 / Group photos by the people in them will appear here after a photo scan / 掃描照片後，多人合影會按人物組合自動分組 / Tras escanear tus fotos, las fotos de grupo se agruparán por las personas que aparecen / Après un scan, les photos de groupe seront regroupées par personnes
- [ ] **Step 2: 编译验证资源** `./gradlew :androidApp:compileDebugKotlin` 通过（资源链接错误会在此暴露）。
- [ ] **Step 3: Commit** `feat: add group photo strings in five languages`

### Task 4: PersonViewModel.groupPhotoCombos 流

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/person/PersonViewModel.kt`

**Interfaces:**
- Consumes: Task 1 纯函数、Task 2 DAO。
- Produces: `val groupPhotoCombos: StateFlow<List<GroupPhotoCombo>>`（Task 6/8 消费）。

- [ ] **Step 1: 加流**
```kotlin
val groupPhotoCombos: StateFlow<List<GroupPhotoCombo>> =
    combine(
        db.personDao().observeGroupPhotoFaceRows().debounce(500),  // Review Focus 2：扫描期防抖
        db.personDao().observeAll(),
    ) { rows, persons -> rows to persons }
        .map { (rows, persons) ->
            val grouped = GroupPhotoCombos.groupMediaByCombo(rows)
            val media = grouped.values.flatten().distinct()
                .chunked(999).flatMap { db.mediaDao().getMediaInfoByIds(it) }  // Review Focus 1
            GroupPhotoCombos.buildCombos(
                grouped,
                persons.associate { p -> p.personId to GroupPhotoMember(p.personId, p.name, p.isSelf, p.faceCount) },
                media,
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, WhileSubscribed(5000), emptyList())
```
  （`personRepository` 已有 `getAllPersons` 但本流直接用 `db.personDao()`，与 `load()` 内现有用法一致。）
- [ ] **Step 2: 编译验证** `./gradlew :androidApp:compileDebugKotlin` 通过。
- [ ] **Step 3: Commit** `feat: expose group photo combos stream from PersonViewModel`

### Task 5: 合影卡片与分区 UI

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/person/components/GroupPhotoTexts.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/person/components/GroupPhotoCard.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/person/components/GroupPhotoSection.kt`

**Interfaces:**
- Consumes: Task 1 `GroupPhotoCombo`、Task 3 strings。
- Produces:
```kotlin
object GroupPhotoTexts {
    fun title(context: Context, combo: GroupPhotoCombo): String    // 成员名 joinToString(separator)；未命名 isSelf → group_photo_self_name，其他未命名 → person_unnamed(personId)
    fun subtitle(context: Context, combo: GroupPhotoCombo): String // group_photo_card_subtitle(memberIds.size, photoCount)
}
@Composable fun GroupPhotoCard(combo: GroupPhotoCombo, onClick: () -> Unit, modifier: Modifier = Modifier)
@Composable fun GroupPhotoSection(
    combos: List<GroupPhotoCombo>,
    onComboClick: (GroupPhotoCombo) -> Unit,
    onViewAllClick: () -> Unit,
    modifier: Modifier = Modifier,
)  // 内部只展示 combos.take(4)
```

- [ ] **Step 1: `GroupPhotoTexts`**（普通 Context 函数，Compose 与 MainPagerHost/MainActivity 跳转 label 共用，仿 `MemoryTexts` 的 I18N 收口）。
- [ ] **Step 2: `GroupPhotoCard`**：仿 `PersonListItem` 外观——Card r16 / 2dp elevation / surfaceContainerLow；封面 `Box(aspectRatio(1f)).clickable(onClick)` + Coil `AsyncImage`（`ImageRequest.size(512).crossfade(false)`，无封面时 surfaceVariant 占位 + 合影图标 `Icons.Outlined.Group`）+ 右下角张数角标（复用 `R.plurals.people_photos_count`，样式抄 PersonListItem.CountBadge：黑 60% 胶囊 11sp）；文字区 padding 12：标题 15sp SemiBold maxLines=1 ellipsis + 副行 12sp onSurfaceVariant（top 6）。整卡 `semantics { contentDescription = "$title · $subtitle" }`。
- [ ] **Step 3: `GroupPhotoSection`**：结构照抄 `PersonSection`——分区头（`memory_section_group_photos` + `memory_view_all`，17sp SemiBold / 12sp）+ `BoxWithConstraints` 卡宽 `(maxWidth - MemoryPageTokens.cardSpacing - 1.dp) / 2` + `FlowRow(maxItemsInEachRow = 2)`，渲染 `combos.take(4)`。
- [ ] **Step 4: 编译验证** `./gradlew :androidApp:compileDebugKotlin` 通过。
- [ ] **Step 5: Commit** `feat: add group photo card and section UI`

### Task 6: MemoryScreen 槽位 + MemoriesHomeRoute + MainPagerHost 接线

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/memories/MemoryScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/memories/MemoriesHomeRoute.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/main/MainPagerHost.kt`（MemoriesHomeRoute 调用处 :306-324）

**Interfaces:**
- Consumes: Task 4 流、Task 5 组件。
- Produces: `MemoryScreen` 新参数 `groupPhotosSection: (@Composable () -> Unit)? = null`；`MemoriesHomeRoute` 新参数 `onComboClick: (GroupPhotoCombo) -> Unit`、`onViewAllGroupPhotos: () -> Unit`。

- [ ] **Step 1: MemoryScreen** 加 `groupPhotosSection` 槽位：LazyColumn 在 `people_section` item 之后加 `item(key = "group_photos_section")`；整页空态判据改 `sections.isEmpty() && peopleSection == null && groupPhotosSection == null`（Review Focus 5）；KDoc 槽位说明同步。
- [ ] **Step 2: MemoriesHomeRoute** 加两参数；`val groupPhotoCombos by personViewModel.groupPhotoCombos.collectAsStateWithLifecycle()`；`MemoryScreen(..., groupPhotosSection = if (groupPhotoCombos.isNotEmpty()) { { GroupPhotoSection(groupPhotoCombos, onComboClick, onViewAllGroupPhotos) } } else null)`。
- [ ] **Step 3: MainPagerHost** 调用处接线：
  - `onViewAllGroupPhotos = { navController.navigate(Screen.GroupPhotoList.route, navOptions { launchSingleTop = true }) }`（Screen 对象 Task 8 定义，本 Task 可先引用、随 Task 8 一并编译，或调整顺序先建 Screen——实现时把 Screen.kt 的新增挪到本 Task 先行提交亦可，但不拆细）。
  - `onComboClick = { combo -> onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.COMBO, personIds = combo.memberIds, label = GroupPhotoTexts.title(context, combo))) }`（`GalleryViewRequest` 扩展在 Task 7；本 Task 与 Task 7 一起编译验证）。
- [ ] **Step 4: 编译验证**（可与 Task 7 合并跑一次）`./gradlew :androidApp:compileDebugKotlin`。
- [ ] **Step 5: Commit** `feat: wire group photo section into stories feed`

### Task 7: GalleryViewFilter.COMBO 相册过滤态

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/GalleryScreen.kt`（:121-124 声明、:270-335 `applyViewFilter`、:337 起 `LaunchedEffect(viewFilterRequest)` 占位逻辑）

**Interfaces:**
- Consumes: Task 2 `getExactComboMediaIds`。
- Produces: `enum GalleryViewFilter { …, COMBO }`；`data class GalleryViewRequest(val filter: GalleryViewFilter, val city: String? = null, val personIds: List<Long>? = null, val label: String? = null)`。

- [ ] **Step 1: 扩展枚举与请求数据类**（既有构造点全用命名/默认参数，零改动）。
- [ ] **Step 2: `applyViewFilter` COMBO 分支**：label = `request.label.orEmpty()`；取数 = `db.personDao().getExactComboMediaIds(request.personIds.orEmpty(), request.personIds.orEmpty().size)` → 空则 emptyList → 否则 `ids.chunked(999).flatMap { db.mediaDao().getMediaByIds(it) }`（Review Focus 1）→ `toMediaAsset()` → captureDate 降序。personIds 为空时直接空结果，不发起 SQL。
- [ ] **Step 3: 占位逻辑**：`LaunchedEffect(viewFilterRequest)` 内若有按 filter 的占位 label 分支（现硬编码默认文案），COMBO 用 `request.label.orEmpty()` 占位，避免加载期闪"AI 已打标"。
- [ ] **Step 4: 编译验证** `./gradlew :androidApp:compileDebugKotlin` 通过（when 穷尽性检查会强制补齐所有分支）。
- [ ] **Step 5: Commit** `feat: add exact-combo gallery view filter`

### Task 8: 全部合影页 + 路由

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/person/GroupPhotoListScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/navigation/Screen.kt`（`PersonList` 后加 `data object GroupPhotoList : Screen("group_photo_list")`）
- Modify: `androidApp/src/main/java/com/mamba/picme/MainActivity.kt`（`PersonList` 注册块 :706-722 后追加）

**Interfaces:**
- Consumes: Task 4/5/7。
- Produces: `Screen.GroupPhotoList`（route `group_photo_list`）；`@Composable fun GroupPhotoListScreen(personViewModel: PersonViewModel, onComboClick: (GroupPhotoCombo) -> Unit, onBack: () -> Unit)`。

- [ ] **Step 1: Screen.kt 加路由对象**。
- [ ] **Step 2: GroupPhotoListScreen**：仿 `PersonListScreen` 轻量结构——`AppTopBar(title = stringResource(R.string.memory_section_group_photos), onBack = onBack)` + 空态（`group_photo_empty` 居中）或 `LazyVerticalGrid(GridCells.Fixed(2))` 双列 `GroupPhotoCard`（key = `combo.memberIds.joinToString(",")`）；数据 `personViewModel.groupPhotoCombos.collectAsStateWithLifecycle()`；**不调** `reconcileAndLoad()`（纯组合浏览页，不触发聚类维护）。
- [ ] **Step 3: MainActivity 注册**：`composable(Screen.GroupPhotoList.route)`；`onComboClick = { combo -> navController.popBackStack(); galleryViewRequest = GalleryViewRequest(GalleryViewFilter.COMBO, personIds = combo.memberIds, label = GroupPhotoTexts.title(context, combo)); switchMainPage(MAIN_PAGE_GALLERY) }`（`galleryViewRequest` 状态变量名以其在 MainActivity 的现有声明为准；context 用局部/应用上下文均可取 string）。
- [ ] **Step 4: 编译验证** `./gradlew :androidApp:compileDebugKotlin` 通过。
- [ ] **Step 5: Commit** `feat: add all group photos list page and route`

### Task 9: 全量验证 + 真机闭环

- [ ] **Step 1: 单测** `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.domain.person.GroupPhotoCombosTest"` 全绿。
- [ ] **Step 2: 编译 + 安装** `./gradlew :androidApp:assembleDebug` → `adb install -r`（用项目 `android-build-debug` / `dev-loop` 技能通道）。
- [ ] **Step 3: 真机验证**（adb + ui-driver）：
  - 故事页人物区后出现「合影」分区，组合卡标题/片数正确（设备需已有聚类数据；无数据时先跑扫描）。
  - 点组合卡 → 相册恰好该组合照片；返回故事页正常。
  - 「全部」→ 全部合影页 → 点卡 → 相册过滤态。
  - 人物改名后回故事页，组合标题更新。
- [ ] **Step 4: detekt/门禁** `./scripts/ai-gate.sh`（若耗时过长至少跑 detekt 与 doc-sync 检查）。

### Task 10: 文档同步（DoD）

- [ ] **Step 1:** `docs/01-PRODUCT/FEATURES.md` 人物分区小节后补合影分区段落（组合语义/入口/恰好集合口径）。
- [ ] **Step 2:** 新增 `docs/08-UI-SPECS/screens/group-photos.yaml`（分区/卡片/全部页/COMBO 过滤态规格 + iOS 平台差异登记待跟随）。
- [ ] **Step 3:** `androidApp/AGENTS.md` §1.2 路由表补 `group_photo_list`、§2 功能层 Person 行补合影组件；`features/gallery/AGENTS.md` §2.12 feed 结构补合影槽位。
- [ ] **Step 4: Commit** `docs: sync group photo combo feature docs`。

---

## Self-Review 记录

- Spec 覆盖：§3.1/3.2/3.3→Task 2，§3.4→Task 1，§4.1→Task 5/6，§4.2→Task 8，§4.3→Task 6/7/8，§5→Task 1（排序/成员序）+Task 5（标题/副行），§6→Task 4，§7→Task 3，§8→Task 1/9，§9→Task 10。
- 顺序说明：Task 6 引用 Task 7/8 的类型，编译集中在 Task 6 Step 4 / Task 7 Step 4 / Task 8 Step 4 逐步通过即可（Kotlin 单模块编译，中间态红编译可接受，Task 8 末全绿）。
- 已知取舍：Task 6/7/8 编译耦合已注明；真机样本构造依赖设备既有聚类数据，扫描触发走既有入口。
