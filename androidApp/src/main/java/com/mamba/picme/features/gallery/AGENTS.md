# 相册模块技术实现规范 (Gallery)

> **边界声明（Boundary Statement）**
> - 本文档仅承载本模块的实现细节（架构、代码约束、检查清单）。
> - 产品目标与验收口径以 `PRODUCT.md` 为准；交互流程与体验规则以 `docs/01-PRODUCT/FEATURES.md` 为准。
> - 顶层治理规则（角色协作、全局红线、文档流程）以根目录 `AGENTS.md` 为准。
> - 相册自然语言搜索的完整链路以 `docs/03-TECHNICAL-SPECS/GALLERY_SEARCH.md` 为唯一事实来源（SSOT）。
> - 禁止将模块级实现细节回填到顶层 `AGENTS.md`；跨模块或专项技术内容应下沉到对应模块文档或 `docs/*_TECH_SPEC.md`。

> **版本**: 1.10
> **状态**: 生效中
> **最后更新**: 2026-12-12
> **维护者**: 项目开发者

**模块定位**: 应用默认首页，提供智能聚类相册浏览、媒体查看器、批量操作功能；支持端侧自然语言搜索；语音 Agent 面板提供自然语言交互入口。二级能力入口：悬浮底部 Tab（共享 `MainFloatingBottomBar`，四项带标签，本页相册项高亮）+ 顶栏（模型中心/设置）+ 相册页右滑（故事+人物合并页）。主页面四项导航与 Pager 页序的归属口径以 `androidApp/AGENTS.md` §1.2 为准。

**主要维护者**: 项目开发者

**阅读对象**: RD、QA、AI Agent

## 1. 核心产品逻辑 (Core Product Logic)

- **[PERF] 高刷流畅滚动**: 1000+ 张照片滑动保持 60fps，缩略图加载跟手无白屏
- **[LOCAL] 纯本地聚类**: 人脸分组、重复检测全部在设备端完成，严禁上传云端
- **[SEARCH] 自然语言搜索**: 检索与召回纯本地推理，结构化召回优先，语义召回补充，无需联网；但 Chat 场景的搜索意图（`SearchIntent`）由远程 LLM 生成后传入本地搜索（Gallery 入口搜索则完全本地）
- **[I18N] 多语言支持**: 分组标题、操作按钮必须提取到 strings.xml
- **[FEEDBACK] 流体动效**: 图片展开/收起跟随手指轨迹，缩放平移过渡自然
- **[MEMORY] 内存优化**: LruCache 限制上限，OOM 时自动降级清晰度

## 2. 技术实现规范 (Technical Implementation)

### 2.1 智能聚类引擎 (Grouping Engine)

**技术规范**:
- **分组模式**:
  - `NONE`: 按时间倒序平铺
  - `DATE`: 按日期分组（今天、昨天、本周、本月）
  - `PERSON`: 按人物聚类（人脸检测走 beauty-engine `FaceDetectorManager`，MediaPipe 468→106 点主链路 + MNN 备选；人脸 embedding 由 MNN Glint360K R100 生成，TAG Pass 2 经 DBSCAN 聚类）。分组按 `media_assets.faceId` 聚合，该列由 Pass 1 流式增量聚类（`FaceClusterEngine.assignStoredEmbeddings`）与 Pass 2 DBSCAN 共同回写；存量缺失由 `PersonDao.reconcilePersons` 的 `backfillFaceIdsFromEmbeddings` 幂等回填
  - `LANDSCAPE`: 风景照片单独分组，匹配 `labels` 中的风景相关 `scene` 或 `tags`（如「风景」「山脉」「海边」「landscape」等）
  - `SWIMWEAR`: 匹配 `labels` 中的泳装相关标签（如「泳衣」「比基尼」「swimsuit」「bikini」）
  - `SEXY`: 匹配 `labels` 中的风格标签（如「性感」「sexy」）
- **UseCase 层**: 通过 `GetGroupedMediaUseCase` 封装分组逻辑，ViewModel 仅负责状态管理
- **Flow 组合**: 使用 `combine(repository.allMedia, _groupingMode)` 响应式更新分组结果
- **性能优化**: 分组计算在 `Dispatchers.Default` 线程执行，避免阻塞 UI；`combine` 结果经 `stateIn(WhileSubscribed(5000))` 转 `StateFlow`，避免重复订阅

### 2.2 媒体查看器 (MediaPager)

**技术规范**:
- **HorizontalPager**: 使用 Compose Foundation 的 `HorizontalPager` 实现左右翻页
- **缩放控制（底座 Telephoto `zoomable-image-coil` 0.19.0）**: 
  - 缩放上限相对原图像素（ZoomSpec 语义）：普通图 4.0x，长图 3.0x；双击在最小/最大缩放间循环
  - 放大态禁用翻页 (`userScrollEnabled = !currentPageZoomed`；回传值 = 1f + zoomFraction，> 1f 即放大态)
  - 单指平移查看细节，双指捏合缩放；拖拽钳制以内容边界为准；SubsamplingImage 区域解码，放大后文字依然清晰
  - **必须 `Modifier.fillMaxSize()`**：SubSamplingImage 内部按 `imageOrPreviewSize` 自 wrap 尺寸，不撑满会把画布量成预览图大小（1:1 左上角绘制），初始 size 未知时还会导致 Telephoto `canvasSize.first()` 永不发射、请求挂死黑屏；`ZoomableImage` 已内置，调用方勿覆盖
- **长图模式（`isLongImage`，高/宽 ≥ 2.5，判定纯函数 JVM 可测）**: FillWidth 填充宽度 + 顶部对齐，单指竖直拖动即滚动阅读（长截屏/文字长图形态）；基线（未放大）时翻页不受影响；尺寸经 Coil listener 探测（等比降采样不失真）
- **手势冲突处理**: 
  - 放大时优先图片平移，禁止触发翻页
  - 回到 1x 后恢复翻页功能
  - 长图页竖直拖动归阅读滚动，禁用上滑删除（`currentPageIsLongImage` 门控，删除走底栏按钮）
- **上滑删除（回收站）**: `onSwipeUpDelete: ((MediaAsset) -> Unit)?` 可选参数，为 null 不挂手势；仅「未放大 + 非长图页 + 当前页 PHOTO + 竖直位移主导（abs(dy)>abs(dx)）+ OCR/Vision 浮层不可见」时 consume，松手超页高 18% 阈值向上飞出淡出（220ms）后回调，未超弹回；判定纯逻辑收口 `components/SwipeUpDeleteGesture.kt`（JVM 可测）；拖动中浮现提示胶囊（`preview_swipe_delete_hint` 五语，API<30 降级时经 `isTrashSupported` 切中性键 `preview_delete_hint`），与 SwipeReview ↑删除 同一手势语言
- **删除通路（`MediaViewModel.requestTrash(asset, tag)` 返回实际 Route）**: API 30+ → `TrashSessionController`（`MediaStore.createTrashRequest`，30 天可恢复；in-flight 标志防单槽竞态，`cancelPendingRequest(tag)` 供宿主解绑防悬挂）；API < 30 → `PreviewTrashRouting` 降级永久删除 + 系统授权框。域层与跨宿主口径见 `androidApp/AGENTS.md` §2.2 `domain/trash/`
- **分享出口（可选 `onShare` 覆盖，2026-11-27）**: 底栏分享默认内置 ACTION_SEND 直发 `asset.uri`（content:// 相册媒体场景）；宿主传 `onShare` 覆盖可自定义——chat 宿主借此将未入册的私有 file 图复制到 `cacheDir/share/` 经 FileProvider 分享（`ChatMediaPagerOverlay.shareChatLocalImage`）
- **chat 宿主复用（2026-11-27）**: chat 图片预览经 `features/chat/components/ChatMediaPagerOverlay.kt` 桥接 `pages→assets` 后直接挂本组件（占位 asset id=0，依赖 Room 行的回调由 chat 宿主按 id 守卫）；三宿主 = Gallery / Chat / MemoryDetail
- **静默快路径（MANAGE_MEDIA）**: 设置页「删除不再询问」开 + 持权（API 31+）时 `TrashSessionController.request()` 在 token 构建前经 `TrashBackend.trySilentTrash` 直写 IS_TRASHED 单列静默回收（DATE_EXPIRES 属系统管理列，同写在 HyperOS 致 update 整体失败）；开关关/无权限返回 null 回落系统授权框；直写被 ROM 拒绝时失败子集回落 token 通路（持权时免弹框自动通过），记 `PoLang:DedupTrash` 警告
- **删除现场一次性引导（2026-10-01）**: 静默快路径不可用且未引导过时，`TrashSessionController` 在回落系统授权框前经 `TrashGuidanceGate`（域接口，`domain/trash/TrashGuidanceGate.kt`）挂起征询「删除时免确认？」——生产实现 `features/common/trash/SilentTrashGuidanceController`（AppContainer 单例 `silentTrashGuidance`，全宿主共享；弹窗 `SilentTrashGuidanceDialog` 挂 MainActivity `PoLangTheme` 根，覆盖所有页面）：「开启」=写开关 + 已持权直接生效 / 未持权跳 `ACTION_REQUEST_MANAGE_MEDIA`（ON_RESUME 复查，授权到位裁决 Enabled）→ controller 重试静默回收，本次删除零弹框；「保持确认」/关闭弹窗 = 写一次性标志 `media_manage_silent_trash_guided`（DataStore）回落系统确认。触发前置纯函数 `domain/trash/SilentTrashGuidancePolicy`（API ≥ 31 + 未引导 + 静默未生效，JVM 可测）。预览上滑删除 / 滑动整理 / 整理中心三宿主经 VM 构造注入同一 gate 单例（并发 ask 互斥直落 token 通路）；去重 2.0 走 `DedupTrashManager` 不经此链，维持既有批量确认 UX
- **授权 UI 与列表收缩约定**: 共享组件 `components/TrashAuthEffects.kt`（pendingRequest → StartIntentSenderForResult，partialNotice/errorEvent → snackbar/Toast，tag 分桶 + onDispose 清理匹配 pending）；三宿主 Gallery/Chat/MemoryDetail 各挂一份（tag 分别为 `preview_swipe_gallery/chat/memory`），只在 Trashed outcome 后收缩预览列表
- **回收后网格刷新**: VM 侧 Trashed 后先 `repository.removeTrashedFromLocalCache` 乐观移除（缓存剔除 + Room 行删除 + refreshVersion 重发射）再 `refreshMediaLibrary()` 兜底；refresh 链路双端点过滤 trashed（查询侧 `IS_TRASHED=0` + stale 探活读 IS_TRASHED 列），否则 HyperOS/Android 16 已回收照片残留网格
- **预加载策略**: `beyondBoundsPageCount = 3` 预加载前后 3 页
- **沉浸式模式**: 隐藏状态栏与导航栏，滑动边缘时 transient 显示

### 2.3 批量选择与操作 (Batch Selection)

**技术规范**:
- **进入方式**: 长按任意缩略图进入选择模式
- **连续批选**: 支持拖拽滑动批量选择/取消，减少逐张点击成本
- **数据结构**: 使用 `mutableStateListOf<Long>` 存储选中 ID
- **全选功能**: 提供"全选"按钮快速选中当前视图所有媒体；搜索模式下仅全选搜索结果
- **批量分享**:
  - 单张: `Intent.ACTION_SEND` + `EXTRA_STREAM`
  - 多张: `Intent.ACTION_SEND_MULTIPLE` + `EXTRA_STREAM` ArrayList
  - MIME 类型: 图片用 `image/*`，视频用 `video/*`，混合用 `*/*`
- **批量删除**: 调用 `viewModel.deleteMediaByIds(ids)` 异步删除；搜索结果与主网格共用同一套删除与授权逻辑
- **Scoped Storage 权限处理**:
  - **Android 6~9 (API 23-28)**: 运行时申请 `READ_EXTERNAL_STORAGE` + `WRITE_EXTERNAL_STORAGE`，通过 `ContentResolver.delete()` 直接删除
  - **Android 10 (API 29)**: 捕获 `RecoverableSecurityException`，保存 `userAction.actionIntent.intentSender`，通过 `StartIntentSenderForResult` 请求单条授权，授权后重试删除
  - **Android 11+ (API 30+)**: 收集失败的 URI 列表，使用 `MediaStore.createDeleteRequest()` 发起批量系统授权对话框，用户允许后系统自动完成物理删除
- **数据一致性**: 必须遵循"先物理文件、后数据库记录"的顺序。若删除需要用户授权，必须推迟 Room 数据库清理，直到授权成功后再执行，避免用户拒绝后出现"文件还在、记录已消失"的不一致状态
- **搜索模式一致性**: 搜索模式下删除/授权完成后自动重新执行当前 query（实现见 §2.5 结果刷新）

