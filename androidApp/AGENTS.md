# App 模块技术实现规范 (App Module Implementation)

> **边界声明（Boundary Statement）**
> - 本文档仅承载 `:androidApp` 主应用模块的实现细节（架构、组件、导航、依赖注入）。
> - 产品目标与验收口径以 `PRODUCT.md` 为准；交互流程与体验规则以 `docs/01-PRODUCT/FEATURES.md` 为准。
> - 顶层治理规则（角色协作、全局红线、文档流程）以根目录 `AGENTS.md` 为准。
> - 美颜引擎实现细节见 `engines/beauty-engine/AGENTS.md`；Agent Runtime 实现细节见 `shared/AGENTS.md`。
> - 禁止将模块级实现细节回填到顶层 `AGENTS.md`；跨模块或专项技术内容应下沉到对应模块文档或 `docs/*_TECH_SPEC.md`。

**模块定位**：`:androidApp` 是 PoLang 的主 Android 应用模块，承载 Compose UI、页面导航、依赖注入、数据持久化、网络请求和功能集成。作为最外层模块，`:androidApp` 负责将 `:shared`（Agent 编排层 KMP 模块）、`:engines:beauty-api`、`:engines:beauty-engine`、`:engines:sentencepiece` 四个独立库组装为完整应用（Agent 框架为 Koog 外部依赖，经 `:shared` 透出；VLM JNI `.so` 经 `:engines:agent-native` 传递）。

**主要维护者**：项目开发者

**阅读对象**：项目开发者、AI Agent

---

## 1. 核心架构 (Core Architecture)

### 1.1 分层架构

```
features/                 ← Compose UI + ViewModel（用户可见页面）
    ↓
domain/usecase/           ← 业务逻辑编排（纯 Kotlin，无 Android 依赖）
domain/repository/        ← 仓储接口定义
    ↓
data/                     ← 仓储实现、Room DB、DataStore、Retrofit
    ↓
di/                       ← AppContainer 手动 DI（无 Hilt/Dagger）
```

### 1.2 页面导航（主页面 Pager + NavHost 二级页，Gallery 为默认首页）

**主页面（`Screen.Main` 单 destination，`features/main/MainPagerHost.kt` 以 HorizontalPager 承载 4 页）**：

| 页索引 | 页面 | 定位 |
|--------|------|------|
| 0 | `Gallery` | **默认首页** — 智能相册、媒体浏览、AI 搜索、分类管理；底部悬浮 Tab（共享 `MainFloatingBottomBar`，图标 + 文字标签）聚合 相册/回忆/对话/整理 四项（与 Pager 页序 1:1，相册项本页高亮、选中态异形「叠放照片」）；设置入口在顶部栏最右侧 |
| 1 | `Memories+People`（回忆+人物合并页） | `MemoriesHomeRoute`（`features/gallery/memories/`，2026-12-03 按 Ardot `people/grid` / `memory/feed` 定稿合并）— 标准顶栏标题恒「回忆」+ 顶部居中胶囊分段「回忆 \| 人物」；「回忆」= 三分区大卡 feed（`MemoryScreen` slot 嵌入）/「人物」= meta 行 + 人脸聚类网格（`PersonScreen` slot 嵌入，筛选/评分/重聚类 actions 经 `topBar` slot 挂入共享顶栏）；分段态由 MainPagerHost `rememberSaveable` 持有，外部入口（设置页「人物」/相册人物过滤返回/扫描页「查看人物」/OpenUI PEOPLE）经 `memoriesTabRequest` 一次性预选；相册页右滑即达，系统返回切回相册页不弹栈；根页挂底 bar（回忆项高亮） |
| 2 | `Chat` | AI 对话主页，仅远程模型；沉浸式二级身份（无底 bar、顶栏返回相册、横滑可达） |
| 3 | `Organize`（整理+扫描合并页） | 整理+扫描双 Tab 容器（`OrganizeHomeRoute`，2026-09-06 合并；2026-12-03 Ardot 定稿起顶部按 Tab 互斥：整理 Tab = 标准 `AppTopBar` 标题行「整理」+ 扫描 action（`TopBarIcons.Scan` 开始/暂停打标扫描，共享 `TagScanToggleState`）+ 设置 action；「整理 | 扫描」胶囊两 Tab 常驻（整理 Tab 在标题行之下）；hub 态子页不再画自己的顶栏）— Tab「整理」= 去重 2.0 主页（`DedupHomeRoute` embedded，三级尺度重复/相似照片扫描、保留规则与回收站清理），Tab「扫描」= TAG 生成控制（`TagGenerationControlScreen` embedded，原 `tag_control` 路由并入）；聊天页左滑即达，系统返回切回相册页不弹栈；外部入口（设置页）经 `organizeTabRequest` 一次性预选 Tab；根页挂底 bar（整理项高亮，Dedup Scanning/Results/Cleaned 态门控隐藏防 CTA 遮挡） |

> **2026-12-03 主导航收敛（四项带标签，Ardot 定稿）**：底 bar 由五项纯图标改为四项图标 + 文字标签（相册 / 回忆 / 对话 / 整理，自定义线性图标 `features/main/MainNavIcons.kt`：Ardot IconSet `ic/gallery` `ic/gallery_sel` `ic/memories` `ic/chat` `ic/tidy` 22×22 路径平移为 Kotlin ImageVector）；页序 相册 0 / 回忆+人物 1 / 对话 2 / 整理 3（`MAIN_PAGE_GALLERY` / `MAIN_PAGE_MEMORY` / `MAIN_PAGE_CHAT` / `MAIN_PAGE_DEDUP`，`MAIN_PAGE_COUNT` = 4，`MAIN_PAGE_PEOPLE` 删除）；人物不再独占 Tab，并入回忆页分段。底栏组件 `FloatingBottomTab` 固定 300×56、四项等分、`selectedIcon` 可选异形；尺寸走 `BottomTabTokens`（`design-tokens.json` v3.3.0 codegen）。人物相关入口（MainActivity 设置页两处 `onNavigateToPeople`、`GalleryScreen` 人物过滤返回 `onOpenPeople`、`OrganizeHomeRoute` 扫描页「查看人物」、OpenUI `PEOPLE`/`MEMORY`）统一经 `memoriesTabRequest` 预选分段。SceneManager：合并页（含人物分段）沿用 GALLERY 场景。spec：`docs/08-UI-SPECS/screens/main-nav.yaml` v2（iOS 待 `/ios-follow` 跟随）。**顶栏同日按 Ardot 核心页定稿更新（大手版）**：高 48→56、图标 22→26、actions 间距 `TopBarTokens.spacing` → 2（字形间距 12）；底栏图标 22→24；图标按 Ardot 新实例尺寸重导出重生成（描边保持 1.6）；搜索 / 筛选 / 设置 / 扫描换 IconSet 自定义线性图标（`features/common/topbar/TopBarIcons.kt`，helper `features/common/components/LineIcons.kt` 与 `MainNavIcons` 共用，无稿对应的功能钮保留 Material）；回忆+人物页顶栏末位设置 action（`onOpenSettings`）；整理页整理 Tab 胶囊 → 标题行（扫描 Tab 保留胶囊）；聊天页图标行补扫描（开始/暂停）+ 设置、移除「清空对话」按钮（用户 2026-12-03）；spec `topbar.yaml` v3。
>
> **2026-07 主页面 Pager 化**：主页面由 `HorizontalPager`（`beyondViewportPageCount = MAIN_PAGE_COUNT - 1`，页面全部常驻组合）承载，横滑跟手、线性顺序、无循环回绕；底部 Tab/编程入口经 `switchMainPage` 瞬时切页（无滑动动画）；相册（详情/多选）与聊天（全屏预览）通过 `onHorizontalSwipeEnabledChange` 局部禁用外层滑动；Chat/人物页跳相册搜索经 `searchRequest` 状态驱动（不再走 `gallery?query=` 路由参数）。原 `MainPageSwipeWrapper` 已删除。
>
> **2026-09-06 Memory 独立页**：Pager 追加第 5 页「回忆」（index 4，`MAIN_PAGE_MEMORY`，`beyondViewportPageCount` 随之 = 4），对标小米系统相册分区 feed；实现细节见 `features/gallery/AGENTS.md` §2.12。
>
> **2026-09-06 导航统一（五页一面、聊天沉浸）**：底 bar 五项与 Pager 页序 1:1（相册 PhotoLibrary / 整理 CleaningServices / 聊天 / 人物 / 回忆 AutoAwesome），收敛为共享组件 `MainFloatingBottomBar`（`features/main/`）。**页面身份规则**：根页（相册/整理/人物/回忆）= 无顶栏返回箭头 + 渲染底 bar 高亮自身项 + 系统返回经 MainPagerHost BackHandler 回相册页；沉浸二级页（聊天）= 有返回出路、不渲染 bar。页面自身有底部 UI/全屏态时隐藏 bar（先例：相册详情态、Dedup CTA 三态）。打标 bar 项移除（深链仍走 `organizeTabRequest`）；`Screen.People` 死声明删除。spec：已随交付清理（2026-09-06 main-nav-unification，git 历史可查）。
>
> **2026-09-06 整理+扫描合并页**：原 Pager 页 1（去重 2.0 `DedupHomeRoute`）与 NavHost 路由 `tag_control`（TAG 生成控制）合并为页 1 双 Tab 容器 `OrganizeHomeRoute`（顶部胶囊分段开关「整理/扫描」，两子页以 `embedded` 模式嵌入保留各自顶栏 actions）；`tag_control` 路由删除，悬浮底栏两图标与设置入口均切页并预选对应 Tab（页内 Tab 态由 MainPagerHost `rememberSaveable` 持有，外部经 `organizeTabRequest` 驱动）。
>
> **2026-08-26 相机路由化**：相机页从 Pager 移出（原页 0 席位由相册整理接替），改为 NavHost 全屏路由 `Screen.Camera`——唯一用户入口为头像拍摄（`AvatarCaptureController` 登记 pending 后 navigate），Agent `navigate_to(camera)` 由 `NavigationCapability` 直接 navigate 该路由；相机会话门控由 Pager `isActivePage` 改为路由生命周期（`backStackEntry.lifecycle ≥ RESUMED`）驱动，离开即解绑释放。

**NavHost 二级页**：

