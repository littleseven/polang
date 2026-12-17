# ADR-015: 意图路由契约与意图路由器——理解归 LLM、策略归代码

**状态**: 已实施（M1 止血 + M2 路由器主干，2026-09-26；2026-11-08 修订：VIEW_PHOTOS/REFINE_RESULTS 直执路径随横滑图集卡退役拆除，全部意图走全量 agent loop；2026-11-29 修订：意图闭集 11 → 12，增 `CLEANUP_PHOTOS`（AI 清理闭环 M2 对话路径），并登记「清理类请求留在端侧」的云端例外；2026-12-13 修订：VIEW_PHOTOS/REFINE_RESULTS 的 UiArtifact=PHOTO_GRID，禁止 render_html/run_gallery_script，DeliveryPolicy 固定 singleSlot(primary_photo_set)，由 TurnProjector 交付一个原生 Artifact；2026-12-17 修订：分类请求迁移至 Koog `executeStructured`，DTO 语义校验与同路降级保留）
**日期**: 2026-09-25（spec 定稿）/ 2026-09-26（M1/M2 实施）
**决策**: 用户（spec 逐节评审认可）
**依赖**: ADR-005（远程推理协议）、ADR-007（自然语言搜索）、ADR-008（隐私红线）、ADR-013（KMP 契约）
**实现 SSOT**: `docs/superpowers/specs/2026-09-25-intent-routing-contract-design.md`；架构叙述 `AGENT_ARCHITECTURE.md` §2.4.4

---

## 1. 背景

「儿子的照片」事故复盘（2026-09-25）：用户说「看下我儿子的照片」，chat 链路未出横滑卡片。根因不是单点 bug，而是五层结构性缺陷（spec §2 事故链 D1-D5）：

- **D1 规则矛盾**：system prompt 互斥规则让模型在「search_media 直搜」与「run_gallery_script 精确」之间自由心证；
- **D2 意图→UI 契约缺失**：模型不知道 search_media 的结果会自动渲染横滑卡片，以为必须脚本拿 ids；
- **D3 工具面不对齐**：search_media 无人物/时间结构化参数，精确搜索只能绕脚本；chat 工具面挂着必败的 view_media（无 delegate）；
- **D4 会话状态隐式耦合**：refine 依赖模型记住上一轮，基数缺失时静默全局重搜；
- **D5 flash 档指令遵循不稳**：34k 字符 system prompt 下小模型规则遵循率不足。

## 2. 决策

**LLM 管语义理解（输出意图），代码管路由策略（查表执行）**：

1. **意图契约表**（`ChatIntentContract`）：**12 意图闭集**（2026-10-11 增 `BROWSE_WEB`：浏览器打开网页（2026-12-02 起执行面为手机内置 WebView 引擎，原云端浏览器退役），直落全量 agent loop，绝不 DirectSearch；2026-11-29 增 `CLEANUP_PHOTOS`：清理 / 整理相册 / 腾空间——「帮我清理相册」「相册太乱了」「删掉重复照片」「空间不够了」，`UiArtifact.TEXT_ONLY`，allowedTools = `prepare_cleanup_plan` / `execute_cleanup_plan` / `get_storage_story` 三个端侧工具，交付物 = 端侧插入的方案摘要卡 + 文字引导；**批准与执行不在对话里**——`execute_cleanup_plan` 只续跑用户在方案页批准过的方案，草稿一律拒绝）× UI 产出物契约 × 工具白/黑名单的声明式纯数据，allowed∩forbidden=∅ 由测试机器校验——规则矛盾在设计上不可能再发生。配套：`IntentRouter.GALLERY_STRONG_SIGNALS` 增「清理」「空间」（不带「相册」二字的清理说法否则被门控直通 OPEN_QA）。
2. **意图路由器**（`IntentRouter`）：浏览器捷径（URL 或浏览器/网页/网站关键词零延迟短路，负面语素「打不开/无法/为什么/怎么/如何」+ 媒体名词防劫持，执行序先于一切门控）→ 本地信号门控（寒暄直通零延迟）→ pattern 捷径（最热句式短路，负面语素防劫持）→ 专用 LLM 闭集分类（~1k token prompt、temperature=0、Koog `executeStructured` 负责 Schema 生成与 DTO 解码、代码确定性校验意图枚举与置信度、3s 硬超时（2026-12-04 由 1.5s 上调，实测分类尾部贴线误降级）+ schema 重试 1 次 + 低置信降级）。一切失败同路回落完整 agent loop——**路由器永不拦截能力**。
3. **确定性策略层**（`ChatRoutingPolicy`）：意图→命令查表执行。M2 仅 VIEW_PHOTOS/REFINE_RESULTS 直执（经 `ChatToolService.dispatchCommandWithTrace` 与 tool_calls 同一 dispatch 链路）；其余意图与 secondary 双产出物回落全量 agent（M3 分支化再逐个接管）。**（2026-11-08 修订：直执分支已随横滑图集卡退役拆除——search_media 回执改为计数文本、图集展示走技能驱动出卡，`ChatRoutingPolicy` 直返 FullAgentLoop，所有意图一律全量 agent loop）**
4. **路由可观测**：每回合判定落 `routing_audit_log`（仅路由维度指标、不含用户 query 原文，守 ADR-008），路由器 LLM 调用落 `llm_call_log`（source=`chat-intent-router`）——「护栏前路由正确率」可度量，为 M3 裁剪提供数据。