### 2.4 重复照片清理（去重 2.0，Dedup 2.0）

> 旧实现（`DuplicateManager` 页 / `FindDuplicateMediaUseCase` / `DuplicateImageDetector`）已删除；`core/common/PerceptualHash.kt`（MD5/pHash 纯算法，零 Android 依赖、可 JVM 单测）保留，由新扫描器复用。

**技术规范**:
- **入口（整理+扫描合并页）**: 主页面 Pager 页 3 `OrganizeHomeRoute`（`features/gallery/organize/OrganizeHomeRoute.kt`；2026-12-03 页序调整前为页 1）承载「整理」（本页 embedded）/「扫描」（TagGenerationControlScreen embedded）双 Tab；2026-12-03 用户定稿：顶部仅一行「整理 | 扫描」胶囊分段开关（`capsule_switch`：圆角 24 / 内边距 6 / 分段 24/10，状态栏避让 + 上下 8），两 Tab 一致，Ardot hub 帧的标题行（扫描 / 设置 action）不采用；hub 态子页保留自己的「整理 + 保留规则」顶栏；扫描页「稍后」回整理；hub（Config）态 `DedupHomeRoute` embedded 不再画自己的顶栏（避免双「整理」标题，保留规则经去重配置弹层），Scanning / Results / Cleaned 态子页顶栏照常；`DedupViewModel` 为 Activity 级独立 VM，Pager 托管安全；聊天页左滑经外层 HorizontalPager 进入，系统返回键切回相册页不弹栈；扫描 Tab「查看人物」经 `onOpenPeople` 切故事+人物页「人物」分段；页序与外部入口（底 bar 整理项、设置 `organizeTabRequest` 预选）归属口径见 `androidApp/AGENTS.md` §1.2
- **三级尺度（`DedupLevel`，`domain/dedup/DedupModels.kt`）**:
  - `EXACT` 精确重复：`(sizeBytes, mime)` 分桶 → 流式 MD5 相同成组
  - `VISUAL` 视觉重复：32×32 降采样 64-bit pHash，汉明距离 ≤ `visualThreshold`(=5) 并查集聚类；与 EXACT 组完全重合（全员同 MD5）的簇跳过
  - `SCENE` 相似场景（连拍）：`sceneThreshold`(=8) 聚类 + `sceneTimeWindowMs`(=10s) 拍摄时间窗切桶，仅保留 ≥2 张的桶
  - `DedupScanConfig.levels` 默认 `{EXACT, VISUAL}`，SCENE 由用户在 Config 页勾选