| Screen | Route | 定位 |
|--------|-------|------|
| `Main` | `main` | **startDestination** — 主页面 Pager 容器（上表 4 页） |
| `Camera` | `camera` | 相机全屏页（2026-08-26 路由化）— 拍照、美颜预览、语音控制；仅头像拍摄与 Agent `navigate_to(camera)` 进入，会话按路由生命周期（≥RESUMED）门控 |
| `PhotoEditor` | `photo_editor/{sourceUri}?recipeUri={recipeUri}&autoOptimize={autoOptimize}` | 图片编辑器 — 从相册 MediaPager 进入；`recipeUri` 重新编辑已保存副本，`autoOptimize` 进入时自动触发 AI 一键优化 |
| `IDPhoto` | `id_photo/{sourceUri}` | 证件照制作 |
| `OrganizeCategory` | `organize_category/{category}` | 整理中心类目详情（F1，2026-09-05）— AI 预选网格 + 批量回收站清理/恢复；路由段为 `domain.organize.OrganizeCategory` 枚举名，非法值弹栈；VM 经 `AppContainer.createOrganizeCategoryViewModelFactory(category)` 构建（TrashSessionController 在 VM 内 new，backend = DedupTrashBackend 包装 dedupTrashManager） |
| `OrganizeSource` | `organize_source/{source}` | 来源详情页（Agent 清理 M1 Task 7.5，2026-11-22）— hub 来源账行进入的按 App 浏览媒体网格 + 回收站删除/恢复；无 AI 预选（selected 默认空集）+ 两段分组（全部媒体日期降序 / 珍贵保护不可选）；路由段为 `domain.organize.AppSource` 枚举名，非法值弹栈；VM 经 `AppContainer.createOrganizeSourceViewModelFactory(source)` 构建（TrashSessionController 在 VM 内 new）；实现细节见 `features/gallery/AGENTS.md` §2.4 |
| `OrganizeCategories` | `organize_categories` | 全部类目页（整理首页 v3，2026-11-29）— 承接从首页下移的六张完整类目卡（可展开去重卡 + 类目卡，含「可释放 / 高置信 / 待确认 / 受保护」明细）；复用 Activity 级 `DedupViewModel`（看板 / 保留策略 / 扫描）；「开始扫描」后 popBackStack 回首页看扫描进度；类目「需先扫描」= popBackStack + `organizeTabRequest = SCAN`；入口 = 整理首页「全部类目 ›」与「更多类目」瓷贴（`MainPagerHost` 自持 navController，`launchSingleTop`）；实现细节见 `features/gallery/AGENTS.md` §2.4 |
| `CleanupPlan` | `cleanup_plan/{planId}` | AI 清理方案详情审批页（AI 清理闭环 M2，2026-11-29 落地）— 整条链路**唯一的批准闸门**：摘要卡（预计释放 / 已勾选 N 项 / 保护提示 / 静默回收提示）+ 按类目 × 来源分节的逐张明细（keeper 与用户保留项带「保留」标签不可勾选）+ D5 去重分析横幅（草稿态）+ 按状态切换的底栏（草稿「批准清理」/「放弃方案」→ 执行中进度 +「停止」→ 完成「分享战报」/「完成」→ 停止 / 中断「继续清理剩余项」；被放弃的草稿「方案已结束」）；`scopeCategory` 非 null = 只含一类（批准只清理这一类，标题 = 类目名）；入口 = 整理首页 Hero「让 AI 整理」与「方案详情 ›」（整份）、入口开启时的清理建议行（单类）、任务中心 `CLEANUP_EXECUTE` 任务卡（`CleanupExecuteTaskAdapter.planIdOf(task.id)` 反推）、聊天方案卡 / 战报卡「查看方案」；`planId` 为空直接不渲染；VM 经 `AppContainer.createCleanupPlanViewModelFactory(planId)` 构建；根部挂 `TrashConsentLauncher(controller = cleanupConsentController)` 只负责拉起系统回收站确认（结局由后台执行器消费——不能换成 `TrashAuthEffects`）；实现细节见 `features/gallery/AGENTS.md` §2.4，UI SSOT `docs/08-UI-SPECS/screens/organize.yaml` §2c |
| `SwipeReview` | `swipe_review?monthStart={monthStart}` | 手势快速整理全屏页（F2，2026-09-05）— 右滑保留 / 左滑跳过 / 上滑删除（点按=跳过），DELETE 批量提交系统回收站；KEEP 决策写入 30 天抑制历史（DataStore `swipe_keep_history`）不再入队；hub「滑动整理 / Swipe to tidy」瓷贴（`org_quick_tidy`，整理首页 v3）点亮；`monthStart` 默认 -1 = 全量建队，>0 或负值（东八区 1970-01 起点为负）为 hub「按月回顾」瓷贴（P0-3）建队月份起点，顶栏显示月份标题；VM 经 `AppContainer.createSwipeReviewViewModelFactory(monthStartMs)` 构建 |
| `MemoryDetail` | `memory_detail/{memoryId}` | 回忆详情页（F3，2026-09-18 蒙德里安重设计）— 整页单条滚动长列表：16:9 头图（左下蒙层白字标题 + hitCount·分类型副行）+ 内联「精选/全部」元信息行（右计数）+ 蒙德里安拼贴网格（五种卡块按 memory.id 种子确定性洗牌、同向不相邻，`domain/memories/MemoryMosaic` 纯函数）（`displayUris` = `itemUris`/`allItemUris` 跟随切换，分享集合同步跟随，ACTION_SEND_MULTIPLE）；封面/网格照片点击进全屏 MediaPager 预览（2026-09-06 补齐：`MemoriesViewModel.assetsByUri` uri→MediaAsset 反查，预览内删除/OCR/跳编辑器/证件照经 Activity 级 MediaViewModel，删除授权同 ChatScreen 写法，删空自动收起，返回键优先关预览）；路由段为 Memory.id（`Uri.encode`，Navigation 自动解码一次），数据取自 Activity 级 `MemoriesViewModel.observeMemory(id)` Flow（未过滤全集，已隐藏条目可复原，冷恢复不闪空态），id 失效 → 空态；VM 经 `AppContainer.createMemoriesViewModelFactory()` 构建 |
| `Settings` | `settings` | 设置 — 主菜单（2026-08-26 列表式改版：账号 Hero 卡 + 个性化/功能/AI 与系统/其他四组列表行） |
| `SettingsCategory` | `settings/{category}` | 设置二级分类页 — 路由段为枚举名小写：`account`、`camera`、`system`、`remote_model`、`local_model`、`sandbox`、`developer`（2026-08-16 `camera_beauty` 更名 `camera`，承载相机状态记忆与重置；休眠 `gallery` 分类已于 2026-09-05 整块删除） |
| `AddRemoteProvider` | `settings/add_remote_provider` | 添加远程模型 — 供应商列表页（精确路由，优先于 `settings/{category}` 占位匹配；2026-08-21 替代原 AddProviderModelDialog 弹窗） |
| `ProviderConfig` | `settings/provider_config/{providerId}` | 供应商配置页 — API Key + 模型单选 + 自定义模型 ID；`providerId=custom` 为自定义供应商形态（含 Base URL）；保存后确定性弹回远程模型列表 |
| `ModelCenter` | `model_center/{categoryTag}` | 模型中心 — 按服务功能分类管理本地模型 |
| `TagViewer` | `tag_viewer` | 标签查看页 |
| `MemoryFacts` | `memory_facts` | 设置子页 — AI 记忆（人物关系区 + 事实记忆区的查看/编辑/删除/清空），从设置主菜单「功能」组「AI 记忆」列表行进入 |
| `DataPrivacy` | `data_privacy` | 数据隐私说明页 |
| `CommunicationChannel` | `communication_channel` | 通信通道设置页 |
| `Debug` | `debug` | 开发工具 — 日志、截图、样本数据生成 |
| `JsBridge` | `jsbridge` | JS 沙箱调试页 |
| `SearchTest` | `search_test` | 搜索诊断测试页 |
| `SentencePieceTest` | `sentencepiece_test` | SentencePiece 翻译测试页 |
| `LlmLog` | `llm_log` | LLM 调用日志查看页 |
| `TaskCenter` | `task_center` | 任务中心（2026-09-26，spec US-12~16 提前落地）— 工程师任务跨会话集中管理：进行中/历史分区（历史封顶 50 条）、审批动作（继续/交付/重试/暂不/到此为止）、点击项回 chat 锚定任务卡（Activity 级 `chatTaskAnchor` 一次性请求态，仿 `gallerySearchRequest` 先例）；入口在 Chat 顶栏任务图标（`activeEngineerTaskCount` 角标）与任务卡「查看全部」；VM 经 `AppContainer.createTaskCenterViewModelFactory()` 构建，审批动作复用 Activity 级共享 ChatViewModel 的 `*FromCenter` 入口（prime 补种 + sessionId 显式落库）；2026-09-26 用户任务协议 M1 起改双 Tab（工程师任务 | 后台任务，默认落位=工程师有活跃→工程师、否则后台有活跃→后台、手选固定）：后台 Tab 数据源 = `UserTaskRegistry`（`user_task` 表 + 内存进度合并流），适配器 TAG 扫描/模型下载经组合根 `startUserTaskAdapters()` 注册，顶栏角标 = 工程师活跃 + 用户任务活跃合并计数 |

> Chat/Gallery/Organize(整理+扫描)/Memories+People 为 `Main` 内部 Pager 页，不单独注册 destination；相机为 NavHost 全屏路由（`camera`）；完整路由定义以 `navigation/Screen.kt` 为准。

> **2026-06 产品重心转移**：Gallery 为默认首页，Camera/Chat/ModelCenter 作为纯图标入口从 Gallery 底部悬浮 Tab 进入，Settings 从顶部栏进入；设置页已拆分为 6 个二级分类页，主菜单保持一屏可见；Model Center 内置于 Settings 的 AI 助手卡片第一项，分类按服务功能（必须/聊天/相册打标/美颜相机）重排，聊天分类聚合文字与语音模型，并提供必须模型一键下载；重复照片管理已升级为设置主菜单「相册整理」一级入口与主页面 Pager 页 1（2026-08-26，原「Settings 相册功能卡片」入口废弃）；Camera 页已移除设置入口。
>
> **2026-08-26 二次调整（对上段的修正）**：相机自悬浮 Tab 移出、路由化（见上「2026-08-26 相机路由化」），悬浮 Tab 首项改为相册整理；设置主菜单改列表式分组，「AI 助手卡片」移除——Model Center 为「AI 与系统」组列表行，AI 记忆为「功能」组列表行。
> - **16 KB 适配**：MediaPipe tasks-vision 升级至 0.10.26，sherpa-onnx 升级至 1.13.3（内置 ONNX Runtime 1.24.3），`onnxruntime-android` 同步升级至 1.24.3，上述 native lib 均已 16 KB 对齐，满足 Google Play Android 15+ 要求。详见 `PRODUCT.md`。
> - **largeHeap（2026-11-29）**：`AndroidManifest.xml` 的 `<application>` 加 `android:largeHeap="true"`——标签扫描（Florence-2）期间全量媒体读取 + 模型常驻，默认 256 MB 的 Java 堆上限在测试机上一天内撞了 5 次（崩溃签名 `MediaDao.getAllMedia`，标签扫描期间进程反复 OOM）；用户 2026-11-29 同意单独提高堆上限，测试机上限变为 512 MB。**这是缓解不是根因修复**（全量读取的内存形态未改）；注意 XML 注释不能写在标签的属性列表里（清单解析失败），只能放在标签之前。

### 1.3 关键入口文件

| 文件 | 职责 |
|------|------|
| `PoLangApplication.kt` | Application 初始化：DI 容器、Native 库加载、AgentOrchestrator 预配置 |
| `MainActivity.kt` | 单 Activity：Compose NavHost、主题/语言管理、Navigation/System Capability 注册、模型下载弹窗 |
| `navigation/Screen.kt` | sealed class 定义所有路由 |

---

## 2. 子包结构 (Package Structure)

基础包：`com.mamba.picme`

### 2.1 功能层 (`features/`)

