# 合影组合聚类（二人/三人合影）设计

> 日期：2026-12-07
> 状态：待用户批准
> 范围：Android 一期；iOS 按 PARITY 流程后续 `/ios-follow` 跟随

## 1. 背景与目标

用户想要"二人合影、三人合影"这样的聚类，且明确为**任意人物组合**（不只围绕"我"）：例如"我 & 张三"的二人合影（恰好这两人、无第三者）、"张三 & 李四"的二人合影、"我 & 张三 & 李四"的三人合影。

现状：

- `face_embeddings` 表已持久化"每张人脸 → mediaId + personId"，一图多脸的多对多关系现成（`data/local/entity/FaceEmbeddingEntity.kt`）。
- 已有"合照"整体过滤（≥2 个不同人物混在一起，`PersonDao.getGroupPhotoMediaIds`，`PersonDao.kt:124-132`）与共现搜索（`getMediaByPersonsCooccurrence`，"包含这 N 人"但**不排斥第三者**）。
- 没有任何"按人物组合分组"的实体、UI 或 TODO。

目标：在**故事页人物分区旁边**新增"合影"分区，把照片按"实际共现的人物集合"分组展示，点进任意组合可浏览恰好该组合的全部照片。

## 2. 需求定义

- 每张照片取其**已识别的人物集合**（`face_embeddings` 中 `personId IS NOT NULL` 的去重集合）；集合大小 ≥2 的照片参与合影分组。
- 人物集合完全相同的照片归为一组 = 一个"合影组合"。二人组合即二人合影，三人组合即三人合影，四人及以上同理按具体组合分组。
- **只展示真实出现过的组合**，不枚举排列组合。
- 组合**动态派生、不落库**：全量重聚类后未命名人物的 personId 会变（`TagGenerationScheduler.kt:1338-1384` 仅已命名/是我的人物保 id），动态计算天然免疫 id 漂移；改名/标记"我"/重聚类后分区自动刷新。
- "我"无特殊逻辑，`is_self` 人物只是普通成员（"我 & 张三"自然成立），仅在成员排序上优先（见 §5）。

### 非目标（一期不做）

- 不在封面圈出人脸框（人脸框坐标未持久化，需全库重扫，不值）。
- 不做组合相册的命名、导出、隐藏。
- 不改既有共现搜索语义（"我和小明的合照"搜索维持现状）。
- 不做 iOS 实现（登记平台差异，待 `/ios-follow`）。
- 不做"只显示已命名人物组合"等筛选；人物区顶栏的 showAll 筛选**不作用于**合影分区。

## 3. 数据层

### 3.1 组合派生查询（新增，`PersonDao`）

轻量两列投影（**严禁 SELECT \***——`face_embeddings` 含 2KB/行 BLOB，全列全量读取会撞 CursorWindow，见 `data/AGENTS.md` §4）：

```sql
SELECT mediaId, personId FROM face_embeddings
WHERE personId IS NOT NULL
  AND mediaId IN (
    SELECT mediaId FROM face_embeddings
    WHERE personId IS NOT NULL
    GROUP BY mediaId
    HAVING COUNT(DISTINCT personId) >= 2
  )
```

返回 `Flow<List<GroupPhotoFaceRow(mediaId: Long, personId: Long)>>`，Room 观察 `face_embeddings` 表变更自动重发。行数 = 合影照片的人脸归属行数（数千行两列 Long，无 CursorWindow 风险）。

### 3.2 组合详情查询（新增，`PersonDao`）

"恰好该人物集合"语义（与现有共现查询的关键差异：排斥集合外人物）：

```sql
SELECT mediaId FROM face_embeddings
WHERE personId IS NOT NULL
GROUP BY mediaId
HAVING COUNT(DISTINCT personId) = :size
   AND COUNT(DISTINCT CASE WHEN personId IN (:personIds) THEN personId END) = :size
```

`size = personIds.size`。集合恰好相等才命中。

### 3.3 封面取数