- **扫描器（`domain/dedup/DedupScanner.kt`）**: cold Flow 流式扫描，逐批流出 `DedupScanEvent`（Progress/PhaseChanged/GroupFound/Done/Cancelled）；哈希分批 500（SQLite IN 参数上限），MD5/pHash/pixelArea 缓存进 Room `dedup_hash` 表（`modifiedAt + sizeBytes` 一致则复用）；暂停/恢复经 `DedupScanController.pauseRequested` 轮询（200ms；批内每 50 张检查点，每张 `ensureActive`），取消经 `onCompletion` 补发 `Cancelled`。媒体字节 100% 端侧处理（[PRIVACY]）
- **扫描服务化（`service/dedup/`，agent-cleanup M1 2026-11-22）**: 扫描执行自 `DedupViewModel` 上收为服务所有会话——`DedupScanService`（dataSync FGS，通知 10044/渠道 `picme_dedup_scan`，PARTIAL_WAKE_LOCK，终态延迟自灭）持 `DedupScanSessionManager`（执行核心：取数 `DedupMediaSource` → `DedupScanController` 流式扫描 → `DedupScanProgress` 状态映射，纯 Kotlin 可 JVM 单测；RUNNING/PAUSED 重入守卫，CANCELLED 终态滞留 300ms 后清空对齐 IDLE 语义）；VM 经 `ServiceBackedDedupScanSession`（intent 控制面：start 走 `startForegroundService`、pause/resume/cancel 走 `startService`）驱动，观察 companion `sessionProgress`（进程级单例）；服务 onDestroy 清空 sessionProgress 防残留 RUNNING 卡 UI；无 DB 会话持久化（进程死亡重扫靠 `dedup_hash` 缓存增量）
- **保留规则（`KeepPolicyEngine` 四规则）**: `BEST_QUALITY`（像素面积→文件大小→美学分→拍摄日期 降序）/ `ORIGINAL` / `EDITED` / `LATEST`；`classify` 先行标注 `VersionRole`（像素或大小 < 组内最大值 0.5 → `COMPRESSED`；`modifiedAt - captureDate > 6h` → `EDITED`；否则 `ORIGINAL`），keepUri = 排序后首张，UI 可改选（`userOverride`）
- **内容类型差异化（spec §10，`DedupContentType`）**: 取数阶段零额外推理识别 SCREENSHOT（`RELATIVE_PATH` 含 Screenshots，API 29+，低版本 `DATA` 列兜底）/ DOCUMENT（ocrText 文字密度 > 20 字符/MP 或 document/receipt/text 类标签命中，英文整词匹配，`detectContentType` 纯函数）/ PORTRAIT（hasFace 或 faceQualityScore 非空）/ GENERAL，优先级 SCREENSHOT > DOCUMENT > PORTRAIT > GENERAL
- **分桶与预选口径**: VISUAL 聚类按 contentType 分桶（跨桶不成组），截图桶收紧阈值 `screenshotVisualThreshold`(=3)，人像组保留排序前置 faceQualityScore；`DedupGroup.autoPreselected`（EXACT→true、VISUAL 截图/文档→false、SCENE→false）为 false 时不进批量 CTA（口径收口 `DedupGroup.batchEligible`），详情改选（userOverride）后正常参与删除；未预选未改选组 meta 行显示预计可释放量（`potentialReclaimBytes`，「预计」措辞），详情确认按钮为「确认本组选择」中性文案；组卡片有中性描边内容类型 badge（GENERAL 不显示）
- **状态机（`DedupViewModel`，Agent First sealed 枚举）**: `Config` → `Scanning`（渐进 `GroupFound`，含 paused）→ `Results`（按 DedupLevel 分 tab + policy 切换）→（系统授权）→ `Cleaned`（可 undo/done 回 Config）；VM 只观察 `DedupScanSession.progress` 并转发控制命令（startScan/pause/resume/cancel），扫描执行归服务会话（M1 服务化，见上）；COMPLETED 按当前 policy `resortGroup` 重算默认勾选，CANCELLED/null 退 Config；`_policy` 为 VM 级 StateFlow，Config 与 Results 共用；**SCENE 组不参与批量删除**（spec §4 安全约束），`batchDeleteUris`/`batchReclaimBytes` 与底部 CTA 统一 `filter batchEligible`
- **回收站（`DedupTrashManager`）**: API 30+ 走 `MediaStore.createTrashRequest`（Cleaned 态可 undo 恢复）；`buildTrashIntent` 经 ioDispatcher + runCatching 保护，失败记日志保持 Results 态；部分拒绝置位 `partialTrashNotice` 一次性事件弹 snackbar；API < 30 由 UI 注入 `legacyDeleter` 回调走 `MediaViewModel.deleteMediaByIds` 旧授权流。**已知限制：API ≤ 29 删除授权链路为降级路径，API 29 上授权弹窗可能无人拉起，待修**
- **残留复查陷阱**: `DedupTrashManager.queryExisting` 判残留必须投影并读取 `IS_TRASHED` 列——部分 ROM（实测 HyperOS/Android 16）对已 trash 行的 item-URI 直查仍返回该行（AOSP 默认查询才过滤），仅判「行可查」会把成功回收误判为部分拒绝（「点了没反应」表象）；行存在且 `IS_TRASHED=0` 才算真残留
- **删除两通路**: ① 结果页底部 CTA `deleteSelected()` 按当前 Tab 批量删除，确认后进 `Cleaned` 完成页（可 undo）；② 组详情「保留所选 · 删除其余 N 张」`deleteGroup(groupId)` 逐组立即删除（L3 场景相似唯一通路），确认后留在 Results 原地刷新；两路共用 `computeRemainingGroups`（删净组移出 / 跨级重叠组剔除幽灵成员 / keepUri 被删按 policy 重算 / 存活 <2 不成组）与 `partialTrashNotice` 语义
- **UI 组件清单（`features/gallery/dedup/`）**: `DedupHomeScreen`（页面 + Route）、`DedupSheets`（`DedupGroupDetailPage` 全屏组详情页——点「保留这张」改选后立即收起回结果列表 + 组内全屏对比预览 + `KeepRulesSheet` 保留规则弹层）、`DedupComponents`（组卡片/缩略图等；组卡片 AI 推荐角标 + 详情页推荐理由行，`domain/dedup/KeepReason.kt` 纯函数归因与 KeepPolicyEngine 同口径）、`DedupMediaSource`（扫描输入供数，`MediaType.PHOTO` 元数据 + modifiedAt）
- **整理中心类目详情（F1，`features/gallery/organize/`，类目体系 v2）**: 六类目互斥管线，`domain/organize/` 纯函数四层（`OrganizeCategorizer` 为编排 Facade，对外仅 `classifyAll`（详情页逐媒体裁定）与 `board`（hub 聚合）两入口）：`CategoryArbiter` 按 `OrganizeCategory` 声明序先命中先得（DUPLICATES > SCREEN_CONTENT > DOCUMENTS > LOW_QUALITY_PORTRAITS > LOW_QUALITY_PHOTOS > LARGE_FILES；视频仅参与 DUPLICATES/SCREEN_CONTENT/LARGE_FILES）→ `ValueGuard` 价值保护（低质两类：拍摄 ≥5 年前 / 人物聚类 ≤3 张稀缺 / 收藏或查看过；截图敏感档：`screenshotImportanceOf` 包名+OCR 双信号命中金融/医疗/政务 → SENSITIVE_SCREENSHOT，Task 7.6——均 → protected，不预选不计 Hero）→ `ConfidenceGrader`（HIGH 默认勾选 / MEDIUM 近阈值单信号 / LOW 弱信号）；阈值集中 `OrganizeThresholds`（SSOT）
- **整理首页 v3（2026-11-29，spec《2026-11-28-organize-home-redesign-design》）**：`DedupHubContent`（`DedupHomeHub.kt`，只做组装）自上而下 = Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理封面瓷贴 → 空间去哪了 → 最近 → 隐私 caption（`OrganizePrivacyNote`）；区块实现分散在同包 `DedupHubHero.kt`（Hero + 清理建议行）/ `DedupHubIndexStrip.kt` / `DedupHubTiles.kt`（瓷贴网格 + `SwipeMonthPickerDialog`）/ `DedupHubStorage.kt` / `DedupHubRecent.kt` + 共用小件 `DedupHubParts.kt`（区块头 / 分隔线 / `OrganizeHubCard` / 进度条 / 封面图）+ 页面 token `organize/OrganizeHubTokens.kt`（`OrganizeHubTokens` + 数据色 `OrganizeDataColors`）。新信号 blurScore/exposureScore（`BlurAnalyzer` ≤256px 灰度 Laplacian 方差 + 平均亮度，缺分由 `OrganizeRepositoryImpl.backfillQualitySignals` 后台分批补算回写）与 lastViewedAt（查看器打开回写，60s 节流）不变。**Hero 口径变更（决定 D1）**：Hero 主数字 = `CleanupSuggestions.totalBytes`（`domain/organize/CleanupSuggestions.of(items, now, protections)`——2026-11-29 起对成员级分组 `CleanupCandidateGrouper.group` 的结果求和，与 board / StorageStory / `quickTidyCover` / `swipeMonths` 在 `DedupViewModel.organizeHub`（`StateFlow<OrganizeHubData>`）同一次 map 内算出）= 冗余类目仅照片的预选行字节和（完全重复 / 视觉重复 / 过期截图 / App 转存；大文件照片仅列出不计入；低质量两类与一切视频不进建议），不再用 `OrganizeBoard.heroReclaimBytes`（该值与 `StorageStory.reclaimBytes` 保留给全部类目页「可释放」、手工面与 Agent 既有消费方）；建议行值 = `CleanupSuggestion.displayBytes`（预选行 `bytes` 计入 Hero、primary 色；仅列出（未预选）行 `potentialBytes`、次级色），Hero = 预选行显示值之和，列表与 Hero 逐行对账；清理建议行与 AI 清理方案的 `CleanupCategory`（= `CleanupSuggestionKind` 同一枚举）一一对应——2026-11-29 起（M2）hub 行与清理方案由**同一个**成员级分组器 `CleanupCandidateGrouper` 派生、吃同一份保护信号 `CleanupProtections`，Hero 数字与方案账逐行对得上（原「M2 接线后 hub 列表改读方案分组」已兑现为此形态，hub 列表本身不读方案行）。视觉重复按簇计组依赖 `OrganizeItem.similarDupGroupKey`（`DuplicateGrouper.DupInfo.similarGroupKey` = 簇内首个成员 uri）。看板未加载（`stateIn` 初值 `OrganizeHubData.EMPTY`；投影抛错时 `.catch` 记日志后同样降级到它，取消异常照常上抛）时 Hero / 清理建议 / 瓷贴 / 空间卡不渲染（防 0 假数据）。**首页数据流（单一流）**：`DedupViewModel.organizeHub`（`StateFlow<OrganizeHubData>`）= `organizeRepository.observeItems()` × `protectionSource.observeProtections()`（保护信号，M2 2026-11-29 起）双上游 `combine` 经**一次** `map` 产出 `OrganizeHubData(board, story, suggestions, quickTidyCover, swipeMonths)`（五项共享同一份 items 快照与同一次聚类；值上另随带本次清单 `items` / 钟点 `computedAt`，只供 AI 清理方案复用清单、不参与相等比较；单一 Room 订阅，月份列表不再另开订阅）→ `distinctUntilChanged` → `.catch` 降级 `EMPTY` → `stateIn(WhileSubscribed(HUB_STOP_TIMEOUT_MS = 60 s), EMPTY)`（2026-11-29 起订阅在最后一个订阅者离开后保留 60 s：从方案页 / 聊天页回来不重算全量媒体行）；`organizeBoard`（由 `organizeHub` 派生，供全部类目页）是仅剩的切片，`organizeBoardStory` / `storageStory` / `cleanupSuggestions` / `swipeMonths` 不再是独立 VM 成员；hub 的 Room 数据只订阅 `organizeHub` 这一条流（`DedupHomeScreen` Config 态收集后解包传 `DedupHubContent`，参数名 `suggestions` / `swipeMonths` / `quickTidyCover` / `storageStory` 保留）。六张完整类目卡下移到**全部类目页**（`OrganizeCategoriesScreen`，路由 `organize_categories`，「可释放 / 高置信 / 待确认 / 受保护」明细在此，按 board 声明序渲染，复用 Activity 级 `DedupViewModel`）；「重复与相似」改由**去重配置底部弹层**（`DedupOptionsSheet`，`DedupHomeScreen` 持 `showDedupSheet`；瓷贴恒进、清理建议重复两行仅在 AI 清理入口关闭时进；去重入口先问 `viewModel.showBackgroundResults()`——后台扫完还没看过的结果直接看、不开弹层；点「开始扫描」立刻收起）承载，内容零改动；瓷贴顺序 = 按月回顾（有月份才出）→ 重复与相似 / 截图与录屏 / 大文件（零命中且 READY 不出格；NEEDS_SCAN 灰底图标封面「需先扫描」）→ 更多类目（恒末位、奇数时独占末行；`OrganizeHubProjections.organizeTilesOf`），同行两格等高（行 `height(IntrinsicSize.Min)` + 瓷贴 `weight(1f).fillMaxHeight()`：长文案语言下标题两行的瓷贴撑高本行、另一格拉齐，文字块顶对齐下方留空；标题 `maxLines` 2、副文 1——EN「Screenshots & recordings」两行，中文全部单行零变化），封面一律忽略截图：滑动整理 = 低质量类目首张预览（`quickTidyCoverOf`）回退最新一张非截图照片（`newestPhotoUri`），按月回顾 = `SwipeMonth.coverUri`；索引带数据 = 扫描 Tab 同一 `LibraryCompletion`（Service 流优先，无值时 `TagScanOrchestrator.getDbStats` 本地同公式构造，进页与扫描起止时取一次；完成 / 空库不渲染）；「空间去哪了」卡三段互斥口径（照片不含截图 / 视频不含录屏 / 截图含录屏，`StorageStory.photoPartBytes` / `videoPartBytes` / `screenshotPartBytes`）；最近 = `userTaskRegistry.tasks` 的 TAG/去重/AI 清理执行任务（`ORGANIZE_TASK_KINDS`，2026-11-29 起含 `CLEANUP_EXECUTE`；`OrganizeHubProjections.recentOrganizeTasks`，≤3 行，标题 / 状态文案取 `features/chat/taskcenter/UserTaskLabels.kt`、`displayName` 优先）。「让 AI 整理」主按钮 **2026-11-29 起已接线**（AI 清理闭环 M2，详见下「AI 清理闭环」条；原「M2 接线前不渲染、不预埋回调与开关」决定 D2 作废）：Hero 卡内并列 44dp 圆角 22 的 AI 主按钮（`OrganizeHubAiButton`，`org_ai_cleanup_cta`）与手动次级按钮（`org_manual_cleanup_cta`，进 `SwipeReview`，原「滑动整理」瓷贴移除），显示条件 = 开发者开关「整理首页 AI 整理入口」（DataStore `organize_ai_cleanup_enabled`，默认开）且平台支持系统回收站（`trashManager.isSupported`，API 30+）且 `suggestions.totalBytes > 0`；点击同步置 `aiCleanupOpening` 让按钮立刻转圈；清理建议区块头右侧「方案详情 ›」（`org_plan_details`）同条件、同出口（整份方案）；入口开启时点建议行进**只含该行类目**的方案页（用户 2026-11-29 真机决定），入口关闭走 v3 逐类旧去向（`DedupHubRouting.suggestionRowOpener` 纯函数分流）。UI SSOT：`organize.yaml` §2（v3.1）+ §2c `cleanup_plan_page` + Ardot `organize/hub`（`567:77`）/ `organize/hub_full`（`566:348`）/ `organize/cleanup_plan` / `organize/cleanup_plan_done`
- **空间去哪了卡（原 hub 存储叙事区，Agent 清理 M1 → v3 改版）**：`OrganizeStorageSection`（`DedupHubStorage.kt`）= 堆叠条（照片 / 视频 / 截图互斥三段，占比 `OrganizeHubProjections.sharesOf`，数据色 `OrganizeDataColors`；0 字节段不出，三段全 0 时堆叠条 + 图例整体不出）+ 图例（色点 + 「类别 大小」；`FlowRow` 按项折行——项间距 14 / 行距 6 = `OrganizeHubTokens.legendItemGap` / `legendLineGap`，EN / ES / FR 一行放不下的项整体换到下一行、中文单行，项内 `maxLines` 1 省略号仅兜底）+ 来源账 Top3 行（`SOURCE_TOP_N` = 3，bytes 降序、不含 OTHER，迷你条填充照片数据色，整行可点进来源详情页）+「查看全部来源 / 收起」展开完整来源列表（含 OTHER——完整列表是 OTHER 的唯一入口；`shouldShowSourceListEntry` = 来源数 > 3，已展开时开关恒出；展开态由 `DedupHubContent` 持有 `rememberSaveable`，清理建议「聊天转存」行共用并 `bringIntoView` 滚动到本卡）+ 新鲜度行（上次分析 + 「立即分析」，去重扫描活性时禁用，「立即分析」经 `PreAnalysisScheduler.runNowAsync(TRIGGER_MANUAL)`）。v2 的两条文字建议行（过期截图 / 聊天转存）已上移为清理建议行，本卡不再重复。数据 = `domain/organize/StorageStory.of(items, board, now)` 纯函数聚合，字节口径全部来自 `OrganizeItem.sizeBytes`
- **来源详情页（Agent 清理 M1 Task 7.5，2026-11-22，`features/gallery/organize/`）**: `OrganizeSourceScreen`/`OrganizeSourceViewModel`（路由 `organize_source/{source}` = `Screen.OrganizeSource`，路由段为 `domain.organize.AppSource` 枚举名，非法值弹栈不崩溃；VM 经 `AppContainer.createOrganizeSourceViewModelFactory(source)`，TrashSessionController 在 VM 内 new）——按 `appSourceOf(relativePath) == source` 过滤全库（`OrganizeRepository.loadItems()`，`distinctBy uri` 防 media_assets 重复行崩 LazyVerticalGrid）；两段分组（Task 7.5 裁定：三段简化为两段）= 全部媒体日期降序 + 珍贵保护一段不可选（`toSourceSections` 纯函数；保护裁定 = `CategoryArbiter.classify` 后走 `ValueGuard.assess`——低质两类与截图敏感档（SENSITIVE_SCREENSHOT，Task 7.6）有保护信号，未分类媒体仍入网格——来源页是浏览视角非清理管线出口，但 ValueGuard 红线不因视角放松）；**AI 预选保守化：selected 默认空集**（不做「建议删除」预选，全靠用户手选——删除谨慎原则）；删除/undo 走 `TrashSessionController`（系统确认 + undo，与类目详情页同链路）；hub 入口：「空间去哪了」卡来源 Top3 行 / 展开后的来源列表行可点 → 详情页，清理建议「聊天转存」行与「查看全部来源」点开 **hub 内展开**的完整来源列表（含 OTHER——完整列表是 OTHER 的唯一入口，`shouldShowSourceListEntry` 纯函数判定「非零来源总数（含 OTHER）> 3」；实现形态采 hub 内展开而非独立列表页，Task 7.5 Step 4 二选一裁定）；网格/Section/删除栏共用子组件抽 `OrganizeSharedComponents.kt`（OrganizeSectionHeader/OrganizeThumb/OrganizeDeleteBar/OrganizeCleanedContent/OrganizeUndoBar，自 `OrganizeCategoryScreen` 抽取）；五语 `org_sources_view_all`/`org_sources_collapse`/`org_sources_title`/`org_source_detail_title`/`org_section_all_media`
- **F1 详情页**: `OrganizeCategoryScreen`/`OrganizeCategoryViewModel` 三段分组（建议删除=HIGH 非保护 / 请确认=MEDIUM+LOW / 可能是珍贵照片=protected，Shield 角标）；AI 预选与 selectAll 仅圈 HIGH 非保护项，DUPLICATES 按 `exactDupGroupKey` 每组留 1 张 keeper（captureDate 最新）；顶栏「AI 预选」开关（`org_ai_preselect_on/off`）；段级全选按钮未实装（VM `selectAll`/`deselectAll` 就绪暂无 UI 调用方）；删除/Undo 走 `TrashSessionController` 系统回收站（30 天可恢复）
- **F1 口径与索引**: 重复组聚类输入按库内 uri 收敛（`OrganizeRepositoryImpl.queryDuplicateInfo`，dedup_hash 幽灵行不参与）；`SwipeQueueBuilder` 消费同一 `classifyAll` 产出（口径同源，废片桶只收 HIGH/MEDIUM 非 protected）。设计 spec：已随交付清理（git 历史可查）；UI SSOT：`docs/08-UI-SPECS/screens/organize.yaml`
- **手势快速整理（F2，`features/gallery/swipe/`）**: `SwipeReviewScreen`（NavHost 二级页 `swipe_review`：全屏大图卡——右滑保留 / 左滑跳过 / 上滑删除、点按=跳过，卡片跟手位移 + 超阈值（宽 25%）飞出落决策，预加载后续 3 张；完成态统计卡 + 再来一轮 + 整批恢复）+ `SwipeReviewViewModel`（`SwipeQueueBuilder` 废片优先建队、undo 栈、未提交 DELETE 累计 20 张自动提交一批系统回收站授权，Done 态整批 undoAll）；hub「滑动整理」瓷贴（v3，封面 = 低质量类目首张预览，回退最新一张非截图照片）经 `onQuickTidy` 点亮路由；入列原因（Screenshot/Blurry/Low-quality portrait/Recent）为卡片角标，视频永不入队；**按月回顾（P0-3，2026-11-19）**：「按月回顾」瓷贴（`SwipeMonth.coverUri` 封面 = 该月最新一张非截图照片）唤起月份选择对话框 `SwipeMonthPickerDialog`（`SwipeMonths.availableMonths` 非视频按本地月份分桶、新→旧），选中经 `onOpenMonthReview` 带 `monthStart` 进 `swipe_review?monthStart=` 路由，`SwipeQueueBuilder.build(captureRange=)` 只建该月 `[start, end)` 队列，顶栏非 Reviewing 态显示月份标题（`SwipeMonthLabel.kt` 五语模板）；**清理战报分享卡（P0-2，2026-11-19）**：Done 态 `state.deleted > 0` 显示「分享战报」按钮，`CleanupReportCard` Canvas 绘制 1080×1350 PNG（深色底 + 品牌渐变释放空间大数字 + 三桶计数 + 日期署名，`core/common/FormatBytes` 格式化）写 `cacheDir/share/` 经 ota FileProvider 分享；渲染失败静默记日志不崩溃，in-flight 防抖双击
- **F2 KEEP 30 天抑制**: decide(KEEP) 即时写入 `SwipeKeepHistory`（`domain/swipe/SwipeKeepHistory.kt` 纯函数：`uri|epochMs` 编码 + 30 天 TTL 裁剪；`data/preferences/DataStoreSwipeKeepHistoryStore.kt` 持久化到 user_preferences DataStore `swipe_keep_history` stringSet），restart 建队过滤活跃条目并清理过期，undo(KEEP) 只回滚本会话新增条目
- **F2 防死锁与计数**: API<30（`!isSupported`）提交短路不挂在途、`finish` 直接 settleDone（未提交 DELETE 以 skipped 口径进 Done，三桶守恒）；token 构建失败经 errorEvent 回滚；授权被拒（Cancelled）批次回滚可重试，末张决策后显示「待提交 N 张 + 重试/放弃」出口面板；freedBytes 为 Reviewing 存储字段，decide/undo/discard 增量维护（O(1)）
- **地区化精细与周期整理（2026-12-18）**：`AppSourceCatalog` 覆盖 20 个主要地区头部 App，包名按完整路径段匹配、未识别子目录落 UNKNOWN；`CleanupSourcePolicy` 让 Received ≥90 天且未查看才预选，Saved/Created/Unknown 仅列出，独立 Sent 不预选，重复组优先保留非 Sent 原件；`CleanupCandidateGroup` / `CleanupPlanGroup` 带 `origin`（旧 JSON 缺省 null），方案按 App×角色分节。Hero 双按钮外，来源详情 `OrganizeSourceScreen` 顶栏「滑动清理」经 `SwipeReview(source=)` 过滤队列。周期侧 `domain/routine/`（DataStore 配置与摘要、`nextCleanupRun` 周/月纯函数、`CleanupRoutineCoordinator` 汇总与抑制、`CleanupReminderPolicy` 首次 ≥10 项或 ≥50MiB、后续同量新增、完成 7 天冷却）；`CleanupRoutineScheduler` 使用 `setAndAllowWhileIdle`（request 10046），启动/开机/时间变化重排，轻量元数据可刷，pHash 仍受充电/息屏互斥；Chat 激活时独立 `ChatCleanupReminderPublisher` 经 `TaskArtifactDelivery` 发 `data_cleanup_reminder`（同 cycleId 幂等），卡片动作按 cycleId 独立持久化 PENDING/OPENED/IGNORED/DISABLED（最新 pending 替换不影响旧卡状态），打开仍走既有方案审批，周期永不自动删除
- **故事 Story（F3，`features/gallery/memories/`）**: 故事 feed 为「故事+人物」合并页 `MemoriesHomeRoute`（主页面 Pager 页 1）的「故事」分段 + 详情页路由 `memory_detail/{memoryId}`；生成规则、隐藏持久化与 v1 不落表说明见 §2.12
- **AI 清理闭环（M2，2026-11-29 落地：页面路径 + 对话路径 + D5）**: 把整理首页 Hero 的「让 AI 整理」做成完整链路——按当前媒体库快照生成带逐张明细的清理方案 → 方案详情页审批 → 批准后生成 `CLEANUP_EXECUTE` 用户任务、走既有回收站通路分批执行 → 完成后战报卡回联聊天；对话路径让「对助手说一句话」走到同一个方案页。真机复核覆盖首页入口 / 方案页 / 聊天卡；**执行段（系统确认弹窗、分批进度、战报卡）与 D5 仅单测、未在真机驱动**。
  - **文件清单**: 领域层 `domain/organize/CleanupCandidateGroups.kt`（`CleanupCandidateGrouper` 成员级分组 + `CleanupCandidateGroup` / `CleanupMember`）/ `CleanupProtections.kt`（保护信号）/ `CleanupSuggestions.kt`（改为对分组求和）；`domain/cleanup/CleanupPlan.kt`（方案协议 `CleanupPlan` / `CleanupPlanGroup` / `CleanupPlanMember` / `CleanupPlanStatus` + 纯操作 `CleanupPlanOps` + `CleanupPlanBuilder`）/ `CleanupPlanRepository.kt` / `CleanupPlanCoordinator.kt`（用例层：生成 / 批准 / 放弃 / 停止 / 续跑 / `rebuild` / 撤销 `restoreExecuted`）/ `CleanupPlanExecutor.kt` / `CleanupProtectionSource.kt` / `CleanupReportPublisher.kt` / `CleanupPlanCardPublisher.kt` / `ChatCleanupTools.kt`（对话路径执行面，接口 `ChatCleanupGateway`）/ `CleanupToolTexts.kt`（给 LLM 的结论文案）/ `DedupCoverage.kt`（D5 覆盖状态 + `CleanupDedupHook` + `DedupSignalsSource`）/ `CleanupDedupRefresher.kt`（D5 观察者）；数据层 `data/local/entity/CleanupPlanEntity.kt` / `data/local/dao/CleanupPlanDao.kt` / `data/local/dao/RoutineCleanupPlanDao.kt`（周期只读查询，无表迁移） / `data/local/cleanup/{CleanupPlanCodec, RoomCleanupPlanRepository, DataCleanupProtectionSource, DataDedupSignalsSource, ChatCleanupReportPublisher, ChatCleanupPlanCardPublisher}.kt`；任务 `domain/usertask/CleanupExecuteTaskAdapter.kt`；方案页 `features/gallery/cleanup/{CleanupPlanViewModel, CleanupPlanScreen, CleanupPlanGroups, CleanupPlanBottomBar, CleanupPlanUiMapper, CleanupPlanMessages, CleanupPlanReportCard}.kt` + `features/gallery/components/TrashConsentLauncher.kt`；聊天卡 `features/chat/components/{CleanupPlanPartBlock, CleanupPlanCardUi, CleanupReportPartBlock}.kt`；Capability `features/chat/capability/ChatCleanupCapability.kt`。容器成员（`AppContainer`，全部 `by lazy`）：`cleanupPlanRepository` / `cleanupSilentBackend` / `cleanupConsentController` / `cleanupPlanExecutor` / `cleanupPlanCoordinator` / `cleanupReportPublisher` / `cleanupPlanCardPublisher` / `cleanupProtectionSource` / `cleanupDedupRefresher` / `chatCleanupTools` / `chatCleanupCapability` / `dedupUserKeptUris`。
  - **数据流**: `OrganizeItem` 清单 → `CleanupCandidateGrouper.group(items, now, protections)`（首页清理建议行与方案**同一次分组**）→ `CleanupPlanBuilder.build(items, now, protections, id, createdAt, category)`（成员上限 `MAX_MEMBERS_PER_PLAN` = 2500、大文件照片另限 `MAX_LISTED_ONLY_MEMBERS` = 200——明细整体存一个 TEXT 列，须远低于 CursorWindow 单行 2 MB）→ `RoomCleanupPlanRepository` 落 Room `cleanup_plan`（v30；`payloadJson` 存明细与勾选集，`executedJson` 单列、执行期逐批追加，`approvedAt` = 批准凭据列）→ `CleanupPlanCoordinator`（`prepareDraft` / `openPlan` / `approve` / `discard` / `retry` / `rebuild`）→ `CleanupPlanExecutor`（串行驱动既有回收站通路：`backend.canSilentTrash()` 为真走 `TrashBackend.trySilentTrash` 每批 50（`SILENT_BATCH_SIZE`），否则剩余 uri 合成**一次**系统确认请求经执行器独占的 `TrashSessionController`（`cleanupConsentController`，界面宿主 = `MainActivity` 根 `TrashConsentLauncher`））→ `CleanupExecuteTaskAdapter` 把执行器进度同步为 `CLEANUP_EXECUTE` 任务（任务中心可取消 / 失败后重试，无暂停）→ 完成后 `ChatCleanupReportPublisher.publishIfCompleted` 向当前聊天会话插 `data_cleanup_report` 战报卡。**撤销通路（2026-12-05 Ardot 批次）**：战报卡「撤销」→ `coordinator.restoreExecuted(planId)`（`CleanupRestoreResult` 三态 Restored/NotCompleted/Rejected；guard = 执行中 / 平台不支持 / 非 COMPLETED / 无已回收项均拒绝）→ 经同一个 `TrashSessionController`（`cleanupConsentController`）`requestRestore(executedUris)` 拉起系统恢复确认 → 成功后 `CleanupPlanRepository.removeExecuted`（读现有 `executedJson` 减去已恢复 uri 经 `dao.updateExecuted` 回写，decode 失败拒绝重写）→ 战报卡副行显示已恢复计数。方案页路由 `Screen.CleanupPlan`（`cleanup_plan/{planId}`）。
  - **保护信号（`CleanupProtections`，首页行与方案在同一处计算，账天然一致）**: `keepSuppressedUris`（SwipeReview 里 KEEP 过的 uri，30 天抑制期内）/ `protectedPersonUris`（已命名·「我」人物聚类的照片，`PersonDao.observeNamedOrSelfPersonUris`——成员关系以 `face_embeddings` 表为准，多人合影不漏）/ `userKeptUris`（去重结果里用户手动改过的保留项 `DedupGroup.userOverride`；`DedupViewModel` 经 `userKeptUrisSink` 推到容器镜像 `dedupUserKeptUris`，供拿不到 VM 的对话路径读）。`mustKeep` = KEEP 抑制 ∨ 用户保留项，**任何类目**都不默认勾选；`isProtected`（收藏 ∨ 已命名·「我」人物 ∨ 稀缺人物 ∨ 有人脸聚类且 5 年以上老照片）只作用于 App 转存与过期截图两类（重复是客观冗余、大文件只列出）。生产源 `DataCleanupProtectionSource`（`SwipeKeepHistoryStore` × `NamedOrSelfPersonUris` 响应式合并）。
  - **方案范围 + 每范围一份草稿（用户 2026-11-29「各留一份」）**: `CleanupPlan.scopeCategory`（存 `payloadJson`，表结构不变）——null = 整份方案（Hero 主按钮 /「方案详情 ›」/ 聊天 `prepare_cleanup_plan`），非 null = 只含这一类（入口开启时点建议行；批准只清理这一类，方案页标题 = 类目名）。`CleanupPlanCoordinator.openPlan(userKeptUris, category, itemsSnapshot)` 只复用 30 分钟内（`DRAFT_TTL_MS`）**同范围**的草稿；`prepareDraft` 只作废**同范围**的其它草稿（`plans.openPlans()` 过滤 `scopeCategory`），别的范围的草稿连同用户勾选原样保留。
  - **批准凭据 `approvedAt`**: 「批准清理」是整条链路唯一的批准闸门——`coordinator.approve(planId, seen)`（草稿 / 未过期 / 只取页面看过的候选 `seen` / 补迟到的保护信号后勾选非空 / 平台支持 / 无其它执行在跑）→ `cleanup_plan.approve`（草稿 → APPROVED 并盖 `approvedAt`，单语句）→ `executor.start`。`CleanupPlanOps.isResumable`（= `approvedAt != null && status != DRAFT`）是续跑的唯一依据：被放弃的草稿同为 CANCELLED 但从未有凭据，永不续跑；状态退回 / 离开 DRAFT 时 DAO 一并把凭据清成 NULL（`CleanupPlanDao.updateStatus`）。聊天 `execute_cleanup_plan` 与任务中心「重试」都走 `coordinator.retry`，同样只认这张凭据；`execute_cleanup_plan` 不带 `planId` 时取 `plans.latestOpenPlan()`（`CleanupPlanDao.getLatestOpen`：未终态，或带凭据的 CANCELLED——用户批准后中途停止的方案；作废的草稿与 COMPLETED 不算，最近更新的优先），没有剩余项的也照常交给续跑（执行器把空清单补成 COMPLETED 并发战报），草稿 / 作废草稿照旧拒绝；空串解析到的是**被停止**的方案时不直接续跑（F4）——它不是这次对话刚生成的，回 `CleanupToolOutcomeTexts.stoppedNeedsConfirmation`（点名剩余项数与 planId）让模型先向用户确认，用户确认后带 `planId` 再调才续跑（几周前停止的方案不能被新对话里一句「继续」悄悄续跑）；带 `planId` 的被停止方案照旧直接续跑。
  - **方案行改动串行化 + 迟到的保护信号 + 过期草稿（终审修复，2026-11-29 F1 / F2 / F3 / F4）**: 对方案行的改动一律经 `CleanupPlanCoordinator` 内一把私有 `Mutex`（`edits`）串行——方案页改勾选走 `coordinator.editDraft(planId, transform)`（锁内重读 → 变换 → 落库；行不存在 / 不是草稿 / 变换返回同一实例时不写；`saveSelection` / `latestPlan` 已删），D5 后台观察者的 `rebuild` **落笔**（锁内重读行 → `CleanupPlanOps.carryOverSelection` 带上勾选 → 落库）、`approve`、`retry` 与 `openPlan` 复用草稿时的补保护信号都在同一把锁里（页面与后台观察者共用协调器，锁只能放这里；先取锁再切 IO 调度器，锁序 = 调用方发起顺序）。**`rebuild` 读媒体库在锁外**（F3）：大库 1–3 s 的 `loadItems` 若握着锁，任何方案页的改勾选与「批准清理」都会排在这一个重建后面（D5 观察者会把保鲜期内的草稿一个接一个地重建），界面上没有任何反馈——现在只有落笔那段在锁里：读库期间落下的勾选改动立刻生效，重建落笔时在锁内重读把它带上；读库期间用户批准 / 放弃了这份草稿，重建的落笔因行已不是草稿被丢弃（用户批准的是他看到的那份清单）；`createdAt` 取「开始读库」与行里现有值的较大者（排在另一个重建后面的重建不把时钟拨回去，方案页不会重新提示「分析有了新结果」）。`openPlan` 复用草稿时**行在锁内重读**——等锁期间（如 D5 重建正握着锁落笔）它可能已被整份改写，拿锁外读到的旧行补信号再写回会冲掉重建结果；行已不存在 / 已不是草稿（被批准、被放弃）就按重新生成处理——重新生成（`prepareDraft`，读媒体库 1–3 s）在锁**外**（F4）：锁内只做「重读 → 补保护信号 → 返回」，重读到行已不是草稿就返回 null、放开锁后才 `prepareDraft`，不占着串行锁读库，别的方案的改勾选不必排在这一个重新生成后面。**迟到的保护信号** `CleanupPlanOps.applyLateProtections`：生成之后才变成「必须保留」的成员（去重结果里改了保留项 / 滑动整理点了 KEEP / 人物被命名）标 `mustKeep` 并移出默认勾选集与勾选集（`protectedCount` 加上本次新排除数）——`openPlan` 复用与 `approve` 之前补一次（`recheckProtections`，信号同建方案的 `currentProtections` = 数据源快照 ∪ 注入读取口的用户保留项），执行器在 `run` 里再补一次（最后一道闸：`protectionSource` 快照 ∪ 执行器自己注入的读取口 `userKeptUris`，与协调器同一个容器镜像 `dedupUserKeptUris`；这道闸在 `run` 的 `try` 内、写 EXECUTING 之前——读保护信号抛异常走执行兜底落 FAILED 并释放运行槽，不会把执行器占死）；只看 uri 集合的三条规则（KEEP 抑制 / 用户保留项 / 已命名·「我」人物——最后一条只作用于 App 转存与过期截图），收藏 / 稀缺人物 / 老照片仍以生成时为准。**过期草稿**：`approve` 对生成超过 `DRAFT_TTL_MS` 的草稿按 `EXPIRED` 拒绝（`CleanupRejectReason.EXPIRED` → `CleanupPlanEvent.EXPIRED` → 方案页 snackbar `cleanup_plan_expired`，零写操作；文案指向整理首页——「方案已过期，请回到「整理」重新打开」，因为从聊天方案卡「查看方案」打开的还是同一份过期草稿，只有整理首页会按过期草稿重新生成）。**`retry` 自愈**：没有剩余项的被中断 / 被停止方案照常启动（不再直接返回 false），执行器对空清单补成 COMPLETED 并发战报；平台不支持时拒绝；启动抛异常时状态复原、异常不漏出。**作废同范围旧草稿走 `discardDraft`**（单语句、只对仍是草稿的行生效），不会把读到之后才被用户批准的方案改成 CANCELLED。去重结果里的用户保留项由注入的读取口（`dedupUserKeptUris`）自己取：协调器在建方案（`prepareDraft` / `rebuild`）与补保护信号（`openPlan` 复用 / `approve`）时都并入，执行器的保护闸也并入，原地重建不再依赖调用方传入。**批准只认用户看过的候选**（F3）：方案页调 `coordinator.approve(planId, seen = plan.value)`，`seen` = 用户点「批准清理」时页面显示的方案；等锁期间方案被原地重建、并进来的新候选按默认勾上时，批准在锁内只执行 `seen` 的成员 ∩ 行里的勾选集（没看过的候选移出勾选集并落库，日志 `approve restricted to reviewed members`），`seen` 里的成员仍以行里的勾选为准——排在批准前面的勾选改动已经落库，不能拿 `seen.selectedUris` 整份覆盖回去；不传 `seen`（`null`）按行里的勾选集。**方案页自动补记完成**（F3）：方案流每发一帧，方案可续跑（`CleanupPlanOps.isResumable`）、未 `COMPLETED` 且 `CleanupPlanOps.remainingUris` 为空（被停止 / 被中断但其实已全部回收）时，`CleanupPlanViewModel` 经 `launchReportingFailure("close out")` 调 `coordinator.retry`——页面没有可点的「继续清理剩余项」（`CleanupPlanUiMapper` 的 `canRetry` 要求有剩余项），不补就一直停在「已停止」且没有战报；执行器忙时 `retry` 是空操作，行 `COMPLETED` 后不再触发；**每次页面生命周期只起一次**（`closeOutStarted`，F4）——补记会把行写成 `EXECUTING`（方案流因此再发帧），补记失败时行仍是「可续跑 + 没有剩余」，不设标记就成了「写一行 → 再失败」的死循环（执行器正忙同理，重开页面会再试）。方案页 `CleanupPlanViewModel.loaded` 初值 false，只在方案流发出首帧（含读失败降级为 null 的那一帧）后才为 true（原 `plan.map { true }` 一有订阅者读到 `plan` 的初值就是 true，「加载中 / 不存在」分不出来）；`startDedupAnalysis` 同样经 `launchReportingFailure` 兜异常。方案页「分享战报」（`CleanupPlanDoneBar`）把 `CleanupPlanReportCard.render`（1080×1350 位图 + PNG 落盘）放 `Dispatchers.IO`，期间按钮禁用、失败只记日志（聊天战报卡的分享按钮已于 2026-12-05 Ardot 批次移除，战报卡改为撤销入口），不在主线程同步渲染；发起分享的 `CleanupPlanReportCard.share`（`FileProvider.getUriForFile` / `startActivity`）同样包在 `runCatching` 里（F4，两处都是）——抛异常只记日志，不炸方案页 / 聊天页。
  - **D5 无快照冷启动（`CleanupDedupRefresher`；真机未验证，仅单测）**: 生成 / 复用草稿前经 `CleanupPlanCoordinator.dedupHook.ensureAnalysis()`——去重结果缺失或 ≥ 24 h 过旧（`DedupCoverageRules.STALE_MS` = `PreAnalysisConditions.DEDUP_STALE_MS`）且没在跑 → `preAnalysisScheduler.runNowAsync(PreAnalysisScheduler.TRIGGER_CLEANUP_PLAN)` 起后台去重分析（与 `TRIGGER_MANUAL` 同样豁免充电 / 亮屏守卫）；**方案本身照常即时出**（过期截图 / App 转存 / 大文件），不等分析。`PoLangApplication` 启动应用级观察者 `cleanupDedupRefresher.start(applicationScope)`：每次分析完成，把 30 分钟内生成过、且生成时间早于本次完成的草稿**原地重建**（`coordinator.rebuild`：同一个 id、`createdAt` 取「开始读媒体库」与行里现有值的较大者、读媒体库在串行锁外（见上「方案行改动串行化」）、`CleanupPlanOps.carryOverSelection` 带上用户改过的勾选——取消仍取消 / 加选仍选中 / 新候选按新默认、范围原样带过去），并向当前聊天会话插「重复照片分析完成，方案已更新」卡（`CleanupPlanNotice.ANALYSIS_DONE`，planId 非空）。信号源 `DataDedupSignalsSource`（`DEDUP_SCAN` 任务行 COMPLETED 的 `updatedAt` + `DedupScanService.sessionProgress`）；方案页草稿态横幅 ANALYZING（只说明）/ STALE（「开始分析」→ `startDedupAnalysis`）/ UPDATABLE（「更新方案」→ `refreshPlan`）；聊天 `prepare` 的结论按状态多一句。
  - **首页 hub 快照复用（性能）**: `MainActivity` 打开方案时传 `itemsSnapshot = dedupViewModel.hubItemsSnapshot()`——`DedupViewModel.hubComputation` 记 hub 最近一次计算所用的清单与钟点（去抖之前记，每次计算都刷新）；hub 上游活着（`hubUpstreamAlive`，由 `organizeHub` 的 `onStart` / `onCompletion` 维护）= 清单是活的、不看钟点，上游停了超过 `HUB_SNAPSHOT_MAX_AGE_MS` = 2 分钟才判旧 → 协调器回退 `organizeRepository.loadItems()`。`observeItems` 与 `loadItems` 走同一条 mergeRows 管线，方案与 Hero 数字同源；`CleanupPlanCoordinator.prepareDraft` 以分段日志（hook / protections / items / build / save / cancelOtherDrafts / snapshot）量耗时。
  - **后台扫描不接管首页（用户 2026-11-29 决定）**: D5 起的后台去重分析（与充电预分析同）只把结果先收着（`DedupViewModel.backgroundResults`），不把整理首页换成去重结果页——首页只有用户自己点「开始扫描」（`scanStartedHere`）才切 Scanning 态；结果在用户下次走去重入口时经 `showBackgroundResults()` 直接呈现。用户自己发起扫描（`startScan`）时把暂存的结果作废（`backgroundResults = null`）——用户自己的扫描优先，之后再去重入口不会端出比它旧的那份（里面的照片可能已经被这次扫描的结果回收掉）。
  - **红线**: 批准前零写操作（生成 / 改勾选 / 放弃都不碰媒体库）；keeper 与 mustKeep 成员永不进勾选集（`selectableUris` 排除）；只走 `TrashBackend` / `TrashSessionController`，不新造删除通路；已回收项永不回滚（取消只停后续批次，续跑从已执行集之后开始）；执行前按 `queryExisting` 复算清单（已不存在的 uri 计 skipped 不算失败）；`!TrashPlatform.current.supportsTrashRequest` 时入口不显示且批准被拒（`UNSUPPORTED`）；给 LLM 的工具结论只含计数 / 字节 / 类目名 / planId，uri 与路径不进模型上下文（[PRIVACY]）。UI SSOT：`organize.yaml` §2c；对话路径与两张聊天卡见 `docs/04-AGENT-CAPABILITIES/CAPABILITY_REGISTRY.md`（`ChatCleanupCapability`）与 `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`。