| 功能 | 路径 | 核心文件 | 说明 |
|------|------|---------|------|
| **Agent** | `features/agent/` | `GlobalAgentPanel.kt` | 全局悬浮 Agent 面板 |
| **BackupRestore** | `features/backuprestore/` | `BackupRestoreActivity` | 数据备份与恢复入口（本地数据导出/导入，备份模型 v5） |
| **Chat** | `features/chat/` | `ChatScreen`, `ChatViewModel`, `ChatThreadSidebar`, `ChatTitleGenerator`, `browser/BrowserLiveSessionController` | AI 对话二级页，从相册首页进入，支持多线程；🔴 **膨胀冻结（2026-11-07 架构健康审计 P1）**：`ChatViewModel`（3960 行 + 26 字段 `ChatViewModelDependencies` 容器，行数已随 browser 接缝等拆分自 4697 回落）禁止新增字段/依赖/方法，新能力一律走独立 delegate（向 `ChatViewModelDependencies` 加字段视同破坏冻结）；**冻结违反登记（2026-11-24 本地回合 OpenUI 统一批次，如实记录）**：本批次在 ChatViewModel 本体新增 1 方法 + 2 字段——`insertAssistantFinalMessage`（终结落卡统一分流：开关 on 且程序形态 → `insertPartsMessage` 落 OpenUiCard part + reasoning/source 前置；否则走原 `insertAgentMessage` 文本兜底）、`openUiPreviewRound`（流式程序预览轮内 latch，防抖动来回切）与 `openUiPreviewThrottle`（2026-11-26 Task 13 追加：程序预览写入节流器 `OpenUiPreviewStreamThrottle`，镜像 server OpenUiContentStreamTracker 48 字符/80ms 粒度压帧——低端机流式预览 OOM 修复；收尾 flushTail 保尾帧，判定/清空针对最新完整文本）；动因 = 该批次 ChatViewModel 属禁改区（计划裁定只改落库/分发/取消三处窄接缝），未达到新建 delegate 的量级，遗留至 streaming/cloud 接缝 delegate 拆分（审计排期项）时一并收编；`ChatScreen`（3191 行）新 UI 区块一律进 `components/`；delegate 拆分进度：browser 接缝已拆（`browser/BrowserLiveSessionController`，2026-11-07 P1-3b——live 态/WS 推流/HTTP 轮询/takeover 动作通道/宽限兜底 close/定格落库全量迁出，VM 仅留 UI 调用面转发与 turn 两钩子），streaming/cloud 接缝按审计快照排期；首条消息自动生成会话标题；支持对话式图片编辑（`edit_image`），结果以 `AGENT_EDIT_RESULT` 消息 inline 返回；分层记忆 M4（2026-10-11，spec《chat-agent-layered-memory》）：主从制——Room 有界长期轨 SSOT（每会话 500 行，超出删最旧）+ Koog 短期派生缓存，`sendMessage` 前置冷启动重建（短期轨空时取 Room 最近 50 条候选投影，save 再按 8000 token/10 条裁剪；OpenUI 终稿剥离盲区见协议 §5）+ `deleteSession`/`clearChat` 调 `clearChatMemory` best-effort 删除传播；工程师任务卡：`components/EngineerTaskCard.kt`（五态渲染）+ `engineer/EngineerTaskReducer.kt`（SSE→状态机）+ `engineer/EngineerTaskSmokeSamples.kt`（/task 冒烟）；任务中心：`taskcenter/TaskCenterScreen.kt`（双 Tab：用户任务 | 工程师任务，工程师 Tab 仅白名单可见，2026-10-11）+ `taskcenter/UserTaskCard.kt`（用户任务卡，声明式动作按钮）+ `taskcenter/TaskCenterViewModel.kt` + shared `domain/chat/taskcenter/TaskCenterPartition.kt`（分区纯逻辑，自 engineer/ 上提），入口为顶栏任务图标（角标 = 工程师（仅白名单）+用户任务活跃合并）；🔴 消息模型/流式/渲染演进的上位约束 = ADR-016（宪法级）+ spec `docs/superpowers/specs/2026-09-27-chat-parts-rendering-design.md`（parts 化 / markdown AST→原生组件 / Turn 聚合，M1~M5）；ADR-016 M2（2026-09-27）：ChatViewModel 接线 turn 装配器（shared `domain/chat/streaming/` 的 ChatStreamTurnAdapter+TurnPartsReducer，onEvent 双轨喂 pacingController 与 feedTurn，emitChart/emitHtmlCard 落库后 ToolOutputAvailable 原位填充、eval 失败/清洗拒绝喂 ToolOutputError 瞬态闭环，reducer 访问全部漏斗 Main.immediate），任务卡 live 态 overlay 迁入 parts（`displayMessages` 经 `overlayLiveTaskState` 同 id 原位覆写 + 500ms 节流首值直通，toUiModel 对 TASK_CARD 恢复 parts 双读填充）；ADR-016 M4（2026-09-27）：渲染源切 parts——shared `domain/chat/ChatListFlattener` 拍平为 LazyColumn 独立 item（key=messageId:partId + contentType 复用桶，USER 整颗单 item，流式卡 part 三分流：OUTPUT_AVAILABLE 且产物行在场才跳过禁双显（产物行未达窗口期原位渲染防闪失，review 🟡3）/INPUT_* 占位/OUTPUT_ERROR 错误态）+ Turn 聚合间距阶梯（turn 间 lg/相邻文本 xs/卡片 sm，token 档）+ toUiModel parts 全量 decodePartsOrLegacy（媒体反馈内存快路径 parts 同源双写；loadMessages decode 段挂 Dispatchers.Default 挪出主线程，review 🟡2）；§8 性能收口：`compose-stability.conf` 稳定性显式清单（逐个核对不可变 + 类级 `**` 限 sealed 嵌套，streaming 可变装配类排除，review 🟡1）、collectAsStateWithLifecycle 全量、`rememberChatImageIsLive`（File.exists 移出组合期）、滚底/回锚改 flatItems item 粒度、isScrollInProgress 读取上移列表层；瞬态 parts 仍不落 Room（M5 前口径）；browser 直播卡（2026-10-06 browser-vnc M1 定稿；2026-10-09 M2 WS 推流 + 全屏接管）：`components/BrowserLiveCard.kt`（tool_browser INLINE 卡——头部行/16:9 帧区/动作流水≤3，watch M2 起走 WS 推流 + HTTP 轮询 1s 回退，触发点 2026-10-10 起在全屏接管页（打开且 running 才 `LaunchedEffect` watch + `DisposableEffect` onDispose 断开，帧跟随 live 态更新；INLINE 卡只吃动作级截图不发起推流）+ `BrowserFramePreviewOverlay` 升级全屏接管：Interact 模式点按→clickAt（ContentScale.Fit 映射回帧坐标）/拖动→scroll（取反符合触屏惯例）/底部输入框→typeText、Zoom 模式双指 1x~5x；M2.5（2026-10-11 UX 重构）：三段布局——顶栏（左上返回替代右上 X + 状态胶囊 LIVE/已暂停/会话已结束/重连中·域名 + 暂停/继续 + 模式切换）/帧区（Fit 居中，结束态 30% 黑+水印，暂停态定格+水印）/底栏（IME 附件行 ⏎/Tab/Esc 仅键盘弹出可见 + 输入行，imePadding 推起底栏、帧区随键盘收缩避让（M2.7 起 IME 弹出时帧区额外收缩底栏内容高度，控制行/输入行落在帧区下方黑带内不压帧），ImeAction.Send 发送不收键盘）；暂停 = 客户端停流不停会话（overlay 本地态经 onPausedChanged 回调 ChatScreen：paused 时 LaunchedEffect 分支 unwatch、恢复 re-watch，action 全部拦截 toast「已暂停」2s 节流）；双指捏合自动切 Zoom（Interact 手势并入 detectTransformGestures，zoom≠1 即切换并完成本次缩放）；帧外黑边无操作；Zoom 底栏隐藏改一次性手势提示；会话 running 退出 toast 提示可从卡片重进；特殊键发 action `key` params `{"key":"Enter|Tab|Escape"}`；M2.6（2026-10-11 Muse 形态复刻）：接管页三态状态机——observing 观看默认（帧区只读缩放，底部唯一大胶囊 CTA「接管浏览器」，无输入行）/ in_control（进入即 ChatViewModel.takeControlBrowserSession：browserUserControlledSessions 登记 turn 结束兜底 close 豁免 + stopGeneration 停 agent ≈ Muse「接管即暂停」，顶栏胶囊「你正在控制」蓝点，底栏控制行 交还控制|停止任务 + IME 附件行 + 输入行；交还不续跑 agent 且自动恢复推流，停止任务经 stopBrowserSession close 会话落定格卡）/ ended（水印 + 「返回对话」CTA，死会话不再暴露输入行）；M2.7（2026-10-11 接管交互链路修复）：动作通道 WS→HTTP 原文透传（`/v1/browser/action`，帧洪泛下 WS 文本被积压致点击/输入延迟数十秒；按会话 Job 链串行保序，session_expired 置会话失败转 OUTPUT_ERROR）；状态胶囊六态（新增「页面加载中」：动作后 2s 无新帧且 20s 窗口内）；重连判定改 socket 感知（静态页帧恒旧≠断流）；clickAt 坐标映射修偏（padding 挂容器层）；IME 遮挡修复（帧区额外收缩底栏内容高度）；⑤turn 结束兜底 close 竞态修复——宽限期 90s 调度（BROWSER_SETTLE_GRACE_MS），接管/观看豁免，新回合 flush 腾并发席位，观看页退出且无回合在跑立即 close 定格；⑥直播卡断锚修复——running 卡唯一锚点是流式占位消息（turn 结束即清除）、定格卡要等宽限 close 才落库，窗口期卡片从列表消失无法进卡；displayMessages 为无锚 live 会话合成瞬态占位消息兜底，Room 定格卡到达自动让位；服务端修复详见 server/AGENTS.md（代理应答 WS ping + 帧字节闸门））；M2.8（2026-10-11 手势统一）：in_control 取消 Interact/Zoom 子模式切换——点按→clickAt（缩放态经 graphicsLayer 逆变换 invertViewTransform 还原内容坐标）/ 1x 拖动→scroll / 捏合→就地缩放 1x~5x / 缩放态拖动→平移视野 / 双击→复位，顶栏模式切换按钮与 browser_takeover_mode_* 字符串移除）+ `BrowserActionFormatter.kt`（动作流水文案本地化）+ ChatViewModel browser live 态（`watchBrowserSession`/`unwatchBrowserSession` 经 `data/remote/picme/BrowserWebSocketClient`（M2.7 起 WS 仅帧接收 + `connectedSessions` 连接感知），`sendBrowserAction` 经 `BrowserSessionClient.rawAction` HTTP 通道，WS 帧事件原位覆写 `_browserLiveSessions` 内存态（500ms sample 节流 + shared `BrowserLiveOverlay` 同 sessionId 原位覆写，非主动断开仅降级记日志不标会话失败）+ `emitBrowserCardMessage` 定格卡落库 type=tool_browser + `pollBrowserFrame`/turn 结束兜底 close（HTTP 回退））；图片全屏预览（2026-11-27 统一为相册 MediaPager，spec `docs/08-UI-SPECS/screens/chat.yaml` §19）：chat 预览与相册预览同一组件——`components/ChatMediaPagerOverlay.kt` 桥接 `pages→assets`（Room `observeByUris` 按需反查命中用完整 MediaAsset，未命中的用户发送/AI 生成私有图合成 id=0 占位 asset）后直接挂 gallery `MediaPager`（缩放/长图/上滑删除/信息面板/OCR/图像理解/证件照全量继承，MediaPager 新增可选 `onShare` 覆盖参数支撑 chat 私有图经 FileProvider `cacheDir/share/` 分享）；旧自绘 `ChatImagePreviewOverlay`（含 `resolveChatPreviewActions`）已删除；chat 专属语义外挂——「保存到相册」按钮（isEditableResult 页叠于底栏上方）+ 切页 `touchEditImage` LRU 续期（经 onPageViewed 回传 uri 按列表序反定位）；依赖 Room 行的回调（回收站删除/证件照/summary）按 `asset.id=0` 守卫空操作（私有图被消息引用不可删）；删除走 Activity 级 MediaViewModel `requestTrash(asset, tag=preview_swipe_chat)` 系统回收站（三宿主范式 Chat 挂载点，`TrashAuthEffects` 按 tag 分桶拉起授权，Trashed outcome 收缩预览集合删空自动关闭，API<30 降级永久删除立即本地收缩）；编辑走 `onNavigateToPhotoEditor`、证件照走 `onNavigateToIDPhoto`（2026-11-27 新增回调，MainPagerHost 接线 `id_photo` 路由）；本地回合 OpenUI 统一（2026-11-24，spec《2026-11-24-local-turn-openui-unification-design.md》）：本地回合终结回复 turn-native 化，ChatViewModel 三窄接缝——`insertAssistantFinalMessage` 统一落卡分流（程序形态 → `insertPartsMessage` OpenUiCard part + reasoning/source 前置；非程序或开关 off → 原 `insertAgentMessage` 文本气泡）、`TextSnapshot` 程序前缀嗅探喂 `_openUiStreamProgram`（复用云端 `OpenUiStreamingCard` 预览管线零渲染层改动，轮内 latch `openUiPreviewRound`，工具轮叙述文本照旧打字机气泡；2026-11-26 Task 13：命中帧经 `OpenUiPreviewStreamThrottle` 节流写入——48 字符/80ms 双条件压帧 + 首帧/非连续直通保 latch 可观测 + 三收尾点 flushTail 保尾帧，低端机 256MB heap 流式预览 OOM 修复）、取消路径预览非空时半截程序丢弃不落库；回滚闸 = 设置页 `local_turn_openui_enabled`（默认开、五语）经 AppContainer provider → shared `AgentConfigurator`（开关变化进 `getChatAgent` 缓存键，下一条消息重建 AIAgent，无需重启）；三工具句柄回执（ChatSearchCapability/ChatGallerySummaryCapability 注册 LocalHandleStore，search/refine/get_gallery_summary 回执尾缀 `（数据句柄 handle: scan/<12hex>）`）+ `SearchMedia` 命令 `mediaType` 贯通——端侧 mediaType=video 全链路取数受限（搜索链路硬编码 PHOTO 过滤属本批次禁改区，Video 组件 `#videos` 投影暂不可达，挂后续 Delegate 口径解禁任务）；协议全链路口径见 `CHAT_PROTOCOL_TECH_SPEC.md` §2.10；「查看全部」全量浏览（2026-11-27，`OpenUiActionChannels.kt` 目的地闭集第八值 `scan_photos`，param=scan 句柄 id）：浏览卡「查看全部」不再 @ToAssistant 绕回模型（模型无全量展示手段只会再出 12 张卡死循环），ChatScreen `onCustomAction` 就地拦截——句柄全量命中集（Room 存完整结果，投影 60 cap 仅 LLM 面）经 `openui/ScanPhotosViewAll.kt`（parseScanPhotoIds JVM 可测）+ `resolveAllUrisInOrder` 解析开 chat 内全屏翻页预览，失效/为空五语 toast（`chat_scan_photos_unavailable`），MainPagerHost 兜底臂跳相册主页；**附修复（2026-11-27）**：`resolveAllUrisInOrder` 2026-11-11 有界并行重写后 `coroutineScope` 块返回表达式在 launch 子协程（排队 Main dispatcher）运行前即求值，slots 恒全 null 返回空列表——「查看全部」恒弹 toast；已改为收集 Job 后 `joinAll` 再聚合，`OpenUiPhotoResolverTest` 两条回归（139 条延迟解析全量返回 + 乱序完成保持输入序）；**网格缩略图点击全量翻页修复（2026-11-28）**：OpenUI 卡照片点击（OPEN_PHOTO）翻页集 = handle 全量命中集（`openui/ScanPhotosViewAll.kt` `resolveCardFullPhotoUris`——卡组合期预解析与点击时按需解析共用同一口径，预解析未就绪（冷启动负 id 反查数秒窗口）点击不再退化成网格 12 张子集），初始页 = 点击项在全量有序集中的自然下标（双向翻页，替代 11-01「点击位移至首位」）；`onPhotoClick` 签名改 `(uris, initialIndex)`，回归钉在 `ScanPhotosViewAllTest`；**预览回调守卫修复（2026-11-28）**：依赖 Room 行的回调（删除/证件照/summary）守卫由 `asset.id > 0` 改 `asset.id != 0`——生产 `media_assets` 主键全部为负数合成 id（`-(mediaStoreId*10+类型盐)`），`id > 0` 把全部图库媒体误判为占位图，OpenUI/普通 chat 图片进预览后上滑删除等回调被静默空操作（真机实锤）；**OpenUI 卡缩略图黑洞修复（2026-11-28）**：PhotoGrid id 列表来自 program 静态 props、解析 uri 快照无删除失效，chat 预览上滑删除后死 uri 渲染成占位黑洞——修复 = 仓库级 `deletedMediaUris` 删除集流（回收站 Trashed/永久删除双通道汇入，`AndroidMediaRepository` 接口新增）经 `OpenUiPhotoResolver` 非抽象成员透传（SAM 调用点零改动），PhotoGrid 剔除死格重排（`filterLiveGridIds` 纯函数 JVM 钉住，首批加载中未解析格仍落占位、加载结束未解析死格同剔）+ 卡 host 翻页全集预解析过滤已删 uri 防黑色翻页；**AI 清理对话路径（2026-11-29，AI 清理闭环 M2）**：`ChatScreen` 新增两个参数 `onOpenCleanupPlan: (String) -> Unit`（方案卡 / 战报卡「查看方案」→ `cleanup_plan/{planId}`，由 `MainPagerHost` 在 Chat 页调用处以 navController 接线）与 `cleanupPlanFlow: (String) -> Flow<CleanupPlan?>`（方案卡按 planId 实时读方案，`MainActivity` 传 `cleanupPlanCoordinator.observePlan`）；两张原生卡 `components/CleanupPlanPartBlock.kt`（`data_cleanup_plan`）/ `CleanupReportPartBlock.kt`（`data_cleanup_report`），`ChatViewModel.toUiModel` 对二者防御性落 `ChatMessageType.TEXT`（数据卡由拍平 item 渲染）；**云端 Agent 例外**：设置页实验开关「云端 Agent」开着时，清理类请求（shared `ChatLocalOnlyRequests.isLocalOnly`：「清理」「整理相册」「腾空间」「空间不够」等）仍留在本地 agent loop——云端会话至今只读、没有三个清理设备工具（首个写类设备工具入云端属 ADR-018 决策 1a 层面的产品决定，未做；真机 2026-11-29 实证：送云端会被当成相册盘点只回一段建议、不出方案卡） |
| **Chat JS** | `features/chat/js/` | `QuickJsEngine`, `QuickJsConverter`, `GalleryScriptHandlers`, `GalleryJs`, `ChartJs`, `CapabilityDispatchHandler` | QuickJS 沙箱引擎与 JSBridge 应用层（见下方 JS Engine 说明） |
| **CloudAgent** | `features/cloudagent/` | `CloudAgentChatScreen`, `CloudAgentChatViewModel`, `CloudAgentChannelResolver`, `CloudAgentTurnRunner` | 云端 Agent 实验页（ADR-018 M2，调试入口，豁免 PARITY）；M2.5（2026-10-17）Chat 主页实验接入：设置 → 远程模型区开关 `cloud_agent_enabled`（默认关），开 = ChatViewModel `sendMessage` 拦截至 `runCloudTurn`（占位消息整条粒度更新 + SSE 收尾统一落 Room modelUsed="cloud_agent"，云端会话按本地 sessionId 懒建复用/失效重建一次），回合内核 `CloudAgentTurnRunner` 调试页与主页共用；步骤时间线（2026-11-01，M1）：`CloudAgentTurnRunner` 自 action/observation 帧发 `StepStarted`/`StepFinished` → `AgentStepTimeline` reducer（同包，含 `agentStepLabelRes` 工具→五语文案映射）折叠为瞬态步骤列表（不落 Room，回合开始/结束 clear，server_time 与未知工具跳过、孤儿 observation 静默忽略）；主聊天页经 shared `CloudTurnReducer` 折叠并挂流式气泡 `agentSteps` 渲染，调试页 `CloudAgentChatViewModel` 由 `AgentStepTimeline` 接线（label 经注入 `stepLabel` resolver 解析，VM 不持 Context 保持纯 JVM 可测）渲染于 inFlight 区；UI spec 固化 `docs/08-UI-SPECS/CLOUD_AGENT_STEPS_TIMELINE.md`；OpenUI 调试入口合并（2026-11-07）：原 Debug 页「OpenUI 画廊」「扫码预览」两 Tab 合一迁入本页头部（扫码图标直达加载 + Widgets 图标开 `OpenUiDebugOverlay` 手输/历史/全组件画廊合一页），加载产物经 `injectOpenUiPreview` 插 OPENUI_CARD 内存消息上屏（OpenUiCardHost + 真实 `container.localHandleLookup`/`openUiPhotoResolver` 取数接缝——本机 local://scan/... handle 直出真实照片，跨设备 handle 解析 null 自然降级；2026-11-07 扫码相册「加载失败」根因即此前 stub 恒 null 误杀本机投影），Debug 页不再设这两个 Tab；头部 statusBarsPadding、输入行 navigationBarsPadding + imePadding 适配；AG-UI v2（2026-11-28，spec《2026-11-28-ag-ui-migration-design》M2）：`CloudAgentTurnRunner.runTurn` 优先 v2 端点（`CloudAgentClient.postMessageV2` → `/agent/v2/sessions/{id}/messages`，shared `AgUiSseParser` 解码），v2 路由缺失（404/406 且无 `{"error":...}` 业务体）自动回落 v1 同会话重发并置进程内粘性标记（`agUiEndpointSupported`/`markAgUiEndpointUnsupported`）；回滚闸 DataStore `cloud_ag_ui_enabled`（默认 true，仿 `local_turn_openui_enabled` 接线），主页 `runCloudTurnOnce` 与调试页同一闸现读；v2 帧经 shared `domain/chat/cloud/AgUiCloudTurnTranslator` 译为 shared `CloudTurnEvent`——TEXT_MESSAGE 聚合后同一 `looksLikeProgram` 嗅探、多 chunk 程序流经 `looksLikeProgramPrefix` 门判出 OpenUiCardDelta、`act-{eventId}` 步骤锚、CUSTOM 设备工具桥、RUN_FINISHED metadata → Done；主聊天回合状态与最终消息再由 shared `CloudTurnReducer`/`CloudTurnProjection` 统一（原 `CloudTurnCardFlush`/专用 OpenUI 落库副本已删，步骤时间线仅调试页保留 `AgentStepTimeline`），Room 仍走 `insertPartsMessage`，OpenUI `viewState` 更新走 shared `updateOpenUiViewState`；显式终止上一轮（M2.8，2026-11-29）：服务端 `POST /agent/round/cancel` per-user 取消在跑轮并等租约释放，`CloudAgentApi.cancelRound`（缺省实现供 fake 零样板，老服务端 404 降级）；主页 `runCloudTurn` 与调试页 `send` 遇 409 `round_in_flight` 自动「取消旧轮 + 同会话重发一次」（发新消息即作废旧轮），仍 409 才上屏 `cloud_agent_round_in_flight` 等待提示；回合协程被取消（停止/离页/会话切换）时经独立 IO 协程 best-effort 通知服务端——本地断流 ≠ 服务端停轮，且不能用 NonCancellable 内联（会拖住 activeChatJob 清空、输入区停在停止态）；iOS 调试页已同口径接线；**iOS 主聊天仅在 409 抢占时调 cancelRound，取消/离页时尚未通知服务端**（缺口详见 `CHAT_PROTOCOL_TECH_SPEC.md` §2.9/§5）；2026-12-02 `finishCloudTurn` 对服务端 RUN_ERROR 原因码（shared `cloudTurnErrorKind()`：`tool_loop_guard_tripped` / `max_iterations_reached`）映射 `chat_agent_loop_stuck` 五语文案，其它 serverError 原样 |
| **Camera** | `features/camera/` | `CameraScreen`, `CameraPreviewContent`, `CameraAgentCommandHandler` | 相机预览、美颜实时渲染、Agent 命令处理 |
| **Common** | `features/common/chat/` | `AgentChatComponents`, `AgentMessage`, `AiChatScreen`, `AgentMarkdown` | Chat UI 共享组件库（Camera/Gallery 复用）；`AgentMarkdown`（ADR-016 M3，mikepenz 0.41.0）为全 app Agent 正文 Markdown 唯一渲染入口（Chat 正文 MARKDOWN 段/浮动面板/悬浮气泡/视觉结果） |
| **Gallery** | `features/gallery/` | `GalleryScreen`, `MediaViewModel` | 智能相册浏览、AI 搜索 |
| **Editor** | `features/editor/` | `ImageEditScreen` | 图片编辑（美颜/滤镜/风格） |
| **IDPhoto** | `features/idphoto/` | `IDPhotoScreen`, `IDPhotoViewModel` | 证件照制作二级页（`id_photo/{sourceUri}`）；底部 4-tab（底色/尺寸/边缘/修补），修补 tab 涂抹手势 + 覆盖层，边缘 tab 三滑块（对比度/收缩扩张/羽化）松手触发预览更新 |
| **Main** | `features/main/` | `MainPagerHost` | 主页面 Pager 容器（Gallery/Memories+People/Chat/Organize 4 页横滑）+ `MainFloatingBottomBar` / `MainNavIcons` |
| **Person** | `features/person/` | `PersonScreen`, `PersonViewModel`, `PersonCoverResolver` | 人物聚类独立页 |
| **Settings** | `features/settings/` | `SettingsScreen`, `SettingsViewModel`, `LlmModelManagerScreen`（含 `ModelCenterScreen` composable）, `MemoryFactsScreen` | 设置与模型管理；`MemoryFactsScreen` 为「AI 记忆」管理二级页（人物关系区查看/编辑/删除 + 事实记忆区查看/编辑/删除/清空） |
| **TagViewer** | `features/tagviewer/` | `TagViewerTestScreen`, `TagAggregator`, `TagJsonParser` | 标签查看页 |
| **Translation** | `features/translation/` | `SentencePieceTestScreen` | SentencePiece 翻译测试页 |
| **Update** | `features/update/` | `AppUpdateController`, `AppUpdateDialog` | OTA 自更新：启动静默检查 `GET /api/app/latest?channel=BuildConfig.BUILD_TYPE`（debug/release 双轨）→ 更新对话框 → 系统 DownloadManager 后台下载（2026-10-05 起替代 OkHttp 前台下载：`data/update/OtaDownloadManager` 包装 enqueue/status/delete/clearOldFiles，目标 `getExternalFilesDir(DIRECTORY_DOWNLOADS)/ota/polang-<versionCode>.apk`，进行中系统通知完成自隐、允许计量流量禁漫游，进程被杀由 DownloadManager 续传）→ FileProvider 安装；冷启动经 `domain/update/OtaRecoveryPolicy` 纯函数恢复（`(installedVersionCode, installedRemoteKey?, pending?, dmStatus?) → RecoveryAction`；陈旧判定 = pending.vc 严格更低或同 vc 同 key，**同 vc 异构建重发不算陈旧**、保留在途下载）；Play 渠道（installer=com.android.vending）整体禁用；同 versionCode 重发判定经 `domain/update/AppUpdateChecker`（RemoteBuild key=versionCode@updatedAt）+ `data/preferences/OtaUpdatePrefs` |
| **Debug** | `features/debug/` | `DebugScreen`, `LogOverlay`, `ScreenshotUtil` | 开发调试工具 |

