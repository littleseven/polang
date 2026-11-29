# PoLang iOS 缺口与任务状态

> **校准基线：v1.0.41 (10041) / 2026-09-29 / 事实来源=代码**
> **2026-09-26 增量对账**（docs-only 批次）：登记 Android 09-20 后交付产生的 parity 缺口 #13-16（任务体系 / 意图路由接线 / 上报问题入口 / 顶栏左对齐），iOS 代码未动
> **2026-09-29 增量对账**（docs-only 批次）：规模锚点重测回写（chat M5 parts + person 关系保存修复已合 main）；缺口 #10 Android 版本号刷新；新增 #17（ChatSmokeTest 禁用债）
> **2026-11-29 增量对账**（docs-only，AI 清理闭环 M2）：新增 #19（AI 清理 iOS 全线未做：入口 / 方案页 / 任务 / 两张聊天卡 / 三工具与 `CLEANUP_PHOTOS` 意图）+ §3-8 跟随建议；顺带登记存量问题 `UserTaskCardView.swift` kind 二分把非 TAG 任务显示成「Model download」；并记一条云端产品待决：云端 Agent 会话没有清理设备工具
>
> **定位**：只列**当前仍存在的真实缺口**与下一步任务，每项标注代码/commit 证据。已完成事项不罗列——验收事实见 git 历史（ios-follow 批次报告已随交付清理）；产品现状全貌见 [`IOS_PRODUCT_REFERENCE.md`](IOS_PRODUCT_REFERENCE.md)。
>
> **规模锚点**（2026-09-29 实测）：iosApp 188 文件 / 43373 行 Swift + 5 metal shader；shared iosMain 31 文件 / 2974 行；测试 57 文件 / 8454 行（ChatMessageTypeTests 随 M5 删、ChatSmokeTest 改 .disabled、PersonApplyEditTests +6 条）；i18n 775 键 × 五语。

---

## §1 真实缺口（按优先级排序）