组合的 mediaIds → `MediaDao` 新增四列轻量投影查询（id / uri / captureDate / aestheticScore），**调用侧显式分块 IN（≤999）**——注意 `MediaDao.getMediaByIds` 本身**不**分块（`MediaDao.kt:44` 裸 IN），分块只存在于 `MediaRepositoryImpl.getMediaByIds`；minSdk 24 / SQLite 999 变量上限，大组合（如"我 & 配偶"超 999 张）不分块会直接崩溃。禁止全列加载（`data/AGENTS.md` §4 的 OOM 教训）。封面 = 组内 aestheticScore 最高（null 排最后），并列取 captureDate 最新。

photoCount 只计库中仍存在的媒体行；封面取数后为空（媒体已删）的组合整体剔除。

### 3.4 分组纯函数（新增，`domain/person/GroupPhotoCombos.kt`）

输入 = §3.1 行集 + persons 快照 + 封面投影，输出 `List<GroupPhotoCombo>`：

```kotlin
data class GroupPhotoCombo(
    val memberIds: List<Long>,      // 升序，组合 key
    val members: List<PersonEntity>, // 展示序，见 §5
    val photoCount: Int,
    val coverUri: String?,
    val latestCaptureDate: Long,
)
```

分组逻辑 JVM 可测（仿 `OrganizeHubProjections` 先例）：按 mediaId 聚合成人物集合 → 按升序成员 id 列表分组 → 计算片数/封面/最新拍摄时间 → 排序。

## 4. UI 结构

### 4.1 合影分区（故事页 feed，人物分区之后）

- 宿主：`MemoriesHomeRoute`（`features/gallery/memories/MemoriesHomeRoute.kt:171-189` 现有 `peopleSection` 槽位同法），经 `MemoryScreen` 新增 `groupPhotosSection` 槽位挂在人物分区**之后**；组合为空时宿主持 `null` 不渲染（同人物区规则）。
- 新组件 `features/person/components/GroupPhotoSection.kt`：分区头（标题 `memory_section_group_photos`「合影」17sp SemiBold + 右侧「全部」`memory_view_all` → `group_photo_list` 路由）+ **双列竖排 FlowRow 网格**（卡宽 =（行宽-12-1)/2，`MemoryPageTokens` 同人物区），feed 内只显示排序后**前 4 个**组合。
- 新组件 `GroupPhotoCard.kt`：1:1 封面（Coil size(512)、crossfade(false)）+ 张数角标 + 标题行（组合名，maxLines=1 ellipsis）+ 副行（N 人 · M 张）。无行内改名、无更多菜单（组合一期不可编辑）。投影/圆角对齐 `PersonListItem`。

### 4.2 全部合影页

- 新路由 `Screen.GroupPhotoList`（`group_photo_list`），注册进 `MainActivity` NavHost（同 `person_list` 先例）。
- `GroupPhotoListScreen`：轻量双列 LazyVerticalGrid + 同一 ViewModel Room 流；顶栏返回 + 标题「合影」；空态文案 `group_photo_empty`（"扫描照片后，多人合影会按人物组合自动分组"五语）。

### 4.3 组合详情 = 相册组合过滤态

复用现有确定性视图通道（`GalleryScreen.kt:121-124` 的 `GalleryViewFilter` / `GalleryViewRequest` / `viewFilterRequest`）：

- `GalleryViewFilter` 新增 `COMBO`；`GalleryViewRequest` 新增两个可选参数：`personIds: List<Long>?`（仅 COMBO 使用）与 `label: String?`（展示文案，同 `city` 参数形状）——`applyViewFilter` 拿不到 persons，label 由发起方直接给组合名，避免加载期占位闪默认文案。
- `GalleryScreen.applyViewFilter` 新增分支：调 §3.2 查询取 mediaIds → **显式分块（≤999）** `MediaDao.getMediaByIds` 取回 → captureDate 降序；`searchQuery` = request.label；`isPersonFilter = true` 复用"防抖不接管"语义。
- 接线（已核实）：分区卡片点击 → 把现有 `onRequestGalleryView` 通道（`MainPagerHost.kt:85`，目前只接给 OrganizeHomeRoute）穿进 `MemoriesHomeRoute` 供合影分区使用；全部页卡片点击仿 `PersonListScreen` 接线（`MainActivity.kt:709` 先例：pop → 置 `galleryViewRequest` → `switchMainPage` 回相册页）。过滤态关闭返回故事页沿用现有机制（`GalleryScreen.kt:703`）。

## 5. 展示规则