> **2026-07-25 JS Engine（QuickJS 沙箱，`features/chat/js/`）**：
> - `QuickJsEngine` / `QuickJsConverter`：dokar3 quickjs-kt 1.0.5 引擎适配器（唯一生产引擎实现，QuickJS 依赖仅 `:androidApp` 引入），实现 `:shared` 引擎无关的 `JsEngine` 接口；eval 带超时（默认 5s），bridge 经 `__bridgeCall`/`__bridgeCallAsync` 绑定 + bootstrap JS 注入
> - `GalleryScriptHandlers.registerGalleryHandlers`：gallery/media/face/tag **12 个只读取数 handler 的唯一注册点**（全部 async，JS 侧必须 `await bridge.callAsync`），ChatViewModel 持久 JsRuntime 与 Debug 页 JsBridgeDemo 共用，新增/修改 handler 只改这里
> - `GalleryJs`：JS ↔ 查询模型字段转换（parseQueryFilter / toResultJsValue / toScanStatusJsValue 等），media.meta 白名单不回 uri/GPS/ocrText/embedding（回 city/aestheticScore/faceQualityScore 纯数值字段）
> - `ChartJs` + `assets/js/chart_bootstrap.js`：Chart.bar/line/pie/timeline → SVG，图卡落库为 CHART 消息，summary 回传 LLM
> - `CapabilityDispatchHandler`：`capability.dispatch` 写通路（delete_media/favorite_media/select_media/get_gallery_summary/remember_fact/forget_fact/recall_memory/remember_person_relation/forget_person_relation/query_person_relation 白名单），按 `CommandRisk` 分级，写操作经 `WriteConfirmationController`（`features/chat/`）弹确认框——缩略图预览、120s 超时按拒绝、并发确认互斥串行、脚本结束在途确认失效；落点 `ChatMediaWriteCapability`（CHAT 场景，删除走 MediaStore 授权，favorite/select 会话级无持久化；2026-11-08 +share_media——`ChatViewModel.onShareMedia` 经 `shareMediaAssets` 直拉系统分享面板，消除跨页队列陷阱并对齐 iOS 通路）、`MemoryCapability`（remember/forget_fact 落 `memory_facts`，recall_memory 只读直通）与 `PersonRelationCapability`（人物关系声明/遗忘/查询）
> - 完整规格见 `docs/03-TECHNICAL-SPECS/JS_ENGINE_TECH_SPEC.md`

### 2.2 领域层 (`domain/`)