## 3. 为什么不选替代方案

- **不修 prompt 了事**：D1-D4 是结构问题，措辞修补无法消除「模型在互斥规则里自由选路」的自由度；
- **不让路由器直接输出工具调用**：退化为把选路问题搬家，flash 档同样不稳；意图闭集（12 类）比工具面（35+）小一个量级，分类错误率与 prompt 长度都显著更低；
- **不做本地小模型分类**：端侧文本 LLM 已移除（2026-08-02），不为其回归；门控+pattern 已覆盖零延迟需求。

## 4. 影响面

- 路由器挂在 `RemoteChatEngine.streamChat`，覆盖 **Android chat 页与 iOS ChatAgentBridge 两个入口**；飞书 `processRemoteImInput` 走 `KoogReActAgent` 独立链路、**不经 streamChat，行为不变**（M2 验收观测口径以此为准）；
- 直执路径跳过全量 agent loop（**2026-11-08 已退役拆除**，留存作历史决策记录）：最热意图（看照片/细化）时延 ≈ 路由 LLM 一跳（≤3s 超时兜底）+ 端侧搜索，不再走多轮 tool_calls；直执不产 LLM 总结，用户气泡由平台层按 `DirectRouteReply` 本地化渲染（I18N 红线），该轮 user+observation 补写 Koog 会话记忆防多轮指代断裂；
- iOS 侧自动生效（shared commonMain），工具清单 `ChatToolManifest` 已同步（view_media 移除、search_media 参数对齐）；搜索基数存在性经 `IosChatGalleryCapability.hasSearchBase` 透传进路由状态。**例外（2026-11-29）**：`CLEANUP_PHOTOS` 意图虽在 shared 自动生效，但 iOS `ChatToolManifest` 不含三个清理工具、方案卡 / 战报卡未镜像——iOS 上该意图实际不可用（台账见 `docs/01-PRODUCT/IOS_TASK_STATUS.md`）；
- **云端 Agent 例外（2026-11-29，AI 清理闭环 M2）**：设置页实验开关「云端 Agent」（ADR-018）开着时，命中 `ChatLocalOnlyRequests.isLocalOnly`（「清理」「整理相册」「腾空间」「空间不够」等）的请求不送云端编排、改走本地 agent loop——三个清理工具只注册在端侧，云端会话至今只读、没有它们（真机实证：送云端会被当成相册盘点，只回一段建议、不出方案卡）。判定故意保守：误命中只是换成本地 agent 回答（端侧循环，LLM 仍是远程模型），本地路由器仍会把它路由到本来的意图。「写类设备工具入云端」属待决产品项（ADR-018 决策 1a 层面）。