- **Pager 页单根铁律**: `DedupHomeRoute` 必须以单个 `Box(fillMaxSize)` 包裹 Scaffold + 详情页 + 预览层——HorizontalPager 会把 page 内容的多个根节点沿主轴顺序平铺（非 Box 式堆叠），多根导致详情页/预览层排到屏外「点击没反应」；页内新增全屏覆盖层一律挂进该 Box，不得作为独立根节点

### 2.4.1 照片地图 REGION 过滤（2026-12-12）

- `GalleryViewFilter.REGION` 由 Chat 端侧照片地图区域标记进入；`GalleryViewRequest.mediaIds` 来自该 part 的私有结果快照，不经搜索引擎或远程服务。
- `applyViewFilter` 对 ids 去重、按 999 分块读取并拍时间降序；空 ids 是空结果，绝不回退全量。标签走五语 `gallery_view_photo_region` plurals。
- `PhotoMapActions` 只接受 `serverId=polang` + 精确 `https://gallery.polang.invalid/regions/{regionId}`，其它 MCP part 或伪造 URL 不进入过滤。

### 2.5 自然语言搜索 (Natural Language Search)

> 完整实现链路、性能预算与源文件索引见 `docs/03-TECHNICAL-SPECS/GALLERY_SEARCH.md`。