| 子包 | 内容 | 说明 |
|------|------|------|
| `usecase/` | `AiAgentUseCase`, `GetGroupedMediaUseCase`, `OcrUseCase`, `ChatEditProcessor` | 业务用例：Agent Facade、分组、OCR、对话式图片编辑渲染与保存 |
| `repository/` | `MediaRepository`, `UserPreferencesRepository`, `UserSettingsRepository` 等接口 | 仓储抽象 |
| `dedup/` | `DedupModels`（DedupLevel/DedupGroup/DedupScanConfig）, `DedupScanner`, `DedupScanEvent`, `DedupScanController`, `KeepPolicyEngine`, `DedupTrashManager`, `DedupScanSession` | 去重 2.0 领域层：三级尺度流式扫描（dedup_hash 缓存）、保留规则引擎、系统回收站删除/恢复；`DedupScanSession`（agent-cleanup M1 2026-11-22，含 `DedupScanState`/`DedupScanProgress`）为服务化扫描唯一状态口径——会话接口纯接缝，生产实现 `service/dedup/` 双态（Manager 真执行核心 + ServiceBacked intent 控制面），VM 只观察与转发 |
| `organize/` | `OrganizeModels`（OrganizeCategory/OrganizeItem/ClassifiedItem/CategoryBoard/OrganizeBoard）, `CategoryArbiter`, `ValueGuard`, `ConfidenceGrader`, `DuplicateGrouper`, `OrganizeCategorizer`, `OrganizeThresholds`, `BlurAnalyzer`, `AppSource`, `StorageStory`, `PreAnalysisConditions`, `CleanupCandidateGroups`, `CleanupProtections`, `CleanupSuggestions`, `OrganizeHubProjections` | 整理中心 v2 领域层（2026-09-07）：六类目互斥裁定 → 价值保护 → 置信分级纯函数管线（Facade=OrganizeCategorizer），阈值集中 OrganizeThresholds；Agent 清理 M1（2026-11-22）新增三件：`AppSource`（来源 App 10 值枚举 + `SourceTier` 重要度档 + `appSourceOf` 相对路径判定纯函数）、`StorageStory`（hub 存储叙事聚合纯函数：总账/截图/过期截图/来源账 `SourceLedger`/reclaimBytes；v3 增互斥三段 `photoPartBytes`/`videoPartBytes`/`screenshotPartBytes`）、`PreAnalysisConditions`（后台预分析触发条件纯函数，三态裁决 SKIP/RUN_METADATA_ONLY/RUN_METADATA_AND_DEDUP，manual 豁免充电/亮屏守卫）；整理首页 v3（2026-11-29）新增两件：`CleanupSuggestions`（清理建议五行 + Hero 总量纯函数 `CleanupSuggestions.of(items, now, protections)`，只收冗余、只收照片，`CleanupSuggestion.displayBytes` = 预选行 bytes / 仅列出 potentialBytes）、`OrganizeHubProjections`（索引带 `indexReadinessOf` / 瓷贴清单 `organizeTilesOf` / 封面 `newestPhotoUri`·`quickTidyCoverOf` / 最近任务 `recentOrganizeTasks`（`ORGANIZE_TASK_KINDS` 含 `CLEANUP_EXECUTE`）/ 占比 `sharesOf` 投影纯函数）；AI 清理闭环 M2（2026-11-29）新增两件并改一件：`CleanupCandidateGroups`（成员级分组 `CleanupCandidateGrouper.group(items, now, protections)` → `CleanupCandidateGroup`（kind / source / `members` / `keeperUri` / `preselectedUris` / `mustKeepUris`）+ `CleanupMember`——首页清理建议行与 AI 清理方案由**同一次分组**派生）、`CleanupProtections`（保护信号：KEEP 抑制 / 已命名·「我」人物 / 去重用户保留项；`mustKeep` 任何类目不默认勾选，`isProtected` 只作用于 App 转存与过期截图），`CleanupSuggestions.of` 改为对分组求和；实现细节见 `features/gallery/AGENTS.md` §2.4 |
| `cleanup/` | `CleanupPlan`（`CleanupPlan`/`CleanupPlanGroup`/`CleanupPlanMember`/`CleanupPlanStatus` + `CleanupPlanOps` + `CleanupPlanBuilder`）, `CleanupPlanRepository`, `CleanupPlanCoordinator`, `CleanupPlanExecutor`, `CleanupProtectionSource`, `CleanupReportPublisher`, `CleanupPlanCardPublisher`, `ChatCleanupTools`（`ChatCleanupGateway`）, `CleanupToolTexts`, `DedupCoverage`（`DedupCoverage`/`DedupCoverageRules`/`DedupSignalsSource`/`CleanupDedupHook`）, `CleanupDedupRefresher` | AI 清理闭环（M2，2026-11-29）领域层：方案协议（`scopeCategory` 范围 + `approvedAt` 批准凭据）与纯操作（`toggleMember` / `setGroupSelected` / `remainingUris` / `isResumable` / `carryOverSelection`）、构建器（成员上限 `MAX_MEMBERS_PER_PLAN` = 2500）、仓库接口（`save` 只在草稿行改写明细、`approve` 单语句盖凭据、`discardDraft`、`appendExecuted`、`openPlans`）、协调器（生成 / 批准 / 放弃 / 停止 / 续跑 / `rebuild`，每范围一份草稿，`DRAFT_TTL_MS` = 30 分钟）、执行器（静默每批 50 或一次系统确认，已回收不回滚，同时只跑一个方案）、保护信号源、两张聊天卡的发布口、对话路径执行面与 LLM 文案、D5 覆盖状态 / 钩子 / 信号源 / 观察者；数据流与红线见 `features/gallery/AGENTS.md` §2.4「AI 清理闭环」 |
| `swipe/` | `SwipeModels`（SwipeReason/SwipeCandidate）, `SwipeQueueBuilder`, `SwipeKeepHistory` | 手势快速整理（F2）建队：与整理中心同管线产出（口径同源），KEEP 30 天抑制纯函数 |
| `trash/` | `TrashBackend`（接口，`TrashSessionController.kt` 内）, `TrashSessionController`, `DedupTrashBackend`, `PreviewTrashRouting`, `TrashGuidanceGate` + `SilentTrashGuidancePolicy`（一次性引导） | 回收站删除编排域（2026-09-08）：API 30+ 走系统回收站 30 天可恢复（`MediaStore.createTrashRequest`），API<30 经 `PreviewTrashRouting` 纯函数降级永久删除；静默快路径 `TrashBackend.trySilentTrash`（MANAGE_MEDIA 直写 IS_TRASHED）；`TrashBackend.canSilentTrash()`（2026-11-29，默认 false；`DedupTrashBackend` = 用户开关开 且 持 MANAGE_MEDIA）供 AI 清理执行器决定「分批静默」还是「一次系统确认」；删除现场一次性引导 `TrashGuidanceGate`（2026-10-01，静默不可用且未引导过时挂起征询，生产实现 `features/common/trash/SilentTrashGuidanceController`，弹窗挂 MainActivity 根）；去重/整理中心/滑动整理/预览上滑删除四宿主共用（引导覆盖后三者，去重走 `DedupTrashManager` 不参与）；AI 清理执行（2026-11-29）是第五个消费方：后台执行器独占一个 `TrashSessionController`（`AppContainer.cleanupConsentController`，后端关闭静默）只走系统确认一条路，界面宿主 = `features/gallery/components/TrashConsentLauncher.kt`（只拉起弹窗、不消费 partialNotice / errorEvent——结局由执行器消费并结算，RESUMED 门控） |
| `model/` | `AiAgentCommand`, `MediaAsset`, `UserPreferences`, `ChatEditRecipeBuilder` 等 | 领域数据模型；`ChatEditRecipeBuilder` 将 LLM 编辑意图转换为 `EditRecipe`（delta 相对调整带单次步进上限保护：美颜 ±10、slim_face ±5、亮度/曝光 ±15、对比度/饱和度 ±15、色温 ±500K、tint ±15；绝对值视为显式数值请求不限幅） |
| `matting/` | `MattingEngine`, `MaskPostProcessor`, `StrokeLayer`, `EdgeParams`, `IDPhotoComposer`, `BackgroundComposer` 等 | 抠图与证件照合成：融合管线不再固定 sharpen（边缘锐化已迁移参数层，`EdgeParams.DEFAULT_CONTRAST=2.5` 复现旧行为，MIN/MAX 常量供 UI 钳制）；`MaskPostProcessor` 参数层 `erode/dilate/adjustEdges`（对比度→收缩扩张→羽化，各环节默认值自然短路）；`StrokeLayer` 矢量描边层（RESTORE/ERASE、undo/redo，撤销=移除尾条重放；`snapshot` + companion `replay` 纯函数保证跨线程安全） |
| `search/` | `MediaSearchEngine`, `ExplicitFirstSearchPipeline`, `QuerySegmenter`, `QueryParser`, `SegmentedQuery`, `ExplicitFilter`, `ContentFilter` | 自然语言图片搜索：显式约束优先分段检索 + 规则/LLM/语义混合排序；Chat 场景由 `SearchIntent` 直接驱动 `MediaSearchEngine.search(filter)` |
| `tag/` | `TagGenerationScheduler`, `TagScanOrchestrator`, `OpenClGuardian`, `TagCategory` | TAG 生成编排、OpenCL 守护、类别定义；自适应 k-NN 聚类的 O(n²) 计算固定经 `Dispatchers.Default` 执行，禁止占用 Main（2026-11-30 ANR 修复） |
| `usertask/` | `UserTaskMapping`（体系状态投影扩展：fromTagScanState/fromDownloadStatus/fromDedupScanState）, `TagScanTaskAdapter`, `ModelDownloadTaskAdapter`, `DedupScanTaskAdapter`, `CleanupExecuteTaskAdapter` | 用户任务协议 M1（2026-09-26，spec `docs/superpowers/specs/2026-09-26-user-task-protocol-design.md`）：扫描/下载等 app 级长耗时操作统一生命周期（观察+控制）。**协议模型/注册表核心已上提 shared commonMain `domain/usertask/`**（UserTask+5 枚举/UserTaskMapping 纯推导/UserTaskStore+UserTaskRow 存储抽象/UserTaskRegistry 混合注册表/UserTaskAdapter 接口，包名不变经 shared api 透出，供 iOS SKIE 消费；Registry 构造改 `store=` 注入，Android 实现 = `data/local/RoomUserTaskStore` 包装 UserTaskDao）；本目录仅留平台接缝：适配器实现与体系状态投影扩展（挂 shared object，调用形态不变）。元数据落 Room `user_task` 表 + 进度走内存快照，合并流 `tasks`/`activeCount` 直供任务中心后台 Tab；统一动词（START/PAUSE/RESUME/CANCEL/RETRY）按 kind 分发适配器，全链路异常降级不穿透；引擎零侵入，经组合根 `startUserTaskAdapters()` 接缝；agent-cleanup M1（2026-11-22）+`DedupScanTaskAdapter`（kind=DEDUP_SCAN，整会话 = id 固定 `dedupscan:main` 单任务，订阅 `DedupScanService.sessionProgress`，动词经 `DedupScanControl` 接口转发 intent 控制面）；AI 清理闭环 M2（2026-11-29）+`CleanupExecuteTaskAdapter`（kind=`CLEANUP_EXECUTE`，一个方案一个任务 id `cleanup:<planId>`，订阅 `CleanupPlanExecutor.progress`：活动 → RUNNING + `progressText`「a/b」，终态 → COMPLETED / CANCELLED / FAILED（有失败数的完成附 `PARTIAL_FAILURES`，`errorDetail` = 数量），进度流为 null 时的启动对账把残留 RUNNING 行判 `PROCESS_TERMINATED`；动词 CANCEL / RETRY 经 `CleanupExecuteControl` 转给 `cleanupPlanCoordinator.control`，PAUSE / RESUME 忽略；`destination = CLEANUP_PLAN`，任务卡点击经 `CleanupExecuteTaskAdapter.planIdOf(task.id)` 进方案页——`TaskCenterScreen.onOpenUserTaskDestination` 因此改收整个 `UserTask`） |
| `aesthetic/` | `NimaScorer`, `EdiffiqaScorer`, `CoverSelector`, `FaceAligner`, `AestheticScoreWorker` | 美学打分（NIMA + eDifFIQA）：NNAPI 推理、会话跨调用复用、人脸对齐与质量分；非会话制附属打分器（`runUntilDone` 循环排空 + `progress` StateFlow 上报），触发=扫描完成后自动补分 + 打标页手动（Service `ACTION_SCORE_AESTHETIC[_FULL]`），与扫描会话互斥（复用 RetinaFace 无同步保护）；待人脸画质分口径 gate 在 `hasFace=1` |
| `backup/` | `TagDataBackup`（model/）, `TagDataBackupRepository`, `BackupTagDataUseCase`, `RestoreTagDataUseCase` | 标签数据备份/恢复（备份模型 v5：标签、人脸聚类、人物关系、记忆事实、编辑配方等本地数据导出导入；v5 增补 mediaTagMetadata 三列 `blurScore`/`exposureScore`/`lastViewedAt`（整理中心 v2 信号），恢复侧 `MediaDao.updateTagMetadataFromBackup` 走 COALESCE——旧备份缺字段（null）不冲掉本机已算值，lastViewedAt 为保护信号不可再生） |
| `person/` | `RelationPredicate`（shared commonMain）, `KinshipLexicon`, `PersonQueryResolver`, `RelationSnapshotRestorer` | 人物关系图谱（两层模型）：谓词封闭枚举（粗谓词机器逻辑，性别/长幼细分 + 中/英/日标签）+ `customLabel` 自定义称呼（用户语言，展示/查询优先）；称谓词表（声明归一具体谓词 + 谓词族查询扩展）；查询串→personId 解析器；重聚快照恢复纯函数。**2026-11-07 分层止血试点**：`PersonRepository` 实现已迁回 `data/repository/`（架构健康审计 P1；签名暂透出 Room Entity，领域模型+接口抽象收口随后续批次） |
| `memory/` | `MemoryRepository` | 通用事实记忆仓库（"帮我记住…"收口，remember/update/forget/唯一匹配删/observeAll） |
| `preview/` | `BeautyPreviewProvider` | 美颜预览提供者接口 |

> **2026-09-08 相册删除链路**：① 预览页（MediaPager）全局上滑删除手势——纯判定逻辑收口 `features/gallery/components/SwipeUpDeleteGesture.kt`（竖直位移主导 + 页高 18% 阈值），默认移入回收站，API<30 降级永久删除；② 「删除不再询问」MANAGE_MEDIA 静默删除开关（删除不再弹系统授权框，`UserSettingsRepository.mediaManageSilentTrashFlow`，默认 false），开启且持权时直写 IS_TRASHED 静默回收。实现细节见 `features/gallery/AGENTS.md`。

### 2.3 数据层 (`data/`)