| # | 缺口 | 证据 | 备注 |
|---|---|---|---|
| 1 | **端侧 VLM 打标/图像理解 = stub** | `shared/src/iosMain/.../IosUnavailableImageInferenceEngine.kt`（isLoaded=false、loadModel 恒失败、推理返回空串） | **连带**：chat 暂存图 UNDERSTAND / FIND_SIMILAR 意图不可用（`Features/Chat/ChatViewModel.swift:251` 提示文案、`:450` TODO）；修图理解类工具 iOS v1 不注册。解锁需端侧 VLM 选型落地（ORT/CoreML） |
| 2 | **T8 dedup_hash 扫描器未实现** | `Platform/Tag/TagScanOrchestrator.swift` 无 dedup 管线；`Features/Organize/Hub/OrganizeHubView.swift:163` DUPLICATES 卡恒 needsScan；契约 `docs/08-UI-SPECS/screens/organize.yaml:461 ios_duplicates_card_downgrade` | 阻塞整理 DUPLICATES 类目启用（MD5/pHash 回填 + hub 展开卡） |
| 3 | **MetalGuardian 缺失**（Android OpenClGuardian 等价） | `iosApp/PoLang/Platform` 无对应文件 | 需新设计：warmup 超时 + Metal→CPU 降级（含模型卸载重载）+ MTLDevice 丢失 + 黑名单持久化 |
| 4 | **后台扫描缺失** | `TagScanOrchestrator.swift:277 pauseForBackground()` 仅协作暂停；无 BGTaskScheduler 接入 | iOS ~30s 后台限制 → 候选方案「充电+锁屏增量」或维持手动触发（决策待拍板，可能转平台差异） |
| 5 | **Chat JS 沙盒写操作未实现** | `Platform/GalleryScriptHandlers.swift` 注释「12/12 只读 handler 齐备；capability.dispatch 写操作留 Tier 3」 | 需 capability.dispatch + 确认弹窗（对照 Android WriteConfirmationController）；**前置**：App Store 2.5.2 合规三级结论未出 |
| 6 | **编辑器两个降级项** | `Features/Editor/PhotoEditorScreen.swift` 头注：去背景顶栏按钮置灰（「敬请期待」toast）；BEAUTY 滑杆存档但渲染 DEFER | 去背景可直接复用 `Features/IdPhoto/MattingEngine.swift`（FUSION 已验收） |
| 7 | **设置页备份恢复占位** | `Features/Settings/SettingsScreen.swift:537-542`「Coming Soon」（Android 已并入该页） | 备份/恢复通路未建 |
| 8 | **chat refine_template 未接线** | 契约 `docs/08-UI-SPECS/screens/chat.yaml §15`；2026-09-16 批次审查登记 | 随下轮 chat 批次 |
| 9 | **settings_menu_entry 未接线**（设置页「相册整理」一级入口） | 2026-09-16 批次审查登记（技术债） | 小项 |
| 10 | **iOS 版本号未同步** | `iosApp/project.yml:34-35` MARKETING_VERSION 0.1.0 / CURRENT_PROJECT_VERSION 1（Android 已 1.0.41/10041） | 发布前必改 |
| 11 | **聚类质量真机终验**（观察项，非阻塞） | ONNX embedder 已规避 MNN3.5 bug（`Platform/ORTFaceEmbedder.swift`）；全量重扫后聚类质量待真机观察（`scripts/ios_face_sim_diag.py`） | 真机任务 |
| 12 | **iOS 测试跑批受宿主限制** | MNN.framework arm64-only 无 simulator slice → Intel 宿主模拟器链接失败；XCTest/UITest 全量+深浅双跑 SSIM 依赖真机（两篇 2026-09-16 报告「待真机终验」清单） | 流程项：真机在线后补跑 |
| 13 | **chat 任务体系三件套缺失**（工程师任务卡 + 任务中心 + 用户任务协议 M1） | iosApp 全库检索 `EngineerTask`/`TaskCenter`/`UserTask` 零命中（2026-09-26）；Android：任务卡 `aaf01902b`/`23f6b4985`/`53aa0103e`/`cabe4208e`、任务中心页 `5b3ba6728`、用户任务 M1 `8d07adecc`→`8b5bec490`（合并 `9f95ba646`） | spec [`2026-09-26-user-task-protocol-design.md`](../superpowers/specs/2026-09-26-user-task-protocol-design.md) §10 [PARITY] 要求记入 parity 台账、§11 iOS 映射按平台差异裁定（iOS 端侧 VLM 为 stub → TAG 扫描适配器需降级形态）；已拍板（2026-09-26）：全范围上 iOS，含工程师模式；实施排序见 §3-7 |
| 14 | **意图路由器 iOS 消费接线未做** | 契约已在 commonMain（`shared/.../intent/{ChatIntentContract,ChatRoutingPolicy,IntentRouter}.kt`，`9aacc1fa4`）；`iosMain IosChatPrompt.kt` 已同步；iosApp 无 IntentRouter 消费点 | ADR-015 M1/M2 已实施；iOS 仅剩 Swift chat 入口接线（XCFramework 重建后契约即得，零重写） |
| 15 | **设置页「上报问题」入口缺失** | Android `b463b23c5`（自 Chat 顶部栏迁入设置「其他」分组，`POST /v1/report-issue`）；iOS `SettingsScreen.swift` 无对应入口 | 小项；服务端端点已就绪 |
| 16 | **顶栏标题左对齐未跟** | Android `8d0fc581a`（AppTopBar 删 centered 机制）+ `c1eaeb8d5`（回忆页统一左对齐、副标移除）；iOS `Features/Gallery/Components/AppTopBar.swift:27-28` 仍 `.frame(maxWidth: .infinity)` 默认居中（phase4 微信式） | UI 跟随小项；Ardot 设计稿已左对齐终态（2026-09-26） |
| 17 | **ChatSmokeTest 禁用债** | `PoLangTests/ChatSmokeTest.swift.disabled`（0078c4b7b：M5 B2 onStreamEvent 三参 API 漂移，待 chat 域改写 + 真机后端）；同批删 ChatMessageTypeTests（覆盖已由 Kotlin `ChatHistoryStoreCodec` iosTest 承接） | 测试债；随下轮 chat 批次或真机终验批改写恢复 |
| 18 | **OpenUI v14 卡内皮肤 iOS 未跟随**（spec P3） | Android v14 已落地（spec《2026-11-29-openui-card-refinement-design》§8，P1 仅改 Android 渲染皮肤）；iOS 8 项缺口逐项 file:line 登记在 `docs/08-UI-SPECS/screens/chat.yaml` §3.2 `ios_todo`（Card 容器 12pt / secondarySystemBackground、CAPTION 无卡内 13sp 次级色、Markdown 卡内 15/22、StatRow 28sp + 细分隔线、Callout / TextCallout 左导轨、Progress 6dp / onSurface×0.12、单系列柱图 primary 竖柱无柱道、分区起头 ≥16dp 升档） | UI 跟随项；契约 = `OPENUI_CARD_DESIGN_LANGUAGE.md` v14 §4 皮肤表 + Ardot `pattern-album-stats`，不读 Android 源码；ProgressRow / Callout 动作属 P2，落地后另登 |
| 19 | **AI 清理闭环（M2）iOS 全线未做**（2026-11-29 登记） | Android 已落地页面路径 + 对话路径 + D5（分支 `feat/cleanup-plan-m2`）：整理首页 Hero「让 AI 整理」/「方案详情 ›」/ 建议行单类方案 → `cleanup_plan/{planId}` 方案详情审批页（唯一批准闸门）→ `CLEANUP_EXECUTE` 任务 → 战报卡回联。iOS 证据：`Features/Organize/Hub/OrganizeHubView.swift` 无 AI 入口；shared `ChatToolManifest`（10 工具）不含 `prepare_cleanup_plan` / `execute_cleanup_plan` / `get_storage_story`；`Features/Chat/ChatView.swift:810 partBody` 的 switch 无 `cleanup_report` / `cleanup_plan` 分支 → 两张卡走 `default: EmptyView()`（`ChatHistoryStoreCodec` 判型防御性落文本，历史文件里有则不丢、只是不显示）；`Features/TaskCenter/UserTaskCardView.swift:41-50` 标题 / 图标仍是 `tagScan ? … : model_download` 二分——`CLEANUP_EXECUTE`（与存量 `DEDUP_SCAN`）会被显示成「Model download」+ download 图标（存量问题，本批顺带登记）；`Features/Main/MainTabView.swift:224` `case .organizeHub, .cleanupPlan:` 已落位整理页（shared 枚举自动生效） | 契约：`docs/08-UI-SPECS/screens/organize.yaml` §2c + `task-center.yaml` + `CHAT_CARD_CATALOG.md` §4.11/§4.12 + `CAPABILITY_REGISTRY.md` §16；**依赖**：方案页要逐张明细与回收站执行（`PHAssetChangeRequest.deleteAssets` 最近删除，系统强制确认、无静默通路——见 §2「删除静默化」）；重复照片组依赖 §1-2 T8 dedup_hash 扫描器（Android 方案里的重复类目在 iOS 上只能空着或等 T8）。**产品待决（非 iOS 任务，云端）**：云端 Agent 会话至今只读、没有清理设备工具——Android 把清理类请求强制留在端侧（`ChatLocalOnlyRequests`）；「首个写类设备工具入云端」属 ADR-018 决策 1a 层面的产品决定，未做。iOS 走 `/ios-follow` |