**入口**: `GalleryTopBar` 搜索按钮 → `SearchTopBar` 输入框，搜索结果显示在 `GalleryScreen` 结果网格。

**技术规范**:
- **本地优先**: 所有查询在设备端完成，禁止上传用户照片或原始 query 到云端
- **搜索触发**: 输入框文本变化后无额外 debounce（由用户输入事件天然节流）；`GalleryScreen` 使用 `rememberCoroutineScope` 直接调用搜索引擎
- **搜索引擎**: `GalleryCapability.searchEngine`（`MediaSearchEngine`）由 `AppContainer` 注入，搜索失败时回退为空结果
- **召回链路**:
  1. `QuerySegmenter` 对中文 query 按语义/时间/实体分段
  2. `ExplicitFirstSearchPipeline` 优先执行结构化 SQL 召回（时间、地点、人脸、OCR、TAG 等显式维度）
  3. `SemanticSearchEngine`（MobileCLIP）在显式召回不足时补充语义召回
  4. `MediaSearchEngine.mergeAndRank()` 融合排序，结构化结果优先
- **结果展示**: 搜索命中结果包装为 `GroupedMedia(titleType = SEARCH)`，使用与主网格相同的 `MediaGrid` 组件，支持长按进入批量选择
- **结果刷新**: `GalleryScreen` 通过 `snapshotFlow { allMedia }.debounce(300)` 监听媒体库变化，搜索激活时自动重新执行当前 query
- **缩略图安全**: 搜索结果缩略图禁用 Coil crossfade，避免 `Canvas: trying to use a recycled bitmap` 崩溃