| 子包 | 内容 | 说明 |
|------|------|------|
| `local/` | `AppDatabase`（Room v30）、`MediaDao`、`ChatMessageDao`、`ChatSessionDao`、`PersonRelationDao`、`MemoryFactDao`、`CleanupPlanDao`、`RoomUserTaskStore`（UserTaskDao → shared UserTaskStore 适配，entity↔UserTaskRow 映射）、`cleanup/`（`CleanupPlanCodec`、`RoomCleanupPlanRepository`、`DataCleanupProtectionSource`、`DataDedupSignalsSource`、`ChatCleanupReportPublisher`、`ChatCleanupPlanCardPublisher`） | Room 数据库 + DAO；v13 新增 `person_relations`（人物关系边，FK→persons CASCADE）与 `memory_facts`（事实记忆），`persons` 加 `is_self` 列；v14 `person_relations` 加 `customLabel` 列（自定义称呼，可空，MIGRATION_13_14）；v15 新增 `chat_image_cache` 表（chat 编辑/优化结果图私有缓存登记，MIGRATION_14_15）；v16 `tag_scan_tasks.pass` 旧值 `QWEN_TAGGING` 改写为 `IMAGE_TAGGING`（枚举重命名，MIGRATION_15_16）；v17 `media_assets` 加 `city` 列（逆地理编码城市，MIGRATION_16_17）；v18 `media_assets` 加 `faceFocusY` 列（人脸纵向聚焦点，MIGRATION_17_18）；v19 `media_assets` 加 `aestheticScore`/`faceQualityScore` 列（美学/人脸质量分，MIGRATION_18_19）；v20 新增 `optimize_feedback` 表（AI 优化抽卡反馈，MIGRATION_19_20）；v21 新增 `dedup_hash` 表（去重 2.0 MD5/pHash 缓存，MIGRATION_20_21）；v22 `media_assets` 加 `blurScore`/`exposureScore`/`lastViewedAt` 列（整理中心 v2 信号，MIGRATION_21_22）；v23 `media_assets` 加 `uri` 非唯一索引（MIGRATION_22_23）；v24 新增 `user_task` 表（用户任务注册表身份行，MIGRATION_23_24）；v25/v26 纯 DDL（chat 表 partsJson/role 列，回填逻辑已随 v28 删除）；v27 parts-first 中间态（不入生产）；v28 聊天表 DROP+重建重置（chat_sessions/chat_messages 清库，partsJson 权威非空 + type/content/metadata 派生投影 `projectChatRow`，写路径 `insertPartsMessage`/`replacePartsMessage`；LegacyChatTypeMigration/MessagePartsConverter 全删，备份 v6 走 `BackupChatRestoreMapper` 粗映射；详见 ADR-016 D1 + spec 2026-11-08-chat-value-domain-ideal）；**v29 `media_assets` 加 `relativePath`/`sizeBytes` 列**（MediaStore 元数据持久化，Agent 清理 M1 数据基础：新行随 `MediaRepositoryImpl` 同步插入带列，存量行由 `PoLangApplication` 启动触发 `MediaMetadataBackfiller` 回填——三函数注入、只补 `content://media/` null 行、每批单事务批量写 `updateMediaMetaBatch`，organize 合并 path/size 改 Room 列优先、MediaStore meta 兜底，MIGRATION_28_29）；**v30 新增 `cleanup_plan` 表**（AI 清理闭环 M2，2026-11-29：列 `id` / `createdAt` / `updatedAt` / `status` / `payloadJson`（分组 / 成员 / 勾选集 / `scopeCategory` 整体 `org.json` 手工编解码，`CleanupPlanCodec`，无 TypeConverter 先例延续）/ `executedJson`（已回收 uri，执行期逐批追加）/ `approvedAt`（**批准凭据**：`approve` 单语句盖上、状态退回或离开 DRAFT 时 DAO 一并清 NULL）/ `completedAt`；只建表不动存量行，MIGRATION_29_30；`save` 只在行仍是 DRAFT 时改写明细——保存草稿绝不覆盖执行态；不进 Tag 备份，与 `user_task` 同例；`Migration2930Test` 钉迁移） |
| `remote/openai/` | OpenAI API 客户端（Retrofit） | 远程 LLM 网络层 |
| `remote/anthropic/` | Anthropic/Claude API 客户端（Retrofit） | 备用远程 LLM |
| `remote/picme/` | picme-server 客户端族（`TelemetryClient`/`IssueReportClient`/`CloudAgentClient` 等） | 自建后端网络层；`TelemetryClient`（2026-11-22）：`POST /telemetry` 批量上报，X-Device-Id/X-Platform/X-App-Channel 头，`TelemetrySender` 接口隔离便于 mock |
| `download/` | `LlmModelDownloadManager`、`ModelDownloadForegroundService` | LLM 模型下载管理 + 前台服务；下载终态遥测埋点（completed/failed(分 integrity/http/timeout/io/unknown)/cancelled，含 `source` 字段 modelscope/hf-mirror，经 companion `telemetryReporter` 挂点——本类非单例，SettingsScreen 会另建实例；全部必备模型就位时一次性上报 `models_ready`，2026-11-22）；必备清单语言条件化（2026-11-22）：`ModelConfig.requiredModelIds(needsChineseLabels)`，非中文用户免除 opus-mt-en-zh（423MB），`needsChineseLabels` provider 由 AppContainer 注入（应用语言∨系统语言为中文） |
| `telemetry/` | `TelemetryReporter`、`TelemetryEventBuffer`、`ScanTelemetryCollector` | 转化漏斗遥测（2026-11-22）：装机→模型下载→必备模型就绪→扫描启动→扫描完成；公共字段（region/networkType/tz/appVersion/channel/platform）由 reporter 统一注入，**deviceId 不进 payload、只走 X-Device-Id 请求头**（服务端落独立列）；发送失败 JSONL 落盘缓冲（filesDir/telemetry/pending_events.jsonl，上限 200 丢最旧），启动时 `PoLangApplication.onCreate` flush 回收——防失败事件丢失致统计偏差；`ScanTelemetryCollector` 旁路订阅 `TagGenerationService.sessionProgress` 检测会话边界（引擎零侵入），经 `startUserTaskAdapters()` 接缝启动 |
| `repository/` | 仓储接口的 Room/DataStore/Network 实现；`PersonRepository`（人物命名/"我"标记/关系图谱收口，2026-11-07 自 `domain/person/` 迁回——分层止血试点） | 数据源实现 |
| `preferences/` | DataStore Preferences | 用户偏好持久化 |

### 2.4 基础设施 (`core/`、`di/`、`service/`)

| 子包 | 内容 | 说明 |
|------|------|------|
| `di/` | `AppContainer`、`AppContainerImpl` | 手动 DI（无 Hilt/Dagger）；AI 清理闭环 M2（2026-11-29）新增 `by lazy` 成员 `cleanupPlanRepository` / `cleanupSilentBackend`（带用户静默开关的 `DedupTrashBackend`）/ `cleanupConsentController`（后端关闭静默的 `TrashSessionController`）/ `cleanupPlanExecutor`（`onTrashed` = `repository.removeTrashedFromLocalCache`、`onCompleted` = 战报回联）/ `cleanupPlanCoordinator`（`dedupHook` 延迟解析成 `CleanupDedupHook { cleanupDedupRefresher.ensureAnalysis() }`——与 `cleanupDedupRefresher` 互相引用，直接传会在同一 lazy 初始化里递归成环）/ `cleanupReportPublisher` / `cleanupPlanCardPublisher` / `cleanupProtectionSource` / `cleanupDedupRefresher` / `chatCleanupTools`（`ChatCleanupGateway`）/ `chatCleanupCapability` / `dedupUserKeptUris`（`MutableStateFlow<Set<String>>` 去重保留项镜像）、`createCleanupPlanViewModelFactory(planId)` + `CleanupPlanViewModelFactory`；`createDedupViewModelFactory` 增传 `protectionSource` 与 `userKeptUrisSink`；`startUserTaskAdapters()` 注册 `CleanupExecuteTaskAdapter` |
| `core/common/` | `Logger`、`PerceptualHash` | 共享工具（`PerceptualHash` 为 MD5/pHash 纯算法，供去重 2.0 `DedupScanner` 复用） |
| `core/designsystem/` | `Color`、`Theme`、`Typography`、`DesignTokens`、`AppShapes`、`Spacing`、`components/`（`AppSlider` 等） | Compose 设计系统 |
| `core/image/` | `CoilConfig`、`GpuBeautyProcessor`、`ImageProcessor` | 图片加载与处理 |
| `service/chat/` | `FloatingChatBubbleService` | 悬浮聊天气泡 |
| `service/dedup/` | `DedupScanService`（dataSync FGS）+ `DedupScanSessionManager` + `ServiceBackedDedupScanSession` | 去重扫描会话服务化（agent-cleanup M1 2026-11-22）：FGS（通知 10044/渠道 `picme_dedup_scan` + PARTIAL_WAKE_LOCK）持执行核心 Manager（取数→`DedupScanner` 流式扫描→`DedupScanProgress` 映射，纯 Kotlin 可 JVM 单测）；VM 经 intent 控制面 `ServiceBackedDedupScanSession` 驱动并观察 companion `sessionProgress` 进程级单例；实现细节见 `features/gallery/AGENTS.md` §2.4 |
| `service/organize/` | `PreAnalysisScheduler` + `PreAnalysisReceiver` | 后台预分析调度（agent-cleanup M1 2026-11-22）：插电（`ACTION_POWER_CONNECTED`）与每日 03:00 闲时闹钟两触发 → `PreAnalysisScheduler.runNow(trigger)`（hub「立即分析」= `TRIGGER_MANUAL`，豁免充电/亮屏守卫；AI 清理闭环 M2 D5（2026-11-29）新增 `TRIGGER_CLEANUP_PLAN` = `cleanup_plan`——生成 / 复用方案草稿前去重结果缺失或 ≥ 24 h 过旧且没在跑时由 `CleanupDedupRefresher.ensureAnalysis` 经 `runNowAsync` 触发，同属用户在场的手动入口、同样豁免充电 / 亮屏守卫，只保留 TAG 扫描互斥与去重会话互斥；方案本身不等分析即时出）；条件采集交 `domain/organize/PreAnalysisConditions` 纯函数裁决（SKIP / RUN_METADATA_ONLY / RUN_METADATA_AND_DEDUP，TAG 扫描互斥恒守卫），执行链 = `MediaMetadataBackfiller` 元数据回填 → 按需触发 `DedupScanService` 去重扫描；实际执行后经 `UserSettingsRepository.updateOrganizePreAnalysisRanAt` 落 DataStore；Receiver 不持 goAsync（回填幂等增量可续，fire-and-forget），闹钟触发后重排次日维持日节奏 |
| `service/accessibility/` | `PoLangAccessibilityService` | Agent 自动化辅助服务 |

---

> **OpenUI v15（2026-11-29，在途）**：Android OpenUI token 改读 codegen `core.designsystem.OpenUiCardTokens`，平台文件仅做语义映射；`OpenUiDispatchCoverageTest` 直接消费 shared `elementShapeNames`。主要图表新增数据驱动 contentDescription，EditableTable 从 `$name` 恢复编辑值，Button 无 action 禁用，DISPLAY 字阶与 shared 枚举对齐。
>
> **OpenUI v16（2026-11-30，「克制的深色」风格模板）**：`Theme.kt` 新增 `LocalSurfaceHighColor` / `ColorScheme.surfaceHigh`（非 M3 槽，S3 胶囊档）；`OpenUiCardTokens.kt` 字阶七级（HEADLINE SemiBold、`microStyle` 11、`bannerTitleStyle` 20）+ 主色优先色板 + 图表标题统一入口 `OpenUiChartHeading`（`LocalOpenUiChartCompact`：ChartGrid 内降 MICRO）；渲染器皮肤：Button secondary = S2 + hairline / 圆角 8、Tabs 选中块 S3 提亮不用 primary、Divider 1dp outlineVariant、单系列柱未选中 0.30 / 绘图区 84、轴标签图例 MICRO、StatRow 标签 MICRO、Tag soft 底 10/6（tone 实心退役）、Progress 4dp S3 轨道、Callout 内边距 14/12 + 正文 Caption 12 次级色、CardHeader 标题 HEADLINE 17 + 动作位 primary + chevron、ListItem / FollowupBar / 输入框 S2 + hairline、Banner 标题 20 SemiBold。卡内 CAPTION 不再升档（只换次级色），卡内 Markdown = BODY。Ardot 快照 OpenUILayouts 页 13 帧已刷新进 `docs/08-UI-SPECS/screens/refs/ardot/`。

## 3. 模块集成 (Module Integration)

### 3.1 依赖关系

```
:androidApp
 ├── :shared                ← Agent 编排层 KMP 模块（commonMain 引擎无关层 + androidMain 平台实现；Agent 框架为 Koog 外部依赖）
 ├── :engines:beauty-api    ← 美颜 API 契约
 ├── :engines:beauty-engine ← 美颜引擎实现
 └── :engines:sentencepiece ← SentencePiece tokenizer
（:engines:agent-native 经 :shared androidMain 传递；:engines:mnn-core 由 androidApp 直接依赖 —— build.gradle.kts `implementation(project(":engines:mnn-core"))`）
```

### 3.1.1 Agent 组合根（Phase 4 KMP 抽取新增）

`agent/AndroidAgentComposition.kt` 是所有 Agent 平台实现的**唯一直构点**：`Application.onCreate` 调 `initialize(context)`，构建 DataStore 存储（`KoogMessageMemoryStore`/`MemoryManager`）、端侧 VLM 引擎（`LocalLlmEngine`）、chat/相机工具集（`asToolsByClass()` 反射展开为 ToolDescriptor 清单 + ToolRegistry 同源派生，保 prompt 与工具零漂移）、飞书 RPA 工具集（`RemoteControlToolService` 懒构建，取 WindowManager），经 `AgentOrchestrator.initialize(AgentDependencies)` 一次性注入。commonMain 侧 `AgentOrchestrator` 只暴露无参 `getInstance()`。