## §2 平台不对齐（🚫 确认不做 / 平台本质差异）

| 项 | 结论 |
|---|---|
| 飞书/Telegram 远程控制 RPA、悬浮聊天气泡、launch_app/open_system_settings、HyperOS 后台冻结检测 | iOS 无平台等价，不移植（凭证配置页保留） |
| 删除静默化 | iOS 删除必弹系统确认窗（Apple 强制，无静默通路）——与 Android「删除不再询问」差距为平台本质差异，已台账登记 |
| 语音输入 | **无需求**：输入栏 VoiceButton 2026-09-20 已从设计资产移除（`b9dec58ba`）；设置页语音模型项为持久化占位（`SettingsScreen.swift:707`）。非任务，勿复刻 |
| 相机新功能 | ❄️ 2026-08-16 冻结决策：代码保留不加新功能，仅维护回归基线 |

## §3 下一步任务（建议顺序）

1. **真机终验批**（无代码风险，先清）：§1-11 聚类观察 + §1-12 全量测试/截图 SSIM 双跑 + 两篇 09-16 报告「待真机终验」全清单（cover 叠 cover/相机 dismiss 手感/回忆生成观感/AvatarCapture 链路/model_center 链路）。
2. **端侧 VLM 落地**（§1-1）：选型（ORT GenAI / CoreML）→ 替换 stub → 解锁 chat UNDERSTAND/FIND_SIMILAR 与修图理解工具注册。价值最高、解锁面最大。
3. **T8 dedup_hash 扫描器**（§1-2）→ DUPLICATES 类目启用（扫描器 + hub 展开卡，契约 organize.yaml §8）。
4. **小项批次**（§1-7/8/9/10/15/16）：备份恢复通路、refine_template、settings_menu_entry、版本号同步、上报问题入口、顶栏左对齐——可凑一个发布准备批。
5. **App Store 2.5.2 合规结论**（§1-5 前置）→ 结论为「可行」后排期 JS 写操作 + 确认弹窗。
6. **MetalGuardian / 后台扫描**（§1-3/4）：随 TAG 稳定性批次；后台扫描先拍板方案再动工。
7. **chat 任务体系 + 意图路由接线**（§1-13/14）：已拍板全部上（2026-09-26）。排序：#14 接线先行 → #15/16 小项批 → #13 大项（工程师模式 → 任务中心 → 用户任务 M1 骨架，TAG 适配器降级形态按 platform_differences 台账裁定）。
8. **AI 清理闭环 iOS 跟随**（§1-19，2026-11-29 登记）：排期待拍板——建议顺序 = 两张聊天卡渲染（`partBody` 两分支 + `UserTaskCardView` kind 多分支顺带修）→ `ChatToolManifest` 三工具 + 端侧执行面（`IosChatCleanupCapability`，批准闸门同样只在原生方案页）→ 方案详情页 + `PHAssetChangeRequest.deleteAssets` 执行 + `CLEANUP_EXECUTE` 适配器；整理首页入口随方案页；重复类目依赖 §1-2 T8。走 `/ios-follow`，不读 Android 源码。

## §4 文档一致性注记

- `IOS_DOC_INDEX.md` 已纯索引化（2026-09-27）：原 §2 删除档案与 §3 状态快照撤销——删除清单查 git 历史，状态事实 = 本文件规模锚点 + `IOS_PRODUCT_REFERENCE.md` 对照表。
- 维护：缺口关闭即从 §1 删除（验收留痕入 `docs/06-QA/`，随线清理）；发现新漂移在对应行补证据。不收录纯 Android 侧变更。