### 2.6 首页导航与底部悬浮 Tab

**首页定位**:
- `GalleryScreen` 由 `Screen.Main`（`MainPagerHost` Pager 容器，NavHost `startDestination`）承载为主页面页 0
- 系统返回键在相册无内部状态（无选择/Pager）时退出应用；主页面其他页按返回键切回相册页（`MainPagerHost` BackHandler）

**底部悬浮 Tab**:
- 使用共享组件 `MainFloatingBottomBar`（`features/main/MainFloatingBottomBar.kt`，底层 `FloatingBottomTab`），四项（相册/故事/对话/整理，图标 + 文字标签，自定义图标 `features/main/MainNavIcons.kt`）与 Pager 页序 1:1，本页相册项高亮（选中态异形「叠放照片」）；四项组成、图标与切页行为的归属口径以 `androidApp/AGENTS.md` §1.2 为准
- 位置：底部居中，底部 padding 16.dp，悬浮于媒体网格之上；相册详情态（`selectedMediaIndex != null`）隐藏；胶囊固定 300×56，每项图标 24（2026-12-03 大手版，自 22）+ 10sp 标签（`BottomTabTokens`）；点击经 `switchMainPage` 瞬时切页（无滑动动画）

**顶栏 actions（Ardot 2026-12-03 定稿，`topbar.yaml` v3）**:
- 图标：搜索 / 分组菜单 / 设置换 IconSet 自定义线性 `ic/search` / `ic/filter` / `ic/settings`（`features/common/topbar/TopBarIcons.kt`，构造 helper `features/common/components/LineIcons.kt` 与底栏 `MainNavIcons` 共用）；「开始扫描」动作用 `TopBarIcons.Play` 圆角播放三角（与扫描中 Material Pause 配对——2026-12-04 起不再用 ic/scan 四角框表启动语义），模型中心（`TopBarIcons.CloudDownload`）/ 暂停等无稿对应的功能钮仍用 Material Outlined；2026-12-05 晚四轮 IconSet 重绘后全部字形按组件源 22 网格重导出（圆角播放三角 / 方头 filter 三线 / search 圆心 (9.8,9.8) r5.6 / 齿轮与 chevron 重导出，详见 `topbar.yaml` v3.3）
- 大手版（2026-12-03）：顶栏高 48 → 56、图标 22 → 26、`TopBarTokens.spacing` 0 → 2（36dp 钮内 26dp 字形 → 字形间距 12，同稿）；底栏图标 22 → 24；图标按 Ardot 新实例尺寸重导出（描边保持 1.6）

**设置与模型中心入口**:
- 设置：统一放在 `GalleryTopBar` 动作区最右侧，点击跳转 `SettingsScreen`
- 模型中心：`GalleryTopBar` 动作区 CloudDownload 图标直达；设置主菜单「AI 与系统」组「模型中心」列表行也可进入

**语音 Agent 面板**:
- 位置：右下角，底部 padding 84.dp，位于底部 Tab 上方
- 使用 `GalleryAgentPanel` + `AgentChatPanel` 公共组件
- 负责自然语言相册浏览/编辑/管理指令

### 2.7 图片编辑器（Photo Editor，2026-07 Phase 1）

**模块定位**: 从 MediaPager 进入的独立非破坏性图片编辑器，基于配方（Recipe）模型实现裁剪、调节、美颜、滤镜（Phase 2）、标记（Phase 2）五大类编辑。

**技术规范**:
- **入口**:
  - MediaPager 顶部工具栏 ✨ 编辑按钮（`AutoFixHigh` icon），仅 `MediaType.PHOTO` 显示
  - **长按图片区域**：直接进入编辑器（带 `HapticFeedbackType.LongPress` 触感反馈）
  - 两者均通过 `onNavigateToEditor(asset)` 回调导航到 `Screen.PhotoEditor(sourceUri, recipeUri?)`
- **导航路由**: `MainActivity` NavHost 注册 `photo_editor/{sourceUri}?recipeUri={recipeUri}&autoOptimize={autoOptimize}`，可选参数 `recipeUri` 用于重新编辑已保存的副本，`autoOptimize` 用于进入时自动触发 AI 一键优化
- **非破坏性编辑**: 原图始终不动；保存时生成新文件写入 MediaStore（`Pictures/PoLang/EDITED_${timestamp}.jpg`），并将本次完整配方持久化到 `photo_edit_recipes` 表
- **配方数据模型**: `EditRecipe`
  - `crop: CropRecipe` — 裁剪比例、旋转角度、水平翻转
  - `adjustments: AdjustmentRecipe` — 亮度、曝光、对比度、饱和度、色温、色调
  - `beauty: BeautySettings` — 复用相机侧美颜面板与 GPU 处理管线
  - `colorFilter / styleFilter` — 色调/风格滤镜（Phase 2 占位）
  - `markup: List<MarkupAction>` — 涂鸦/马赛克/文字标记（归一化坐标，已实现）
- **状态与历史**: `PhotoEditorViewModel` 管理 `State`（Loading / Ready / Error），内部使用 `EditHistory` 支持撤销/重做；预览通过 `_recipeChanges.debounce(200)` 自动触发
- **处理管线**: `RecipeApplier`
  1. `applyCrop()` — 按 `AspectRatio` 自动居中裁剪，支持 90° 旋转与水平翻转
  2. `applyGpuEffects()` — 调用 `PhotoProcessor.process()` 应用美颜与 GPU 滤镜
  3. `applyMarkup()` — 叠加涂鸦路径/马赛克 Shader/文字（标记在裁剪与 GPU 效果之后绘制）
- **性能与内存**:
  - 预览图按最长边 2048px 降采样解码
  - 所有处理在 `Dispatchers.Default` / `Dispatchers.IO` 执行
  - `sourceBitmap` 在 ViewModel `onCleared()` 时回收
- **I18N**: 编辑器内所有标签、内容描述、错误提示均已提取到 `strings.xml`，同步覆盖英文 / 简体中文 / 繁体中文 / 西班牙语 / 法语

保存成功后经 `navController.popBackStack()` 返回并 `viewModel.refreshMediaLibrary()` 刷新媒体库。

### 2.8 OCR 文字识别集成

**技术规范**:
- **触发入口**: 
  - 工具栏"提取文字"按钮
  - ~~长按图片文字区域（已改为进入图片编辑）~~
- **状态管理**: 使用 `MutableStateFlow<OcrResult?>` 管理识别状态（Loading/Success/Error）
- **资源释放**: ViewModel `onCleared()` 时调用 `ocrUseCase.close()` 释放 ML Kit 资源
- **结果展示**: 原位浮层卡片展示识别结果，支持复制与分享
- **异常处理**: 识别失败时显示友好错误提示，记录日志

### 2.9 TAG 生成精细控制（2026-06 新增）

**入口**: `TagGenerationControlScreen`（已并入整理+扫描合并页 SCAN Tab：主页面 Pager 页 3 `OrganizeHomeRoute`，原 `tag_control` NavHost 路由已删除；入口 = 设置主菜单「AI 与系统」组「TAG 生成控制」列表行（经 `organizeTabRequest` 预选 SCAN Tab）+ 胶囊「扫描」分段 + hub 索引带「继续扫描」；embedded 模式下顶栏不内置状态栏避让且无返回箭头（根页规则），由合并页胶囊条统一避让）

**技术规范**:
- **3-Pass 混合管道**（另有 legacy `MOBILE_CLIP_ENCODING` Pass，仅保留用于历史任务兼容及单独重编码场景，不在常规扫描链中）:
  - **Pass 1**: `FACE_DETECTION` — 人脸检测 + 人脸 Embedding + MobileCLIP 语义编码（语义编码已内联合并到本阶段）
  - **Pass 2**: `DBSCAN` — 全局人脸聚类
  - **Pass 3**: `IMAGE_TAGGING` — 端侧多模态标签生成（场景/活动/物体/标签/摘要）；默认打标器 Florence-2（`TaggerModelSelector.defaultKey = "florence2_base"`），Qwen3-VL-2B 为可选打标器
- **类别到 Pass 映射**（`TagCategory.toPasses`）:
  - `FACE` → `FACE_DETECTION` + `DBSCAN`
  - `SCENE / ACTIVITY / OBJECTS / TAGS / SUMMARY` → `IMAGE_TAGGING`
- **队列编排**: `TagScanOrchestrator` 持久化任务队列，支持暂停/恢复/取消/失败重试
- **增量去重**: 默认跳过近期已覆盖所有请求 Pass 的媒体，按 `oldest-first` 排序避免老照片饿死
- **精细控制**: 支持按 `TagCategory`（人脸/场景/活动/物体/标签/摘要）和时间范围（全部/7天/30天/90天）重新生成
- **OpenCL 守护**: `OpenClGuardian` 在 Pass 3 前 warmup，超时后自动降级 CPU 并记录设备黑名单
- **模型加载**: `TagGenerationScheduler.ensureModelLoaded()` 优先 OpenCL（用户开启且未降级），失败/warmup 超时后降级 CPU
- **状态观察**: 通过 `TagGenerationService.sessionProgress` StateFlow 显示进度、预计剩余时间、暂停/恢复按钮
- **进度口径立法（2026-10-05 修订，取代 2026-10-01 版）**: 进度分**任务域**与**库域**两个作用域，各自单一数据源、禁止混拼（旧版「任务中心 progress = 库级 ?: 任务级」fallback 混拼已拆除）。计算核心 = shared `domain/tagscan/ScanProgressCalculator`（双端 SSOT，纯函数 + commonTest 矩阵）：
  - **任务域加权进度**（任务中心进度条、前台通知 setProgress、扫描页顶部 progBar）：`fraction = 1 − (w₁·r₁ + w₃·r₃) / (w₁·r₁₀ + w₃·r₃₀)`，w = 各 Pass 单张实测中位耗时（冷启动默认 0.8s/7s）。自动 sweep 基线 = 启动时全库待办快照（photo-only，含未入队积压，跨 50 张链式批次连续不归零；扫描中途新增照片按基线钳制不进本轮分母 + sweep 内单调钳制）；手动会话（regenerate/单 Pass/进程重启恢复）基线 = 任务表总数。ETA 与进度同源：etaMs = 当前剩余工作量。
  - **库域加权完成度**（扫描页圆环唯一百分比）：`( w₁×(N−r₁) + w₃×(N−r₃) ) / ( N×(w₁+w₃) )`，N = 照片总数（**photo-only**——视频永不进流水线，旧版含视频分母导致永不收敛 100% 已修：`MediaDao.getUnlabeledPhotoCount`）；新增照片拉低完成度是诚实口径，不钳制。Service 活跃期 ≥1s 节流发布，圆环缺帧时本地同公式构造（同口径，仅传输不同）。
  - 任务级 processed/total（一媒体多任务）只允许「第 x/y 张」自然语言叙述（`tag_scan_narrative*`），禁止渲染为百分比。`TagPassProgress`/`tagPassProgress()` 保留服务阶段行（分母已统一 photo-only）。

**UI 结构（v2 重设计 + 2026-10-01 扫描进度单口径锚点，英文体验优先）**:
- 页面自上而下四个区块：`Library`（Stats 置顶：图库统计 + 语义索引覆盖）→ `Scan` → `Stages` → `Regenerate`
- **Scan 区块（统一槽位，单口径锚点 + 分层披露）**：
  - 空闲：`ScanActionCard`（状态 chip「Up to date / N pending」+「Scan new / Rescan all」；caption 与轨道均为库域加权完成度，见上方口径立法）
  - 会话活跃/暂停/过渡/终态失败：一张 `ScanProgressCard` 主状态卡（阶段名标题 + 「第 x/y 张」叙述行 + 库级完成率轨道 + 全部会话操作按钮；独立会话控制卡已删并入）。UI 模型全部由 domain 纯函数 `domain/tag/scan/ScanCardUiModel.kt` 的 `scanCardUiModel()` 产出（§7 边界态矩阵，JVM 全矩阵可测），UI 层零逻辑；容器色 RUNNING/过渡=primaryContainer、PAUSED=secondaryContainer、终态失败=errorContainer
  - 美学打分（非会话制）`AestheticProgressCard` 同槽位互斥（仅非扫描态显示）
  - 进程死亡对账 FAILED → `InterruptedScanCard`（主按钮 = 增量续扫断点恢复）