端侧 skill 执行器（2026-11-08）：`PoLangApplication.onCreate` 构建 shared `SkillRepository`（`SkillClient` 拉 `GET /v1/skills[/{name}]` + `FileSkillCacheStore` 落 filesDir/skill_cache，两者均不入 AppContainer，同 WebSearchClient 先例）经 `initialize(context, skillRepository)` 注入组合根；`LoadSkillCapability` 在 `initializeCapabilities` 末尾注册，`load_skill` 工具描述/清单段/error 前缀收口 shared `AgentSkillContract`（端云 LLM 可见面 SSOT）。

### 3.1.2 Agent 平台组件迁入（Phase 4 Task 13，自 runtime-core）

`agent/core/` 子树承载依赖 Android 平台、无法进 shared commonMain 的 Agent 组件：

| 路径 | 内容 |
|------|------|
| `agent/core/inference/remote/tool/` | `RemoteControlToolService`（飞书 RPA @Tool 集，23 个 @Tool 工具方法（16 个 suspend），实现 JVM-only `reflect.ToolSet`，由组合根懒构建 ToolRegistry） |
| `agent/core/tool/perception/` | `ViewHierarchyExtractor`（WindowManager 视图层级抽取） |
| `agent/core/tool/accessibility/` | `AccessibilityServiceHolder` / `AccessibilityActionPerformer` / `AccessibilityNodeDumper`（无障碍服务桥） |

配套守卫：`androidApp/src/test/.../RemoteInferenceNoMediaUploadGuardTest`（ADR-008 隐私红线防回归，扫描本模块 `inference/remote/` 源码不出现媒体上传符号，token 列表与 shared 侧副本一致）。

### 3.2 关键集成点

| 集成场景 | 入口类 | 说明 |
|----------|--------|------|
| Agent 交互 | `AiAgentUseCase` → `AgentOrchestrator` | Facade 模式，委托给 :shared 的 `AgentOrchestrator` |
| 美颜预览 | `BeautyPreviewProvider` → `BeautyPreviewEngine` | 通过 beauty-api 接口调用 |
| 人脸检测 | `FaceDetector`（beauty-api 接口） | MediaPipe/MNN 双引擎 |
| 远程推理 | `KoogReActAgent`（:shared） | OpenAI Chat Completions / Anthropic Messages 双协议（`RemoteProtocol` 分流）+ tool_calls |
| TAG 生成 | `TagGenerationService` → `TagScanOrchestrator` | 3-Pass 混合管道（FACE_DETECTION/DBSCAN/IMAGE_TAGGING，另有 legacy `MOBILE_CLIP_ENCODING`），OpenCL 超时自动降级 CPU；人脸对齐采用方案 B（2D106 关键点替换 RetinaFace 5 点），ROI/2D106/ArcFace R100 均优先走 MNN OpenCL GPU；ETA 按 Pass 独立统计、取中位数并设冷启动默认值 |
| 自然语言搜索 | `GallerySearchBar` → `MediaSearchEngine`<br>`ChatViewModel` → `ChatSearchCapability` → `MediaSearchEngine` | **Gallery 入口**：Layer 0.5 QuerySegmenter → Layer 1 QueryParser → Layer 2 显式召回 → Layer 2.5 MobileCLIP 语义 → Layer 3 融合排序。<br>**Chat 入口**：远程 LLM 输出 `AgentCommand.SearchMedia(query, intent)`，`ChatViewModel` 将 `SearchIntent` 转为 `StructuredFilter` 后直接调用 `MediaSearchEngine.search(filter)`；多轮细化走 `RefineMediaSearch` 并在上一轮结果集内过滤。回执 = `SearchOutcome.toTextReply` 计数 + 前 24 个媒体 id（`MAX_OBSERVATION_IDS`，2026-11-14 id 下发兑现工具描述契约——此前纯计数致 LLM 无 id 出占位框架）。`QueryParser` 新增近半年/近 N 个月规则作为兜底。 |
| JS 沙箱脚本 | `ChatRunScriptCapability` → `ChatViewModel.onRunScript/onDrawChart/onRenderHtml` → `JsRuntime`（QuickJS） | LLM tool_call（run_gallery_script/draw_chart/render_html）经 CapabilityRegistry（CHAT 场景）落入持久 JsRuntime；`jsEvalMutex` 串行 eval，超时 5s（含 capability.dispatch 写脚本放宽至 180s）；写操作经 CommandRisk 分级 + 用户确认 → `ChatMediaWriteCapability`；render_html 产物（携 display 形态声明）经 `HtmlCardSanitizer` 清洗后落库 HTML_CARD 消息，由 `HtmlCard` WebView 双形态渲染（inline 完全撑开 / fullpage 固定高预览 + `HtmlFullpageViewer` 全屏查看器，分流判定 `HtmlCardDisplay` 纯函数，终判持久化消息 metadata；零桥接不变；远程资源放行，a 外链点击经 `HtmlLinkPreviewOverlay` 全屏落地页打开；HTML 卡内引用相册本地媒体走 `media://{id}` 契约 → `LocalMediaWebViewAssets` 白名单域注入，2026-09-27，详见 JS_ENGINE_TECH_SPEC.md §7.1；media:// 缩略图点击进原生横滑预览（宿主注入 JS → `polang-media-view://{id}` 导航拦截 → `onOpenMedia`，零桥接不变，2026-11-15）；卡内 `<meta name="polang-lib" content="echarts">` 声明预制 JS 库 → `LocalWebViewLibs` 渲染期白名单域注入（ECharts 5.6.0 预制 `assets/polang-lib/`，2026-11-08，契约见 CHAT_CARD_CATALOG.md §4.2）；`run_gallery_script` observation 经 `CloudAgentToolContract.truncate` 封顶 32K 字符（与云端同口径，2026-12-02：handler 层各有上限但脚本 return 的最终值不设防，整库 id 数组一条就能塞几万 token 进上下文并在保护区重复计费） |
| Chat 对话式图片编辑 | `ImageEditCapability` → `ChatEditProcessor` | 复用 PhotoEditor 的 Recipe → Bitmap 渲染链路；`ChatEditStateHolder` 维护会话级 Recipe 支持多轮 delta；`AGENT_EDIT_RESULT` 消息 inline 展示结果图与说明 |
| 人物关系图谱 | 编辑人物对话框（GalleryScreen 人物分组标题点击，内嵌 `PersonRelationPicker`）/ 聊天 `remember_person_relation` → `PersonRelationCapability` → `PersonRepository` → `person_relations` | 「X 是我 Y」双通路声明（对话框 RENAME_DIALOG / 聊天 CHAT_DECLARATION），声明幂等覆盖即纠错（customLabel 同步覆盖）。**两层关系模型**：粗谓词（机器逻辑，封闭枚举：SPOUSE/PARTNER/SON/DAUGHTER/CHILD/FATHER/MOTHER/PARENT/ELDER_BROTHER/ELDER_SISTER/YOUNGER_BROTHER/YOUNGER_SISTER/SIBLING/GRANDFATHER/GRANDMOTHER/GRANDPARENT/GRANDCHILD/OTHER_FAMILY/FRIEND/CLASSMATE/COLLEAGUE/OTHER，CHILD/PARENT/SIBLING/GRANDPARENT 为"未指定桶"）+ `customLabel` 自定义称呼（用户语言，展示与查询解析优先于谓词）。"这是我"标记存 `persons.is_self`（全局唯一）；编辑入口共用 `features/common/PersonRelationPicker`（家庭/社会分组 chips + 自定义输入框 + 不设置）；「AI 记忆」页关系可编辑（`updateRelation` 保留 source、刷新 updatedAt）。Pass 2 全量重聚经 `NamedPersonSnapshot` + `RelationSnapshotRestorer` 按名字/isSelf 恢复关系（含 customLabel）。**附修复**：全量重聚 `clearAllPersons` 后复用分支原仅 `updatePersonStats`（对已删行为 no-op，命名/is_self 实际丢失），已改为按原 personId 显式 `insertPerson` 重建人物行，使命名保留真正生效。**附修复 2（2026-09-29）**：聚类维护（`FaceClusterEngine.runClusterMaintenance`）原以维护开始时的一次性快照判定命名保护，凝聚循环数秒窗口内用户命名会被按匿名合并/解散——person 行被删、人物页分组当场消失（照片被吸收进其他簇未丢失）；现 `mergeClusters`/`dissolveSinks` 在删除提交前以 DB 现值重读复查（复用 `decideSmallClusterMerge` 规则：双方命名跳过、命名/self 方存活），判定与过期快照不一致即放弃本次合并/解散，`mergeSmallClusters` 被否决后刷新本地快照继续（`FaceClusterEngineTest` 覆盖） |
| 多人物共现搜索 | `MediaSearchEngine.collectPersonMediaIds` → `PersonQueryResolver` → `PersonDao.getMediaByPersonsCooccurrence` | 原始 query 按优先级解析人物：① 自定义称呼精确匹配（query contains customLabel，"二儿子""发小"精确命中单簇）→ ② 已命名人物 contains（**self 人物除外**——"我"作物主代词时若被当人名命中会凑出假共现查询致 0 结果，2026-11-07 真机实证；self 只经 ④⑤ 计入）→ ③ 亲属称谓（`KinshipLexicon`，已被命中 customLabel 包含的称谓抑制；长短称谓去重如"爸爸"抑制"爸"）→ ④ 合拍 Pattern 的"我"（"我和X"已有其他人物命中时计入共现）→ ⑤ 单人物主格「我」（2026-11-23，"我的自拍"混入别人照片修复）：①~③ 零命中时，query 含物主/自称 Pattern（"我的""我自己""本人"、英文 `\bmy\b`）或整句即自称（"我"/"自己"/me/myself，chat person 槽位透传形态）→ 计入本人；已命中其他人物时跳过（"我的儿子的照片"只查儿子不升级共现）。称谓查询按谓词族扩展：具体称谓含同族未指定桶（女儿→{DAUGHTER, CHILD}），泛化称谓含整族（孩子→{SON, DAUGHTER, CHILD}）。≥2 personId 走共现查询（同框合照），恰好 1 个走单人物查询，0 个回落原人名 LIKE 兜底；chat 与 Gallery 搜索路径自动获得 |
| 事实记忆 | 聊天 `remember_fact`/`recall_memory`/`forget_fact` / JS `capability.dispatch` → `MemoryCapability` → `MemoryRepository` → `memory_facts`；设置页「AI 记忆」（`MemoryFactsScreen`：人物关系区查看/编辑/删除 + 事实区查看/编辑/删除/清空） | LIKE 召回（v1 无 FTS）；遗忘按 factId 或唯一匹配（多候选不删）；JS 写操作走确认门控，chat 直调不弹窗 |
| 工具执行指标（tool_call_log） | `CommandExecutor`（:shared）→ `CommandExecutionRecorder` → `RoomToolCallRecorder` → `polang_llm_log.db` | Capability 业务失败以 `Result.success(AgentAction.Error)` 返回（如引导性错误），记账按 action 语义：`AgentAction.Error` 记 `success=0` + errorCode/errorMessage，其余 action 记 `success=1`；只记纯指标（capability/method/耗时/结果），不含命令参数（隐私红线） |
| 意图路由审计（routing_audit_log） | `IntentRouter`（:shared `agent/core/intent/`）→ `RoutingAuditRecorder` → `RoomRoutingAuditRecorder` → `polang_llm_log.db` | 每回合路由判定（门控/pattern/LLM/降级）落一条：path/deliverable/confidence/latency/degradeReason，**不含用户 query 原文**（隐私红线）；路由器 LLM 调用落 `llm_call_log`（source=`chat-intent-router`）。spec《意图路由契约与意图路由器》§3.7 + ADR-015 |
| 用户问题上报（report-issue） | 设置页「其他」分组「上报问题」行（`features/settings/ReportIssueEntry.kt`，自包含条目）→ `IssueReportClient`（`data/remote/picme/`）→ `POST /v1/report-issue` | 用户问题描述经服务端脱敏后自动在 `littleseven/polang` 创建 GitHub issue；管理后台「问题诊断」页（`/admin/diagnosis`）承载上报列表；2026-09-26 入口自 Chat 顶部栏迁入设置页 |
| 工程师任务卡（TASK_CARD） | `sendClaudeMessage` 提交即插卡 → `EngineerTaskReducer`（SSE 事件→五态迁移 + 审批回填幂等，`features/chat/engineer/`）→ `EngineerTaskCard`（`features/chat/components/`，审批唯一入口；会话含卡时气泡 legacy 继续/交付按钮经 `suppressClaudeActions` 抑制） | 状态存 Room metadata `engineer_task`（REPLACE upsert + `engineerTaskPersistMutex` 串行化 + loadMessages 合并回填 live 优先）；交付 sid 消费端校验 12-hex pattern 回落 VM 级 claudeSid；`/task` DEBUG 冒烟入口注入五态样本（`EngineerTaskSmokeSamples`）；渲染 = L1 模板 HTML（shared `EngineerTaskHtml`）+ 卡内原生动作区两分区（2026-09-27 Muse 改版：running 整宽胶囊[停止] / approval radio 选项列表 / deliver [暂不\|推送交付]双胶囊 / failed [重试]主胶囊，`EngineerTaskActionZone`）；错误信息一等展示（2026-09-26）：`EngineerTaskErrorBlock`（错误色容器+图标+6 行）覆盖 FAILED/AWAITING_DELIVER/已裁决 COMPLETED 三态（errorSummary 存在即展示），AWAITING_CONTINUE 补 `truncatedReason` 行，meta 行补 `deliverBranch`（⎇ 前缀）；任务中心列表项复用同款区块（maxLines=3）；spec `docs/superpowers/specs/2026-09-25-engineer-task-card-design.md` |
| 内置浏览器直播卡（tool_browser，browser-vnc M1/M2 2026-10；**2026-12-02 执行面改手机内置 WebView 引擎**，云端链路整删） | `ChatToolService` browser_* 七 @Tool（:shared）→ `BrowserSessionCapability`（:shared `agent/core/capability/`，BrowserTransport 注入 `InAppBrowserTransport`（`core/browser/`）→ `WebViewBrowserEngine`：进程内单会话 WebView（density=160 上下文 + 1280×720 固定视口 = 帧/页面坐标 1:1，桌面 UA，挂 Activity content 最底层被 UI 遮盖且保持 VISIBLE 以持续渲染，不可聚焦不弹 IME，`LAYER_TYPE_SOFTWARE`）；动作全在本机——loadUrl / 固定 JS 片段定位（index>targetText>selector，不接任意 JS）/ 合成 MotionEvent / `execCommand insertText` / `dispatchKeyEvent`；帧 = 观看期间定时泵（~4fps）`View.draw` 软件绘制 → JPEG，经 `BrowserFrameStream` 推给控制器；弹窗拦截、对话框自动 dismiss；CookieManager 持久化登录态；空闲 120s/硬上限 10min 销毁） | 响应双载荷：文本摘要回灌 LLM、帧只走 `BrowserSessionDelegate` UI 通道（token 保护，帧永不进上下文）；直播卡 = 占位 part（`TurnPartsReducer` browser_open 类型化占位）→ `_browserLiveSessions` + `BrowserLiveOverlay` 原位覆写 → close/超时定格落 `tool_browser` 行；watch 轮询 1s 仅 running 态（M1）；M2（2026-10-09）WS 推流通道 + 全屏接管：帧 binary 推送（screencast），坐标动作 clickAt/typeText/scroll/drag 经 `sendBrowserAction`（`BrowserLiveSessionController` → `InAppBrowserTransport.rawAction` → 引擎合成触摸/scrollBy），帧流 `BrowserFrameStream`（引擎自身实现，替代旧 WS 客户端），引擎取帧回退留作轮询；watch 挂点 2026-10-10 自 INLINE 卡移至全屏接管页（INLINE 卡只吃动作级截图）；M2.5（2026-10-11）接管页三段布局重构：左上返回+状态胶囊+暂停/继续+模式切换顶栏，暂停=停流不停会话（onPausedChanged 协调 unwatch/re-watch），IME 附件行特殊键（action `key`：Enter/Tab/Escape），退出 running 会话 toast 提示；超时层叠 25s=25s（registry 内层=dispatch 外层同源常量，>bridge nav 15s、<网关 30s）；降级不变式：一切失败 → 结构化降级文本交 LLM 纯文本回答，不白屏不穿透 ReAct 链；spec `docs/superpowers/specs/2026-12-02-in-app-browser-design.md` |
| 云端 Agent 工具桥（ADR-018 M2） | `CloudAgentClient`（`data/remote/picme/`）→ picme-server `/agent/**`；tool_request 帧 → `DeviceToolExecutor`（`core/agenttools/`，四 handler 强制显式注入——2026-11-08 +`run_gallery_script` → `CloudAgentScriptTools` 无头 JS 沙盒聚合（registerGalleryHandlers 只读 handler 同源 chat 链路，写通路/Chart bootstrap 不注册）；2026-11-07 分层 runtime M2 起参数读取目录化——参数名/键序/兼容缺省（mediaType "photo"；display 缺省已随 2026-11-08 横滑图集卡退役从目录物理删除）自 shared `CloudAgentToolCatalog` paramNames/defaultFor 读取，无魔数字符串）→ `CloudAgentGalleryTools`（`core/agenttools/`，无头直执 mediaSearchEngine/getGallerySummaryUseCase，自带 refine 基数单槽位；search/refine 回执为 TextReply 纯计数文本，2026-11-08 横滑图集卡退役后不再透出媒体卡；2026-11-13 起 get_gallery_summary 回执尾部注册全库媒体 local://scan 句柄——placeholder 假句柄事故修复，摘要→月度分布卡有合法绑定源） | SSE 下行 + POST 上行双通道；BYOK key 仅随 postMessage 头透传零留存；授权开关 DataStore `cloud_agent_byok_consent` 默认关；**不走 ChatToolService/场景注册表**（chat Delegate 仅 ChatScreen 存活期绑定 + 云端页非 CHAT 场景，dispatch 会被入队永不执行——2026-10-17 真机遛狗根因），对齐 iOS IosCloudAgentToolBridge 绕过路线；意图组装同源 shared `GallerySearchIntents` + `ChatGallerySearch.structuredFilterOf`；~~图集卡透出与 display 意图门控~~（2026-10-21/24 引入，**2026-11-08 横滑图集卡退役已整体删除**：`mediaResultsListener` 端侧回调/`insertMediaResultsMessage` 落 Room/`MediaResultsCarousel` 复用/`display="true"` 门控全下线，图集展示走技能出卡，详见 CHAT_CARD_CATALOG.md §4.4 墓碑）；出端结果统一过 shared `CloudToolProjectionGate` 投影闸（混合架构 M1，2026-10-21）——命中媒体引用/全量路径禁出模式即 fail-closed 回 `error: projection_blocked:<tool>`，原内容不出端；search_media 空 query 语义（2026-10-24 修复）：query 留空且无结构化参数 = 全相册（走 `allPhotos` 专用通道，不再返回 0 张；服务端工具描述同口径写明「query 留空=全相册所有照片」）；H5 卡渲染（render_html，2026-10-22）：`CloudTurnEvent.HtmlCard` 事件上屏——调试页插 Role.HTML_CARD 内存消息复用主聊天 `HtmlCard` 组件 + `HtmlCardSanitizer` 清洗（Rejected 降级纯文本），主聊天云端回合复用 `emitHtmlCardMessage` 落 Room（tool_html，与端侧 render_html 同卡族）；debug 免登录（2026-10-22）：CloudAgentChatViewModel DEBUG 构建放宽 not_logged_in 闸（空 token 继续，服务端 DEBUG_QUOTA_BYPASS 三条件合成访客身份兜底），CloudAgentClient 补发 X-Device-Id 头（deviceIdProvider 注入，WebSearchClient 先例），release 维持登录闸；会话卫生（2026-11-07）：主聊天 `deleteSession`/`clearChat` 同步 `finishCloudSession` 通知服务端 close（清空 = 语境重置，下回合懒建新会话），调试页 `onCleared` 独立协程终结——防服务端 agent_session running 僵尸堆积；进程重启后云端 sessionId 随内存缓存丢失，遗留会话由服务端 stalled 语义兜底 |
| 任务中心（US-12~16，2026-09-26 提前落地） | Chat 顶栏任务图标（`activeEngineerTaskCount` 角标）/ 任务卡「查看全部」→ `task_center` 路由 → `TaskCenterScreen`（双 Tab「工程师任务 \| 后台任务」，Tab 标题带活跃计数徽标分解顶栏角标总数；进行中/历史分区 + 审批动作）→ 点击项经 Activity 级 `chatTaskAnchor` 回 chat 锚定 | 数据源 = `ChatMessageDao.getTaskCardMessages()`（跨会话 `type='task_card'` 查询，TEXT 列零迁移）+ `ChatSessionDao.getAllSessions()` join 会话标题；分区纯逻辑 `TaskCenterPartition`（JVM 单测）；实时刷新靠 Room Flow（结构性事件逐条落库，无新通道）；审批动作复用共享 ChatViewModel 的 `deliverEngineerTaskFromCenter` 等入口（`primeEngineerTask` Room 补种防跨会话空转；deliver/skip/abandon 页内完成，continue/retry 切会话后回 chat）；活跃标记与角标同口径：工程师活跃项 primary chip（待审批加描边）、用户任务卡活跃态（PENDING/RUNNING/PAUSED）图标与状态字主色（`UserTaskCard`）；回联（US-4~6）仍属 P3，依赖 P2 网关改造 |
| AI 清理（页面路径 + 对话路径，AI 清理闭环 M2 2026-11-29） | **页面**：整理首页 Hero「让 AI 整理」/「方案详情 ›」/ 建议行 → `MainActivity.openCleanupPlan(category)` → `cleanupPlanCoordinator.openPlan(userKeptUris, category, itemsSnapshot = dedupViewModel.hubItemsSnapshot())` → `cleanup_plan/{planId}`；**对话**：`ChatToolService` 三 @Tool（:shared `prepare_cleanup_plan` / `execute_cleanup_plan` / `get_storage_story`，dispatch 超时 `CLEANUP_DISPATCH_TIMEOUT_MS` = 24 s）→ `ChatCleanupCapability`（`chat_cleanup`，CHAT 场景，`PoLangApplication.initializeCapabilities` 注册）→ `ChatCleanupTools`（`ChatCleanupGateway`：prepare 走同一个 `openPlan` 并把 `data_cleanup_plan` 卡插进发起请求的会话，等 `PREPARE_BUDGET_MS` = 8 s 没好先回「正在生成」、结局由后台补卡；execute **永不批准**，只续跑带 `approvedAt` 的方案，草稿被要求执行时把方案卡重新插到当前会话；storageStory 端侧算账本） | **批准只在方案页**：`coordinator.approve` → `cleanup_plan.approve`（盖 `approvedAt`）→ `CleanupPlanExecutor`（静默每批 50 / 一次系统确认）→ `CLEANUP_EXECUTE` 任务 → 完成 `ChatCleanupReportPublisher.publishIfCompleted` 插 `data_cleanup_report` 战报卡；D5 冷启动由 `PoLangApplication` 启动 `cleanupDedupRefresher.start(applicationScope)` 观察者（分析完成 → 原地重建草稿 + 「方案已更新」卡）；保护信号 `DataCleanupProtectionSource`（KEEP 历史 × `face_embeddings` 成员表）首页行与方案同源；全链路文件清单与红线见 `features/gallery/AGENTS.md` §2.4；UI SSOT `organize.yaml` §2c、`CHAT_CARD_CATALOG.md` 两张卡、`CAPABILITY_REGISTRY.md` `ChatCleanupCapability` 节 |