- **组合排序**：photoCount 降序 → latestCaptureDate 降序。
- **成员展示序**：是我（is_self）优先 → 已命名优先 → faceCount 降序 → personId 升序兜底（确定性）。
- **组合名**：成员名以分隔符连接，分隔符走五语键 `group_photo_name_separator`（zh-CN/zh-TW「、」，EN「 & 」，ES/FR「 & 」）；未命名成员复用现有 `person_unnamed`（"人物 %1$s"，参数 = personId）；**未命名但 is_self 的成员显示新键 `group_photo_self_name`（我 / Me / 我 / Yo / Moi）**——"这是我"不填名字是常见情况，主例"我 & 张三"不能显示成"人物 3 & 张三"。
- **副行**：新键 `group_photo_card_subtitle`（"%1$d 人 · %2$d 张"五语）。
- 无组合 → 分区整体不渲染，无占位。

## 6. ViewModel 与线程

- `PersonViewModel` 新增 `groupPhotoCombos: StateFlow<List<GroupPhotoCombo>>`：`combine(§3.1 Flow, PersonDao.observeAll)` → 封面投影查询（分块、IO）→ §3.4 纯函数分组 → `flowOn(Dispatchers.IO)` → `stateIn(WhileSubscribed(5000), emptyList())`。分组合计在后台线程，遵守 `[PERF]` 与 `data/AGENTS.md` §2.3。
- **扫描期防抖**：主页面 Pager 四页常驻组合（`beyondViewportPageCount`），本流在 Activity 存活期持续被订阅，而扫描时每张照片都会写 `face_embeddings` 触发表变更——上游加 debounce（如 500ms）防逐张重算；UI 侧 `collectAsStateWithLifecycle`。
- 封面新鲜度：流只观察 `face_embeddings` 与 `persons`，事后补写的美学分不触发封面重选，接受（下一次表变更自然刷新）。
- `face_embeddings(mediaId)` 无索引，§3.1/§3.2 为全表扫描——一期保持"无 schema 变更"，真机测量后再决定是否加索引。
- 全部合影页复用同一 Activity 级 `PersonViewModel`（同 `PersonListScreen` 先例）。

## 7. 五语键清单（values / values-zh-rCN / values-zh-rTW / values-es / values-fr 同步）

| 键 | 用途 |
|---|---|
| `memory_section_group_photos` | 分区标题「合影 / Group photos」 |
| `group_photo_name_separator` | 组合名分隔符 |
| `group_photo_self_name` | 未命名"我"成员名「我 / Me」 |
| `group_photo_card_subtitle` | 副行「N 人 · M 张」 |
| `group_photo_empty` | 全部页空态 |

复用：`memory_view_all`、`person_unnamed`。

## 8. 测试

- `GroupPhotoCombosTest`（JVM）：恰好集合分组（含"二人照里有第三张未聚类的脸仍算二人组合"口径）、未命名人物参与、组合排序、成员展示序、封面选择（美学分优先/缺分取最新）、空输入、单人脸照片不参与。
- 真机闭环：构造含二人/三人合影的样本库 → 编译安装 → 分区/全部页/组合过滤态截图验证。

## 9. 文档同步（DoD）

- `docs/01-PRODUCT/FEATURES.md`：人物分区小节后补合影分区交互段落。
- 新增 `docs/08-UI-SPECS/screens/group-photos.yaml`：分区/卡片/全部页/相册 COMBO 过滤态规格 + iOS 平台差异登记（待跟随）。
- `androidApp/AGENTS.md` §1.2 路由表补 `group_photo_list`；`features/gallery/AGENTS.md` §2.12 feed 结构补合影槽位说明。
- 无 Room schema 变更（纯派生查询），无迁移。
- 交付合 main 前本过程文档按沉淀管线 `git rm`。

## 10. 验收标准

1. 二人/三人合影分别按具体组合成卡，片数正确；含第三人的照片不进二人组合。
2. 点卡片进相册恰好该组合的照片集；返回故事页路径正常。
3. 人物改名/标记"我"后组合标题即时更新；全量重聚类后组合自动跟随、无残留旧组合。
4. 无合影时分区不占位；五语无硬编码字符串。
5. 故事页滚动无卡顿（分组在 IO/Default，无全列大表读取）。