- **Stages 区块**：4 个 `StageRow`（Faces/People/Content tags/Quality scores，右侧 `percentRounded()` 百分比或人数 + chevron；描述行参数化库级覆盖叙述 `tag_pass_scope_*`），点按弹 `StageActionSheet`；会话活跃（含暂停/过渡态）时整卡锁定（alpha 0.38 + 点击守卫）
- **Regenerate 区块**：类别/时间范围 chips + 「Overwrite existing」开关（关 = 仅补齐缺失）；会话活跃时锁定（alpha 0.38 + 提交守卫）
- **全量二次确认**：选 Reprocess everything 先弹 AlertDialog 确认再下发 intent（`intentScanPass1/2/3Full`、`intentScoreAestheticFull`）
- **前台通知**：标题 = 阶段名/暂停/完成整句键，正文 = 叙述行（`tag_scan_narrative*`），`setProgress` = 任务域加权进度（`weightedFraction`，缺帧回退库域完成度，再缺不定态）；`formatDuration` 在 `domain/tag/scan/ScanCardUiModel.kt` 与屏幕共用
- **视觉规格对齐 Ardot 稿 `gallery/tag_control` / `gallery/tag_stage_sheet`**（两帧已迁至 `Organize` 页，帧名与 node id 171:273/172:113 未变）：卡片=surfaceContainer r16、瓦片/轨道/Cancel=surfaceVariant、弹层/确认框=surfaceContainerHighest、描边=outlineVariant、强调=primary（#8FD6C6）、渐变按钮/大数字=ChatBubbleTokens 品牌渐变；Stats 瓦片无图标（数值 17sp + 标签 11sp）、覆盖环为实色 primary 弧；弹层选项卡带单选圈（点卡片直接执行）+ 通栏 Cancel；自定义 44×26 TagSwitch 与 h28 chip（选中=primary 14% 底+描边）
- 文案规范：按钮/标题一律短文案（Faces、Scan new、Rescan all、Regenerate），五语（EN/zh-CN/zh-TW/ES/FR）键同步，新增键以 `tag_section_*` / `tag_stage_*` / `tag_scan_*` / `tag_overwrite_*` 前缀

按类别重新生成经 `TagGenerationService.intentRegenerateCategories(categories, startTimeMs, fullMode)` 以前台 Service 下发。

### 2.10 缩略图缓存策略 (LruCache)

**技术规范**:
- **内存缓存**: 使用 Coil 的 `MemoryCache`，占可用内存 25%
- **磁盘缓存**: 占磁盘空间 2%，目录为 `cache/image_cache`
- **加载优先级**: 当前可见项优先加载，预加载相邻项
- **OOM 保护**: 系统内存紧张时自动降低非可见图片质量
- **位置记录**: 使用 `mutableStateMapOf<Long, Rect>` 记录缩略图位置，支持展开动画
- **回收位图保护**: 搜索结果缩略图禁用 Coil crossfade（口径见 §2.5 缩略图安全）

### 2.11 无障碍语义 (Accessibility Semantics)

**目的**: 让 AccessibilityService / UI Automator / ReAct Agent 能够识别网格中的具体媒体项，而不是只能看到空的可点击容器。

**实现位置**: `features/gallery/components/MediaGrid.kt` → `MediaItem()`

**技术规范**:
- **每个缩略图必须提供 `contentDescription`**，格式为 `"<类型>，<文件名>"`
  - 照片: `R.string.media_type_photo` + `asset.fileName`
  - 视频: `R.string.media_type_video` + `asset.fileName`
  - 文档: `R.string.media_type_document` + `asset.fileName`
- **视频叠加图标**单独设置 `contentDescription = R.string.media_type_video`
- **选择模式下**通过 `stateDescription` 暴露选中状态
  - 已选中: `R.string.media_state_selected`
  - 未选中: `R.string.media_state_unselected`
- **多语言**: 类型与状态文案必须提取到 `strings.xml`（已支持 zh / zh-rCN / zh-rTW / en / es / fr）

**验证方式**:
```bash
adb shell settings put secure enabled_accessibility_services com.mamba.picme/.accessibility.PoLangAccessibilityService
adb forward tcp:27183 tcp:27183
python3 scripts/ui_driver.py dump
```

预期在相册网格中能看到类似：
```
[android.view.View] 照片，TEST_PERSON_林依晨_1782859757911.jpg clickable, bounds=(...)
[android.view.View] 视频，share_xxx.mp4 clickable, bounds=(...)
```

### 2.12 故事 Story（F3 独立页）

**模块定位**: 故事 feed = 故事融合页（`MemoriesHomeRoute`，主页面 Pager 页 1，`MAIN_PAGE_MEMORY`；2026-12-05 融合改版：`MemoryScreen` 为合并页内容区，顶栏（标题「故事」+ 筛选/设置）由合并页渲染，人物为 feed 末尾 section 不再分段，合并页规格见 `docs/08-UI-SPECS/screens/main-nav.yaml` §0.1）+ 故事详情页（NavHost 路由 `memory_detail/{memoryId}`）；纯端侧规则生成，零推理零上传（[PRIVACY]），对标小米系统相册分区 feed；Pager 页序与路由归属口径见 `androidApp/AGENTS.md` §1.2。设计 spec：已随交付清理（2026-09-06 memory-page，git 历史可查）。

**页面结构（`features/gallery/memories/MemoryScreen.kt`）**:
- 顶栏：由融合页宿主统一渲染（标准 `AppTopBar` 标题「故事」`memory_title` + 筛选（人物 showAll 切换）/ 设置 actions，内置状态栏避让）；2026-12-05 晚三轮改版：标题字号经 `AppTopBar.titleFontSize` 页级覆盖为 22sp（Ardot 故事页 bespoke 帧），全局顶栏标题标准为 17sp（`TopBarTokens.titleFontSize`）；本页从顶栏之下开始，不画顶栏
- 两分区 feed（`buildSections`）：时光（ON_THIS_DAY + RECENT_HIGHLIGHTS + PAST_HIGHLIGHTS，`memory_section_time`）→ 旅程（CITY，`memory_section_journey`）；空分区剔除不占位；PERSON 类型故事的 feed 分区已于 2026-12-05 融合改版下线（`MemoriesGenerator` 仍生成，不再展示）；feed 末尾经 `peopleSection` slot 挂人物 section（`features/person/components/PersonSection.kt`：标题 `memory_section_people` + `PersonListItem` **双列竖排网格**——Ardot `sec_people` carousel 为 wrap 布局随整页滚动，卡宽 =(行宽-12)/2 ≈174，persons 为空不渲染）；人物区之后经 `groupPhotosSection` slot 挂合影 section（2026-12-07 合影组合聚类，`features/person/components/GroupPhotoSection.kt`：标题 `memory_section_group_photos` + 「全部」→ `group_photo_list` 路由，组合卡 `GroupPhotoCard` 双列网格只露前 4 个，组合 = 照片已识别人物集合恰好相同（≥2 人）的动态分组，`PersonViewModel.groupPhotoCombos` 流，空不渲染；点卡进相册 `GalleryViewFilter.COMBO` 过滤态；UI SSOT `docs/08-UI-SPECS/screens/group-photos.yaml`）；feed 与人物/合影 section 皆空显示整页空态 `memory_empty_page`；LazyColumn 底部 contentPadding 96.dp 预留底 bar 悬浮遮挡
- 卡片形态（2026-12-05 晚三轮 Ardot `memory/feed` 改版，尺寸 token 经 design-tokens.json `memoryPage` codegen）：时光分区 = **全出血 hero 卡 393×221 无圆角**横滑（`fillParentMaxWidth()` 占满视口 + `rememberSnapFlingBehavior` 吸附翻页，无 contentPadding），**底部渐变蒙层回归**（高 131，黑 0→72%），标题 26sp 白 SemiBold + 1px 60% 黑投影（Ardot t_shadow）起始 20 / 底 18，副行 12sp 行距 7；>1 张时卡行下渲染**居中** pager dots（激活 24×4 主色 / 未激活 8×4 onSurfaceVariant 40%，r2，gap 6，激活点 = firstVisibleItemIndex）；旅程分区 = **194×110 r8** 卡横滑（**贴边无 padding**，gap **4**，无 dots），蒙层高 66（0→70%），标题 22sp 起始 12 / 底 12 / 行距 6，副行 12sp；分区头 = 标题 17sp SemiBold + 右侧「全部」`memory_view_all`（12sp Regular，`MemorySectionHeader`），点击分别进 `trip_list` / `person_list` 路由（自建轻量列表页，见下）；时光分区无分区标题；段顶 20；人物卡（`PersonListItem`）投影 2dp 海拔（近似 Ardot y2/blur10/8%）
- 竖版大卡（`MemoryBigCard`）：168×224 dp 圆角 16（`MemoryPageTokens`：cardWidth/cardHeight/cardCornerRadius/cardSpacing/sectionHorizontalPadding/sectionTitleSpacing，经 `design-tokens.json` SSOT codegen 双端同步）；封面 Coil size(512) crossfade(false)（recycled bitmap 红线）；底部渐变蒙层 + 左下 17sp Bold 白字标题 + 12sp 80% 副行；`contentDescription = "title · subtitle"`；点击进详情页、长按弹隐藏确认
- 「全部」列表页（2026-12-05 晚三轮新增，Ardot 无目标页设计帧 → 自建轻量页）：`TripListScreen`（`features/gallery/memories/TripListScreen.kt`，路由 `trip_list`，自持有 `MemoriesViewModel`、过滤 CITY、LazyVerticalGrid 双列、卡等比 194:110、空态 `memory_empty_page`）；`PersonListScreen`（`features/person/PersonListScreen.kt`，路由 `person_list`，自持有 `PersonViewModel`、LazyVerticalGrid 双列 `PersonListItem`、PersonInfoScreen 覆盖层 + 头像拍摄/重新评分/snackbar 逻辑仿 `MemoriesHomeRoute`，点封面弹栈 + 相册过滤 `gallerySearchRequest = "" to personId`）
- 底 bar：由合并页宿主持有（共享 `MainFloatingBottomBar`，四项与 Pager 页序 1:1，口径见 `androidApp/AGENTS.md` §1.2）；故事项（`MainNavIcons.Memories`）selected 高亮（图标 + 标签着色 primary，点击空操作）；其他页经 `onSwitchMainPage` → `switchMainPage(index)` 瞬时切页

**生成规则（`domain/memories/MemoriesGenerator.kt` 纯函数，now/zoneId 注入确定性，JVM 可测）**:
- 五类故事：ON_THIS_DAY（与 now 同月同日的往年 ≥4 张，year < now 未来年份排除）、RECENT_HIGHLIGHTS（近 30 天已评分 ≥6 张）、PAST_HIGHLIGHTS（全量已评分 ≥6 张，RECENT 兜底——recent 生成时互斥不补位，防止老图库只剩单卡）、PERSON（已命名非本人人物 ≥6 张，前 3）、CITY（同城 ≥6 张，前 2）；CITY 与 PAST_HIGHLIGHTS 填 `earliestCaptureDate`/`latestCaptureDate` 供日期范围副行；总量截 `MAX_CAROUSEL`(10)
- 截图在生成前整体排除（先于各类型命中数与成卡阈值计算；详情「全部」与分享同样不含截图）：Android 以 `relativePath` 截图目录为主、`Screenshot`/`截屏` 文件名与既有标签为兜底，iOS 以 `PHAsset.mediaSubtypes.photoScreenshot` 为主、同样文件名/标签兜底；零新增推理
- 精选排序：人物/景色内容档优先（两者兼具 2 档 > 任一命中 1 档 > 其他 0 档）→ 美学分降序（null 排最后）→ 拍摄时间新的在前，截 `DETAIL_LIMIT`(12) 张，封面取首张；人物信号 = `hasFace || faceId != null`，景色信号 = 既有本地内容标签命中自然/城市景观词；其他与未打标照片不硬过滤，仅降档；`Memory.allItemUris` = 非截图全部命中按拍摄时间降序不截断（详情页「全部」开关与分享全集用）
- 仅 `MediaType.PHOTO` 参与；`MemoryInput.personId` = 媒体 `faceId`（`media_assets.faceId` 为 personId 的 TEXT 形态）
- **结构化文案（I18N 红线）**：`Memory` 只携带结构化字段（type + label（人物/城市名）+ hitCount + latestYear + monthDay（`java.time.MonthDay`）+ 旅程日期范围字段）；UI 层 `features/gallery/memories/MemoryTexts.kt`（`memoryTitle`/`memorySubtitle`）经 stringResource 还原（`memory_on_this_day`/`memory_recent_highlights`/`memory_person_title`/`memory_photo_count` 等键，五语同步），月日按 skeleton "MMMd" 取当前 Locale 最佳 pattern 本地化（不硬编码英文 pattern）
- **旅程卡副行 `cityDateRange`**（`MemoryTexts.kt`，对齐小米）：同年月 → 本地化 yMMMM（skeleton 经 `getBestDateTimePattern` 取当前 Locale 最佳 pattern，en "May 2025"、zh "2025年5月"）；跨月/跨年 → "startYear · endYear"（如「2025 · 2026」）；字段缺失（非 CITY）容错返回空串