---

## 4. 编码规范 (Code Conventions)

### 4.1 全局强制规则

- **包名**：禁止 `com.mamba.picme.*` 完全限定名（使用 import）
- **导入**：禁止通配符导入（`import com.mamba.picme.*`）
- **Lambda**：参数必须显式命名（禁止 `it`）
- **日志标签**：格式 `PoLang:[FeatureName]`（如 `PoLang:Camera`、`PoLang:Chat`）
- **滑杆组件**：全 app 滑杆统一使用 `core/designsystem/components/AppSlider.kt`（HyperOS 风：胶囊轨道 + 白圆点描边 thumb），禁止直接裸用 M3 `Slider` 或自定义配色
- **强制深色页面**：相机/证件照等强制深色背景的页面，内容区统一包 `core/designsystem/Theme.kt` 的 `PoLangForcedDarkTheme`，使 colorScheme 与深色视觉场景对齐（否则 onSurface 派生色在浅色主题下不可见）
- **缩进**：Kotlin 4 空格；XML/JSON/MD 2 空格

### 4.2 I18N（强制）

- 禁止硬编码用户可见字符串
- 所有字符串资源在 `values/strings.xml`（EN）、`values-zh-rCN/strings.xml`（简中）、`values-zh-rTW/strings.xml`（繁中）、`values-es/strings.xml`（西语）、`values-fr/strings.xml`（法语）五语同步

### 4.3 红线（不可突破）

| 红线 | 检查方式 |
|------|----------|
| `[PRIVACY]` 禁止向远程大模型上传图片/视频文件（媒体处理端侧；文本/元数据可远程；自配 IM 通道回传除外，ADR-008） | 网络抓包（远程推理请求体无图片/视频）、权限清单扫描 |
| `[PERF]` 交互 < 100ms，快门 < 50ms | 性能测试 |
| `[I18N]` 五语同步（EN/zh-CN/zh-TW/ES/FR），禁止硬编码 | 资源文件检查 |
| `[AGENT-FIRST]` 遵循 Agent First 原则（显式、枚举、自描述） | CR 审查 |

---

## 5. 已有子模块 AGENTS.md

以下子模块已有独立 AGENTS.md，本文档不重复其内容：

- `features/camera/AGENTS.md` — 相机模块实现规范
- `features/gallery/AGENTS.md` — 相册模块实现规范
- `features/common/chat/AGENTS.md` — Chat UI 共享组件规范（Camera/Gallery 复用）
- `features/editor/AGENTS.md` — 图片编辑模块
- `features/settings/AGENTS.md` — 设置模块
- `features/debug/AGENTS.md` — 调试工具模块
- `core/AGENTS.md` — 核心工具
- `core/designsystem/AGENTS.md` — 设计系统
- `data/AGENTS.md` — 数据层
- `di/AGENTS.md` — 依赖注入
- `domain/agent/capability/AGENTS.md` — Agent Capability 实现（已冻结，历史设计参考）

---

## 6. 常见变更检查清单

- [ ] 新增 Feature 页面已注册到 `Screen.kt` 和 `MainActivity.kt` NavHost
- [ ] 新增数据表已更新 `AppDatabase.kt` + DAO + 版本迁移
- [ ] 新增依赖已通过 `libs.versions.toml` 管理
- [ ] UI 字符串已五语同步
- [ ] 日志标签遵循 `PoLang:[FeatureName]` 格式
- [ ] 不跨层引用：features 不直接引用 data 实现类
- [ ] 跨模块调用使用接口（`beauty-api` 等公开 API）

---

> **维护者**：项目开发者
> **最后更新**：2026-11-29
> **状态**：生效中