**数据链（`MemoriesViewModel`，Activity 级 VM，Memory 页与详情页共用）**:
- `combine(MediaDao.getAllMedia, PersonDao.observeAll, MemoryHiddenStore.ids)` → generate → `flowOn(ioDispatcher).stateIn(WhileSubscribed(5000))`
- **隐藏过滤只在展示层**：`allGenerated`（未过滤全集）为 `observeMemory(id)` 数据源，详情页直达/刷新后 id 稳定可复原（含已隐藏条目）；`memories` 为剔除隐藏后的展示集
- 人物映射只取已命名人物（`PersonEntity.name` 非空），`NamedPerson(personId.toString(), name, isSelf)`

**隐藏持久化**:
- 长按大卡 → 根 Box 内 `AlertDialog` 确认（`memory_hide` / `memory_hide_confirm` / `memory_hide_cancel`）→ `hideMemory(id)`（runCatching 包 DataStore 写入，失败置位 `hideError` 一次性标志不崩溃，`consumeHideError` 消费）
- `MemoryHiddenStore`（domain 接口）/ `DataStoreMemoryHiddenStore`（data/preferences 实现）：user_preferences DataStore `memory_hidden_ids` stringSet，存 Memory.id；展示集经 combine 重发自动消失
- v1 无「重新启用」入口，隐藏确认文案不承诺恢复（`memory_hide_confirm`）

**详情页（`MemoryDetailScreen`，蒙德里安重设计）**:
- 整页一条竖向滚动长列表（LazyColumn，头图/开关均随列表滚动不钉顶不悬浮）：AppTopBar（返回 + Story + 右上分享图标）→ 16:9 头图（宽撑满、高 = 屏宽×9/16，Coil size(1080) crossfade(false)，底部渐变蒙层 + 左下 20sp Bold 白字标题 + 13sp 副行：`memory_items_count`(hitCount) · 分类型后缀——ON_THIS_DAY/RECENT_HIGHLIGHTS 接 `memorySubtitle`、CITY 接 `cityDateRange`、PERSON 不接）→ 元信息行（左 = 精选/全部胶囊分段开关，右 = `memory_items_count`(displayUris.size) 计数）→ 蒙德里安拼贴网格（五种卡块：2×2 大卡左/右、2×1 横幅左/右、三方卡行；单元 = (屏宽-32-8)/3，间距 4，r8；大卡/横幅 Coil size(720)、方卡 size(360)，`memory_photo_cd` 无障碍序号跨卡块连续）
- **拼贴洗牌（`domain/memories/MemoryMosaic.kt` 纯函数，JVM 可测）**：seed = FNV-1a 32bit(memory.id) → xorshift32 逐块等概率抽取五种卡块，与上一块同向（左/右）重抽至多 3 次仍冲突取方卡行；大卡块耗 3 项、横幅 2 项；尾行剩余 ≤3 一律方卡行补齐；同 id 同 URI 集输出恒定，媒体增删序列自然顺延不承诺稳定
- **图片预览**：封面与网格照片点击打开全屏 `MediaPager` overlay（同 Gallery/Chat 宿主范式，非路由；页面根为单 Box 承载 Column + 预览层）；`Memory` 只存 uri，经 `MemoriesViewModel.assetsByUri`（uri → MediaAsset 全库索引）反查定位初始页，未解析项剔除；预览内删除/OCR/跳编辑器/证件照经 Activity 级 `MediaViewModel` 与导航回调（删除授权写法同 ChatScreen）；删除后预览集合随媒体库流自动收缩、删空自动收起；`BackHandler` 优先关预览再弹栈；精选/全部开关切换收起预览（索引口径已变）
- **精选/全部分段开关**：内联于网格区顶部元信息行（`memory_detail_best` / `memory_detail_all`），`showAll` 按 `remember(memory?.id)` 切故事时重置回精选；`displayUris = showAll ? allItemUris : itemUris`；分段项带 `role = Button` + `selected` 语义
- **分享集合跟随开关**：分享图标按当前 `displayUris` 发 `ACTION_SEND_MULTIPLE` + `FLAG_GRANT_READ_URI_PERMISSION`（写法同 `GalleryUtils.shareMediaAssets`）
- MainActivity 路由内 collect `observeMemory(id)`（未过滤全集 Flow，列表刷新不 stale、冷恢复随流复原不闪空态）；id 失效（媒体清空等）→ `memory_detail_empty` 空态

**v1 不落表说明**: 故事不建 Room 表/快照，每次由媒体 + 人物流实时生成，无 DB 迁移成本；隐藏集仅存 DataStore stringSet（id 字符串，个位数量级）。若未来需要跨设备同步或「那年今日回顾历史」，再评估落表。

## 3. adb 自动化测试命令 (Gallery Test Commands)

> **实现状态（2026-07）**: 旧版 Camera/Gallery 同源广播命令体系已随图片编辑器重构移除。当前仅保留可直接通过 `am broadcast` 触发的导航类命令；编辑器内部参数调节命令后续通过 UI Automator / 新的测试通道覆盖。

**命令列表**:

| 命令 | 参数 | 说明 |
|------|------|------|
| `enter_gallery` | — | 从相机页进入相册（CameraScreen 处理） |
| `open_photo` | `index` (int) | 跳转到指定索引的图片 |
| `long_press_photo` | — | 长按照片，触发进入独立图片编辑器 |
| `start_ocr` | — | 触发 OCR 文字识别 |
| `dismiss_ocr` | — | 关闭 OCR 结果浮层 |
| `toggle_landmark` | — | 切换人脸关键点覆盖层 |
| `toggle_info` | — | 切换信息浮层显示 |
| `delete_photo` | — | 删除当前照片 |
| `share_photo` | — | 分享当前照片 |
| `start_tag_scan_all` | — | 启动 TAG 全量扫描 |
| `start_tag_scan_incremental` | — | 启动 TAG 增量扫描 |
| `pause_tag_scan` | — | 暂停当前 TAG 扫描 |
| `resume_tag_scan` | — | 恢复当前 TAG 扫描 |
| `cancel_tag_scan` | — | 取消当前 TAG 扫描 |

**adb 示例**:
```bash
# 进入相册
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action enter_gallery

# 打开第 3 张图片（索引从 0 开始）
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action open_photo --ei index 2

# 长按照片进入编辑器
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action long_press_photo

# 启动 TAG 全量扫描
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action start_tag_scan_all

# 暂停 / 恢复 / 取消 TAG 扫描
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action pause_tag_scan
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action resume_tag_scan
adb shell am broadcast -a com.mamba.picme.TEST_COMMAND --es action cancel_tag_scan
```

**实现细节**:
- TAG 扫描命令通过 `TagGenerationService` 对应 Intent 触发，无需 UI 处于前台
- 编辑器导航命令由 `MediaPager` 通过 `LaunchedEffect` 订阅并转换为 UI 回调；编辑器内部状态不再通过广播命令控制

## 4. Agent 执行规约 (Execution Rules)

- **图片加载**: 必须使用 Coil 框架，配置内存与磁盘缓存策略
- **线程管理**: 分组计算、OCR 识别、搜索执行必须在后台线程执行
- **手势冲突**: 放大态必须禁用 HorizontalPager 翻页 (`userScrollEnabled = false`)
- **资源释放**: OCR Detector、Bitmap 使用后必须调用 `close()` / `recycle()`
- **I18N**: 所有分组标题、操作按钮、搜索空态文案必须提取到 strings.xml
- **日志规范**: 关键操作（分组切换、删除、OCR、搜索）需记录 `PoLang:Gallery` 日志
- **权限处理**: 读取相册需申请 `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` 权限
- **状态持久化**: 分组模式切换后无需持久化，应用重启恢复默认 `NONE`
- **搜索注入**: `GalleryCapability.searchEngine` 必须由 `AppContainer` 在应用启动时注入，禁止直接 `new MediaSearchEngine(...)`

## 5. 常见陷阱检查清单 (Checklist)

- [ ] 是否在 UI 线程中执行了分组计算？(必须使用 Dispatchers.Default)
- [ ] LruCache 是否设置了合理的上限？(避免 OOM)
- [ ] 放大态是否正确禁用了翻页？(userScrollEnabled = false)
- [ ] OCR 引擎是否在 ViewModel 销毁时释放？(onCleared 中 close)
- [ ] 批量分享是否正确授予了 URI 权限？(FLAG_GRANT_READ_URI_PERMISSION)
- [ ] 滚动时是否频繁创建对象？(应在构造函数中初始化)
- [ ] Flow 是否正确使用了 stateIn？(避免重复订阅)
- [ ] 图片加载是否处理了异常？(Coil 的 onError 回调)
- [ ] 长按触发批选时是否有触感反馈？(HapticFeedback)
- [ ] 重复扫描是否在后台线程执行？(避免阻塞 UI)
- [ ] TAG 扫描任务是否正确持久化到 `tag_scan_tasks` 表？(异常恢复)
- [ ] Pass 3 Qwen 推理是否经过 `OpenClGuardian` 超时保护？(防止 OpenCL 挂起)
- [ ] 按类别重新生成时是否正确映射到 Pass 阶段？(人脸→Pass 1+2，其他类别→Pass 3)
- [ ] 沉浸式模式是否在 DisposableEffect 中正确清理？(onDispose 恢复系统栏)
- [ ] 缩略图位置记录是否在重组时丢失？(使用 remember)
- [ ] 搜索结果缩略图是否禁用 Coil crossfade？(避免 recycled bitmap 崩溃)
- [ ] 搜索模式下删除/授权后是否重新执行当前 query？(观察 `allMedia` 变化)
- [ ] 搜索空态、结果数量文案是否已提取到 strings.xml？(I18N)

## 6. 与产品文档对照 (Product Alignment)

**必须满足的产品指标**:
- ✅ 高刷流畅滚动 → LazyVerticalGrid + Coil 缓存 + beyondBoundsPageCount
- ✅ 智能聚类 → GetGroupedMediaUseCase 支持 6 种分组模式
- ✅ 流体动效 → HorizontalPager + ZoomableImage 手势联动
- ✅ 批量操作 → mutableStateListOf 支持连续批选与全选；搜索结果支持相同操作
- ✅ 独立图片编辑器 → 非破坏性配方编辑，裁剪/调节/美颜五语本地化，保存为新副本并持久化配方
- ✅ OCR 本地识别 → ML Kit 离线引擎，ViewModel 生命周期管理
- ✅ TAG 生成控制 → 3-Pass 队列 + 类别/时间范围精细控制 + OpenCL 超时降级
- ✅ 自然语言搜索 → `MediaSearchEngine` + `SemanticSearchEngine` 本地召回；结果网格支持长按批量选择

**技术决策记录**:
- 选择 HorizontalPager 而非 ViewPager2：与 Compose 生态无缝集成，手势控制更灵活
- 使用 StateFlow 而非 LiveData：支持冷流、操作符丰富，与 Coroutines 深度整合
- LruCache 上限设为内存 25%：平衡清晰度与内存占用，OOM 风险可控
- 分组计算放在 UseCase 层：遵循 Clean Architecture，便于单元测试与复用
- OCR 资源在 onCleared 释放：避免内存泄漏，符合 ViewModel 生命周期规范
- TAG 扫描使用持久化队列：支持暂停/恢复/取消，避免后台被系统回收后丢失进度
- OpenCL 推理由 `OpenClGuardian` 守护：warmup + 连续失败降级 CPU，降低设备兼容性风险
- 搜索结果缩略图禁用 Coil crossfade：规避 LazyVerticalGrid 复用 item 时 Bitmap 已回收导致的崩溃
- 搜索模式下订阅 `allMedia` 变化：删除/授权完成后自动刷新搜索结果，保证数据一致性
- 图片编辑器使用独立屏幕 + `EditRecipe` 配方模型：支持撤销/重做、非破坏性保存、配方持久化与再次编辑
