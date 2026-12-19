# Chat 请求/回复协议技术规格（Chat Protocol Tech Spec）

> **定位**：主聊天流「输入 → 本地/云端 Agent → 流式响应 → 渲染/落库 → 历史回灌」的当前实况 SSOT。ADR 管设计决策，本文管现在如何运行；逐卡入参、parts 与渲染实例归 `CHAT_CARD_CATALOG.md`。
> **复核基线**：2026-12-02，main；Koog 1.3.0，AppDatabase v31（Artifact/Revision 自 v31 起；聊天表 parts-first 自 v28 起）。
> **上游**：ADR-016（消息模型/渲染）、ADR-015（意图路由）、ADR-008（隐私）、ADR-017/018（云端 Agent）。
> **维护规则**：请求组装、流式事件、落库或历史管线变化时同步本文。保留稳定章节编号；历史演进与事故经过查 git，不在本文堆编年史。

---

## 0. 全链路概览

```text
ChatViewModel.sendMessage
  ├─ 用户消息经 ConversationStore 落 Room，创建瞬态占位
  ├─ cloud_agent_enabled=on 且云端依赖就绪
  │    └─ runCloudTurn → /agent/**（不经本地路由、Koog 记忆或本地 ReAct）
  └─ 本地路径
       └─ IntentRouter → RemoteChatEngine → KoogChatAgent
            └─ ReAct：callLLM → executeTools → sendToolResult → …
                 ├─ turn-native on：SSE 流式 + OpenUI 程序终稿
                 └─ turn-native off：一次性请求 + 文本终稿

本地流式：ChatStreamEvent → ChatStreamTurnAdapter → TurnPartsReducer
  → _streamingMessage（内存）→ displayMessages → ChatListFlattener → LazyColumn
  ※ web_search source 旁路直喂 reducer；OpenUI 程序快照改道预览，不进上述适配器。

云端流式：v2 AG-UI SSE → AgUiSseParser → AgUiCloudTurnTranslator
  → CloudTurnReducer → CloudTurnProjection → ConversationStore → Room v31（Android）/ envelope v7（iOS）
  ※ Android 默认 v2，路由缺失时回落 v1；iOS 仅实现 v2。

本地历史：Room chat_messages = 有界长期轨 SSOT
  Koog ChatMemory（DataStore）= 可重建的短期投影缓存
```

---

## 1. 请求侧协议

### 1.1 入口与调用链

| 跳 | 位置 | 当前职责 |
|---|---|---|
| 1 | Android `ChatViewModel.sendMessage` | 处理 DEBUG `/html`、`/task` 捷径；用户消息落 Room；云端开关命中时直接 `runCloudTurn`，否则继续本地路径 |
| 2 | `RemoteChatEngine.streamChat` | 本地意图路由，解析本轮工具子集 |
| 3 | `streamChatReAct → processChatReAct` | 获取/重建缓存 agent；外层 `withTimeout(120s)` |
| 4 | `KoogChatAgent.runChat` | 尝试滚动压缩、读取摘要，调用 Koog `AIAgent.run(input, sessionId)` |

本地 `AgentContext` 携带 scene、memorySessionId、最近搜索、最后图片 URI、相册摘要、traceId、persona 与 replyLanguage。`KoogChatAgent.isRunning()` 是 `@Volatile` 的 check-then-act，不是原子互斥锁。

**隐私红线**：带图输入只拼接 URI 文本，例如 `[用户选择了图片：content://…]`；图片字节不上传。云端分支同样不接管媒体字节。

### 1.2 意图路由

`IntentRouter.route` 按以下顺序执行：

1. **浏览器捷径**：URL 或浏览器句式 → `BROWSE_WEB`。
2. **本地信号门控**：无相册域信号 → `OPEN_QA` 直通。
3. **照片地图 / pattern 捷径**：明确「整个相册/我的照片 + 地图浏览」→ `PHOTO_MAP`；常见看/找/搜照片句式 → `VIEW_PHOTOS`。地图截图、人物/时间/地点过滤、统计和清理请求不走照片地图捷径。
4. **LLM 闭集分类**：13 意图（2026-12-12 增照片地图 `PHOTO_MAP`），Koog `executeStructured` 负责 Schema 与 DTO 解码，代码校验意图枚举和置信度；temperature=0、maxTokens=256、非流式；每次尝试 3s（2026-12-04 由 1.5s 上调：实测云端分类均值 ~1.1s、尾部 ~1.4s 贴线，9 跑 hybrid 3 跑误降级），schema 失败可重试一次，重试另计 3s。超时或置信度 <0.6 降级 `OPEN_QA`。
5. **云端例外**：设置页「云端 Agent」实验开关开着时，清理类请求与清理对话里的接续指令仍走本地循环（shared `ChatLocalOnlyRequests`——云端会话没有清理设备工具），见 `CAPABILITY_REGISTRY.md` §16。

`ChatRoutingPolicy` 恒返 `FullAgentLoop`，路由结果用于工具裁剪而非绕过 Agent。BROWSE_WEB 限 browser_* 七件套；VIEW_PHOTOS/REFINE_RESULTS 固定 PHOTO_GRID，单个 `primary_photo_set` 槽由端侧生成原生 Artifact；render_html 与 run_gallery_script 均禁止。每次判定写 `routing_audit_log`，不记录用户 query 原文。

### 1.3 system prompt

本地 prompt 的当前组装顺序：

```text
base
+ 【关于用户】（有内容时）
+ 【会话摘要】（有内容时）
+ 技能清单（有内容时）
+ OpenUI turn-native 契约 + 回复语言规则（开关 on 且本回合契约开时）
```

- **base**：角色、`ToolInventory` 工具清单、`ChatPromptRules` 11 个规则节，以及日期、RenderEnvironment、persona、回复语言等动态尾段。
- **关于用户**：本人姓名（人物表已命名 `is_self` 行）+ 人物关系 + 事实；姓名与关系完整保留，事实按 1500 字符总预算截断，截断后提示可用 recall_memory。
- **技能清单**：`SkillRepository` 按 TTL 同步，经 `skillPromptProvider` 注入；load_skill 是跨意图元能力。
- **OpenUI 契约**：本地变体覆盖旧的 render_html 图集卡引导，数据工具结果改用句柄绑定 PhotoGrid；draw_chart 豁免。
- **契约按意图注入（2026-12-02）**：契约段（DSL 规则 + 105 组件清单 + 黄金示例）≈12~14k token/次调用，是单次请求最大的固定开销（真机 `llm_call_log`：单次 25~26k，其中历史不足 5%），只给交付物是 OpenUI 程序的意图注入——`ChatIntentContract.IntentDef.turnNativeProgram`：VIEW_PHOTOS / REFINE_RESULTS / ANALYZE_STATS / DRAW_CHART / RENDER_RICH_HTML 开，其余关（ANALYZE_STATS 虽 TEXT_ONLY，turn-native 下出统计卡，故不可从 uiContract 派生）。OPEN_QA 按 `RoutePath` 定：门控直通（无相册信号的闲聊）关、超时/低置信等降级路径保守开（`ChatRoutingPolicy.decide`）。契约关的回合**流式保留**（打字机不变）、**终结程序守卫同关**（守卫对非程序文本会白烧一次纠正轮）、终稿按纯文本落库；程序形态文本仍过 `ensureValidProgram` 归一。effective = 设置开关 ∧ 本回合开关；IM/飞书等非 chat 调用方不传决策，行为不变。

AIAgent 重建键覆盖远程配置、persona、回复语言、记忆快照、摘要文本、toolSetKey、技能清单、OpenUI 开关/契约段、本回合契约开关与轮数上限。摘要比文本本体而非只比 version，避免跨会话串摘要。params 必须经 `polangSystemPrompt` 的 Koog DSL 烘焙。

### 1.4 工具集与裁剪

Android `ChatToolService` 当前有 **44 个方法级 @Tool**（2026-11-29 起 41→44：+AI 清理三工具，执行面 `ChatCleanupCapability`，见 `CAPABILITY_REGISTRY.md` §16）：

| 分组 | 工具 |
|---|---|
| 相册（7） | get_gallery_summary / search_media / refine_media_search / delete_media / share_media / select_media / favorite_media |
| 打标修图（4） | query_tag_scan_status / ai_optimize / adjust_image / edit_image |
| 脚本/卡片（3） | run_gallery_script / draw_chart / render_html |
| 技能（1） | load_skill |
| AI 清理（3） | prepare_cleanup_plan / execute_cleanup_plan / get_storage_story（dispatch 超时 24s；`execute_cleanup_plan` 永不批准，只续跑已批准的方案） |
| 浏览器（7） | browser_open / browser_navigate / browser_click / browser_type / browser_extract / browser_screenshot / browser_close |
| 搜索（1） | web_search |
| 记忆（7） | remember_person_relation / forget_person_relation / list_person_relations / remember_fact / forget_fact / recall_memory / recall_chat_history |
| 设置（5） | change_theme / change_language / toggle_setting / download_model / switch_face_engine |
| 导航/系统（4） | navigate_to / go_back / launch_app / open_system_settings |
| 通用（2） | delay / finish |

执行约定：

- 参数不用 Kotlin 默认值。除同步 `finish` 直接返回 summary 外，其余均为 suspend；`adjust_image` 走注入 handler，其余大多数经 `dispatchCommand(scene=CHAT)`。
- dispatch 默认 **20s**；browser_* 25s（层叠：引擎页面加载上限 15s < registry 内层 25s ≤ dispatch 外层 25s）；web_search、load_skill 15s；AI 清理三工具 24s（`CLEANUP_DISPATCH_TIMEOUT_MS`）。finish 不经 dispatch。
- 可靠单意图路径使用「契约白名单 + finish/delay」，并并入平台可用的 load_skill。OPEN_QA、降级、secondary 双产出、未注入工具、空交集、除 finish/delay 外核心能力空交集或缺失过半时保守使用全量。
- **逐回合轮数上限（2026-12-02）**：`IntentDef.maxLlmRounds` 随工具子集一并下发（Koog maxIterations 语义，引擎 ×3 换算为节点步数）——看照片 / 富卡片 6、浏览器 8、导航 / 设置 4、其余 5、OPEN_QA 与非 LLM 判定路径缺省 10（`DEFAULT_MAX_LLM_ROUNDS`，镜像 `RemoteReActAgentConfig.maxIterations`）。每次 LLM 轮全额重发固定开销，上限直接决定最坏回合成本；取值 = 契约 ruleText 最短调用序列 + 1~2 轮余量。
- Android 的 ToolRegistry 与 prompt 清单同自反射展开。iOS 使用 **10 件** `ChatToolManifest`（7 相册 + ai_optimize + render_html + load_skill），由一致性测试对齐 JVM 真源；skill 双桥缺失时执行降级。

搜索边界：`mediaType` 仅是 `search_media` 形参；refine 继承上一轮基数与媒体类型；get_gallery_summary 无参并注册全库句柄。`recall_chat_history` 仅直查当前会话 `type='text'` 投影行，limit 1..50，不调用 `toModelInput`，iOS 未接入。

### 1.5 模型、传输与可观测

- 默认配置：`deepseek-v4-flash`、OPENAI、`https://api.polang.net/`；默认请求 `{baseUrl}v1/chat/completions`，路径可覆盖。网关同时兼容 `/v1/chat/completions` 与 `/chat/completions`。
- 网关依次执行限流、鉴权、配额和渠道转发；活跃上游由 `ChannelRegistry` 配置决定。
- 请求头按可用值携带 X-App-Token、X-Device-Id、X-Platform；API key 使用标准 Authorization。
- OPENAI 使用 `OpenAILLMClient`，capabilities 仅 Completion + Tools + Completions；CLAUDE 使用 Anthropic Messages 与 modelVersionsMap。
- temperature：kimi-k2.6 为 1.0，其余通常 0.7；maxTokens=4096。thinking=disabled 按 providerId、空 providerId 兼容规则及 host 标记注入，并非只看模型名。
- 本地仅 turn-native on 使用 `requestLLMStreaming()`；off 使用一次性请求，流式失败也回退一次性请求。SSE 由网关逐 chunk 透传并旁路解析 usage。

`LlmWireTap` 在 DEBUG 捕获序列化请求体，16KB 截断；release 不保留请求体。SSE cached_tokens 指标在全构建采集，但依赖供应商返回 usage；非流式 POST 与 Anthropic 的不同键名不在当前采集面。

### 1.6 ReAct 循环与终止

`poLangSingleRunStrategy` 是配置化工厂：

- 公共骨架为 callLLM → executeTool → sendToolResult 循环；sendToolResult 出边优先匹配 tool_calls，再匹配文本，避免丢失同帧工具调用。
- turn-native off：内建节点 + 一次性请求 + ToolLoopGuard。
- turn-native on：自定义流式节点 + OpenUiProgramGuard 纠正回环 + ToolLoopGuard。

终止/退出条件：

1. 无工具调用的终结消息进入 nodeFinish；turn-native on 时先经程序校验/纠正。
2. maxIterations 按意图：LLM 轮数上限见 §1.4（兜底 10），按每轮约 3 个 Koog 节点计（兜底 30 步）；撞顶映射 AgentLoopStuckException。
3. 本地外层 120s 超时。
4. ToolLoopGuard 检测周期 ≤3 的重复工具签名或连续 6 轮全错后熔断。签名使用工具名 + 输出前 120 字符。

迭代撞顶与循环熔断统一显示五语 `chat_agent_loop_stuck`，不透传 Koog 英文原文。

---

## 2. 回复侧协议

### 2.1 本地流式事件

`ChatStreamEvent` 是 4 值闭集：

| 事件 | 语义 | UI 去向 |
|---|---|---|
| TextSnapshot | 本轮累计正文快照，非 delta | 普通文本同时进打字机与 parts；程序前缀改道 OpenUI 预览 |
| ReasoningSnapshot | 本轮累计思考快照；生产 thinking 默认关 | 仅 parts 路 |
| ToolCallStarted | 工具名 + 全量 args JSON | 工具状态及 parts 占位 |
| RoundStarted | 显式 LLM 轮边界 | 闭合上一轮 parts、重置程序预览 |

`ChatStreamTurnAdapter` 将正文/思考快照差分为 txt-N、rsn-N、call-N 块的事件，再由 `TurnPartsReducer` 装配 `_streamingMessage`。快照非前缀扩展时按轮边界兜底。web_search 的 SourceUrl 经 `webSearchSources → SourcesAvailable` 旁路直喂 reducer。

普通打字机以 50ms/字为基准，中文两字一跳，标点/换行另加停顿。`finish()` 立即追平并隐藏光标；当前没有 2.5 秒余闪。

### 2.2 占位、填充与错误

- 仅 draw_chart、render_html、browser_open 分别创建 Chart、HtmlCard、BrowserLive 的 INPUT_STREAMING 占位；其他工具只显示状态 item。
- 产物按 partId/toolCallId 原位填充；无位置锚时追加尾部。关联顺序为同名最旧在途 → 任意在途 → 无在途则跳过。
- Chart/HtmlCard/脚本错误为瞬态 OUTPUT_ERROR，不落 Room；任务卡错误持久化；browser 失败定格卡也持久化。
- DONE 文本块不可再写 Delta；TextStart 幂等。

### 2.3 工具执行与 observation

`dispatchCommandDetailed` 在超时内调用 `CapabilityRegistry.dispatch`。成功后有两个独立出口：

1. `uiActions` 供 UI 选择性消费。当前 Android collector 只处理 AiOptimize/EditImage；search/refine 的 TextReply 在此被忽略。
2. 硬编码中文 observation 作为工具结果回喂模型。搜索/细化可含计数、前 24 个媒体 id 与 `handle: scan/<12hex>`（全量命中集留端侧句柄，卡片绑定渲染上限 60、"查看全部"走全屏翻页从本地仓库分页取——相册总量不影响 observation 长度）；`run_gallery_script` 的 return 值经 `CloudAgentToolContract.truncate` 封顶 32K 字符（与云端同口径，2026-12-02），脚本若返回整库 id 数组只有前 32K 进上下文并以 `…[truncated]` 收尾。

observation 不是用户气泡，也不自动成为 Room 消息；用户可见终稿由后续模型响应单独产生。工具失败/超时以 `Error: ...` 回传模型。

### 2.4 持久化路径

`partsJson` 是权威列；type/content/metadata 由 `projectChatRow` 派生。生产写入统一经 ConversationStore；Room 写函数只存在于 RoomConversationStore，备份批量与 LegacyArtifactMigration 是明确的兼容边界。损坏 partsJson 读为原文 Text part，不直接丢消息。

Capability/沙盒/MCP 只返回 Observation 与 ArtifactDraft；TurnArtifactBuffer 按槽替换，TurnProjector 生成 `agent_<turnId>` 稳定消息，ArtifactStore 先提交不可变 Revision，再写 `data_artifact` 引用。该 part 不回灌 LLM。

| 来源 | 持久化结果 |
|---|---|
| draw_chart / 脚本 Chart | CHART Artifact，Revision 保存 SVG |
| render_html / 脚本 HTML | 清洗后的 HTML Artifact，display/测高随 Revision metadata 保存 |
| search_media / refine | observation 不单独落库；有效句柄在 VIEW_PHOTOS/REFINE_RESULTS 终结为单个原生 PHOTO_SET Artifact |
| edit_image / Agent 媒体 | EDIT_RESULT 或 MEDIA Artifact，原生 Presenter 读取本地引用 |
| ai_optimize | OPTIMIZE_CANDIDATES Artifact；重抽/确认生成新 Revision，消息 ID 不变 |
| browser_* | 直播帧只走瞬态；会话结束落 BROWSER_SNAPSHOT Artifact |
| 本地终稿 | 允许 GenUI 且程序合法 → GENUI Artifact；否则文本仍经 TurnPresentation |
| 工程师气泡/任务卡 | 经同一 ConversationStore 原位提交；时间戳、状态与结构化 metadata 保留 |
| MCP Apps / 照片地图 | MCP_APP Artifact 引用私有资源/结果快照；第三方 hint 永不提升为第一方渲染 |

旧 `tool_*`/`data_*` 卡由一次性 LegacyArtifactMigration 转为 ArtifactRef；失败保留原 partsJson，重启后只读重试，不执行工具。Android Room=v31，iOS history/backup=v7。

### 2.5 live 覆写与回写

- `displayMessages = Room 消息 + 流式消息`，再按 taskId/sessionId 覆写 TaskCard 与 BrowserLive 的 live 态；两条 live 流以 500ms sample 节流并放行首值。
- 浏览器 live 流按 browser session 的发起 chat session 过滤；新建/切换会话不继承旧卡，close 晚到也固定落发起会话。`browserSessionIdOrNull` 统一瞬态 BrowserLive 与持久化 BROWSER_SNAPSHOT ArtifactRef 的去重锚，持久卡到达后合成占位让位，终态流式卡跳过。
- 浏览器帧和动作流水只走 UI 通道，不写 Room；会话结束才落定格卡。
- HTML 测高与 OpenUI viewState 经 ConversationStore 生成新 Artifact Revision，再以原消息 ID 更新 ArtifactRef；旧 Revision 保持不可变。
- 工程师任务仅结构性 SSE 事件触发持久化，文本 delta 不触发 Room churn。

### 2.6 渲染源

`toUiModel` 统一 decode parts，并将全列表解码移出主线程。`ChatListFlattener` 以 `messageId:partId` 为 key 拍平为 LazyColumn item；已填充占位跳过防双显，未完成占位和瞬态错误继续可见。Turn 聚合仅是视觉层规则，详见 `CHAT_CARD_CATALOG.md`。

### 2.7 异常与降级

| 场景 | 当前行为 |
|---|---|
| HTML 清洗拒绝 | 瞬态标错，不落库；原因回传模型 |
| 工具异常/超时 | 瞬态标错；Error observation 回传 |
| 网络失败/120s 超时 | 清占位并落本地化错误文本；guest 403 可引导注册 |
| 用户停止 | 程序预览半截丢弃；文本仅在 `!isThinking && showCursor` 且非空时落库 |
| 有效照片结果 + 非法/失败终稿 | 同槽固定原生 PHOTO_SET 兜底；不追加通用「回复生成失败」 |
| 空 TurnPresentation | 不写空 Agent 消息；实际错误由 ConversationStore 以本地化文本落库 |
| 工程师 SSE 断连 | RUNNING 中任务裁决 FAILED 并落库 |
| browser WS 断开 | 保留最后帧，只记日志，不直接判会话失败 |
| 路由超时/低置信 | 用户无感，降级 OPEN_QA 完整 Agent loop |

### 2.8 OpenAI 兼容线格式与 ReAct 账本

典型 SSE 流骨架：

```text
data: {delta:{role:"assistant",content:""}}
data: {delta:{content:"…"}}                 × N
data: {delta:{tool_calls:[…]}}               × M；arguments 按 index 拼装
data: {delta:{},finish_reason:"tool_calls"|"stop"}
data: {choices:[],usage:{…}}                 ← 供应商与请求配置支持时才有
data: [DONE]
```

三轮示意的压缩视图（全量工具面为 41 件）：

| 轮次 | 模型输出 | App 行为与下一轮新增消息 |
|---|---|---|
| 1 | 文本 + search_media call；六个实参完整给出 | 执行搜索；新增 assistant tool_calls 与严格同 id 的 tool result，observation 含计数/id/handle |
| 2 | 文本 + draw_chart call | CHART Draft 进 Turn buffer；新增 assistant call 与 summary tool result |
| 3 | 无工具调用；turn-native on 时 content 为完整程序 | ensureValidProgram 兜底；TurnProjector 落 Text 或 GENUI ArtifactRef，回合结束 |

协议不变量：下一轮请求保留历史并追加上轮 assistant 与 tool result；`assistant.tool_calls[i].id` 必须和 tool.tool_call_id 配对；`tool_calls` 表示继续执行，`stop` 表示终结。DEBUG 可用 LlmWireTap 核对真实请求体，本文示例不冒充生产抓包。

### 2.9 云端 Agent 与 AG-UI

云端由 picme-server 的 Koog + `agent_session`/`agent_event` 承载，和本地 Room/Koog 记忆是不同运行时。`cloud_agent_enabled` 默认关；BYOK key 仅请求级透传。

| 主题 | 当前协议 |
|---|---|
| v1 | `POST /agent/sessions/{id}/messages`；kind 帧；工具下行 `tool_request`；程序预览 `openui_delta`；终结程序走 Message |
| v2 | `POST /agent/v2/sessions/{id}/messages`；与 v1 共用 runTurn，仅 TurnFrameSink 不同；工具下行 CUSTOM(device_tool_request) |
| v2 解码 | shared `AgUiSseParser + AgUiCloudTurnTranslator → CloudTurnEvent`；`AgUiTurnAdapter` 当前仅测试消费 |
| v2 帧映射 | ACTION→TOOL_CALL_START/ARGS/END；OBSERVATION→TOOL_CALL_RESULT；程序快照差分为 TEXT_MESSAGE_*；RUN_ERROR 表示失败 |
| v2 完成 | RUN_FINISHED metadata 使用扁平键 session_status、elapsed_ms、prompt_tokens、completion_tokens、openui_lang_version |
| Android 选择 | `cloud_ag_ui_enabled` 默认 on；v2 路由 404/406 且无业务 error 体时回落 v1，并做进程内粘性标记 |
| iOS 选择 | 仅 v2；与 Android 共享 parser、translator、CloudTurnReducer 和 CloudTurnProjection |
| 工具上行 | 两端均 `POST /agent/sessions/{id}/tool-results`；出端结果经 CloudToolProjectionGate fail-closed 投影 |
| 语言 | v1/v2 均读 X-App-Language；非法/缺失回落简中，OpenUI 用户可见文案跟随界面语言 |

**MCP 形状投影（第一档，2026-12-05）**：shared `McpToolShape`（`inference/remote/tool/`）把端侧工具桥的 catalog / 结果 / 错误族投影为 MCP/JSON-RPC 2.0 线格式——catalog→`tools/list`（JSON Schema inputSchema）、结果→`{content:[{type:"text"}],isError}`、`error:` 族→JSON-RPC 错误码（unknown_tool→-32601 / device_offline→-32001 / device_tool_timeout→-32002 / projection_blocked→-32003 / 兜底 -32603），并有 2.0 信封 `respond` 分流。纯投影零行为变化、不含传输：现行传输（AG-UI CUSTOM 下行 + HTTP 上行）维持私有——MCP Streamable HTTP 表达不了「云端是 client、手机是 server」的 NAT 反向；本层为将来 server 边缘 MCP 门面留接缝。`mcp_tools_list_golden.json` 逐字节钉住 tools/list。

**OpenUI 终稿**：云端不注册 GenUI 发卡工具，整个终结响应即 OpenUI Lang 程序。策略层 OpenUiProgramGuard 最多纠正一次；落流前 ensureValidProgram 再兜底。端侧嗅探为程序后形成 OpenUiCard，否则降级 AssistantText。v2 多 chunk 程序前缀产生瞬态预览，v1 使用 openui_delta；预览均不落事件史或 Room。

**stream/evt 去重**：stream-* END 先存 pendingFinal；evt-* START 取代候选；程序候选遇工具边界作废；其他后续帧通常先 flush。ProgramGuard 纠正回环另有未覆盖风险，见 §5。

**并发与取消**：服务端 AgentRoundGate per-user 并发=1，占用返回 409 `round_in_flight`。`POST /agent/round/cancel` 显式取消并等待租约释放，不置会话 ERROR、不退配额。Android 主/调试页与 iOS 主/调试页在取消时 best-effort 调用；409 时端侧自动取消旧轮并重发一次。iOS 主聊天把 Task 取消与 URLError.cancelled 统一为 CancellationError，同时取消 consumer，并以本地 sessionId+generation 拒绝旧回合写入；本地回合同一入口调用 ChatAgentBridge.cancelCurrent。

**循环熔断与步数硬顶（2026-12-02）**：云端 ReAct 挂 shared `ToolLoopGuard`（同签名重复 3 次 / 连续 6 轮全错即熔断）且 `maxIterations` 24 步（≈8 轮 LLM；此前 100 步 ≈ 20 轮，真机实锤单回合 19 次重复工具调用 → 20 万 prompt token）。熔断/撞顶均落 `Finish("error: <原因码>")` 并以 `AgentLoopStuckException` 结束回合——路由层置会话 ERROR、回退配额、发 RUN_ERROR（message = 原因码 `tool_loop_guard_tripped` / `max_iterations_reached`）；端侧经 shared `cloudTurnErrorKind()` 映射为与本地路径同一条 loop_stuck 五语文案，其它 RUN_ERROR 原样上屏。

**落库与性能**：共享 CloudTurnProjection 输出有序 Text/OpenUiCard parts；Android 写 Room，iOS 写 envelope v6。v1 done usage 或 v2 RUN_FINISHED metadata 统一归一为 CloudTurnEvent.Done，用于性能元数据——性能行挂回合**末条**消息（渲染在全部内容之后；2026-11-30 修复：原挂首条，多消息回合「导语 → 卡片 → 尾文」时统计行夹在导语与卡片之间）。工具调用前的过渡叙述同样受 `openUiReplyLanguageRuleSegment` 语言规则约束（原只覆盖程序内文案，叙述曾出英文）。

### 2.10 本地 turn-native

`local_turn_openui_enabled` 默认开，设置变更下一条消息生效。

| 方面 | 当前行为 |
|---|---|
| 策略 | SSE 流式 + OpenUiProgramGuard；流式失败回退一次性请求 |
| prompt | 技能清单后追加本地 OpenUI 契约与五语规则；契约进 agent 重建键 |
| 终稿 | RemoteChatEngine 经 ensureValidProgram 保证成功输出为合法程序 |
| 落库 | insertAssistantFinalMessage 分流；OpenUI 行 = reasoning + source + OpenUiCard，普通文本行 = reasoning + Text + source |
| 预览 | 程序前缀 TextSnapshot 改道 OpenUiStreamingCard，不进 pacing/turnAdapter；RoundStarted/ToolCallStarted 重置 |
| 清理 | 成功、失败、取消和未预期异常均清预览；取消时半截程序不落库 |
| 回滚 | 开关 off 恢复一次性请求、无 OpenUI 契约、文本终稿落库 |
| 用量 | TurnUsageAccumulator 分别覆盖流式 End 与非流式完成事件，避免双计 |

iOS 由 AppContainer 把 LocalTurnOpenUiProjection.enabled 注入 provider；ChatAgentBridge.onComplete 以三参携带 StreamMetrics，Swift 映射 LlmPerformance，普通文本与 OpenUI 均渲染性能行。render_html 先落卡再恢复 Agent，保证卡片先于终结总结；HTML 卡 media:// 由 LocalMediaSchemeHandler 加载本地缩略图，禁 iCloud 网络，点击回统一预览。

搜索、细化、相册摘要的回执注册 LocalHandleStore，程序以 `local://scan/<id>#photos` 等形态绑定投影。当前本地视频搜索仍有 PHOTO 硬过滤，Video #videos 不可达；run_gallery_script 的复合命中集也尚不注册句柄。这些是实现限制，不应写成已支持。

---

### 2.11 HYBRID 回合控制面（H2-core，2026-12-03）

> spec《2026-12-03-hybrid-turn-control-plane-design》；本节只记协议面与不变式摘要，设计推导与备选见 spec。

**定位**：同一逻辑回合内端云各承担一段 ReAct、任意时刻唯一 Owner（「本地 / 端侧段」指 agent 运行时在设备，其 LLM 推理仍是远程模型）。本批只建控制面（租约 / epoch fencing / 安全点检查点 / 移交协议）；可恢复推理段（H1）、最小闭环（H3）、自动协同策略（H4）为后续期。

**shared `domain/chat/hybrid/`**：`OwnershipArbiter`（纯状态机，server 持权威实例、端侧镜像同源）；`RunLease`（`turnId + epoch`，`accepts(owner, epoch)` 是唯一 fencing 放行判定）；`HandoffCheckpoint`（原始值信封 + `validate()` 9 条安全点规则：tool_call↔result 严格配对推导 `pendingToolCalls = ∅`、epoch/turn/session 匹配、预算未耗尽、`completedToolCallIds` 覆盖全部调用；`hash()` = 规范 JSON 的 SHA-256，纯 Kotlin 无新依赖）；`HandoffCheckpointCodec`（`encodeDefaults` + 未知键拒绝，协议演进须 bump `protocolVersion`）；`CloudContextProjectionGate`（出端闸，复用 `CloudToolProjectionGate.FORBIDDEN` 单源，fail-closed 整份拒绝）；`ControlEvent` / `ControlReject`（端云共用控制事件族与拒绝码）。

**server `/agent/**`（X-App-Token，他人会话 404）**：`POST /sessions/{id}/lease`（开租约 epoch=1）；`GET /sessions/{id}/lease?turn_id=`（当前租约 + 最近 64 条控制事件）；`POST /sessions/{id}/lease/close`（fencing：仅当前 Owner 有效 epoch，否则 409 `stale_epoch`）；`POST /sessions/{id}/handoff`（当前 Owner 发起，检查点依次过大（>1 MiB → 413 `checkpoint_too_large`）/ 出端闸（409 `projection_rejected`）/ 安全点（409 `checkpoint_invalid` + `violations`）校验后入 TRANSFERRING）；`POST /handoffs/{handoffId}/ready`（新 Owner 带 `checkpoint_hash` 确认 → epoch+1 提交）；`POST /handoffs/{handoffId}/abort`（原 Owner 以原 epoch 恢复）。

**幂等与超时**：同 (turn, target, checkpointHash) 重复 `/handoff` 返回同一 `handoff_id`；一次只允许一个挂起移交（409 `handoff_in_progress`）。TRANSFERRING 30s TTL 自动回退原 Owner（`HandoffAborted(TIMEOUT)`，epoch 不变），ACTIVE 闲置 30 min 自动关闭；租约内存态（持久化随 H3）。终态会话拒绝开租约/移交（409 `session_terminal`），查询/关闭/放弃放行。

**与既有机制**：`AgentRoundGate`（用户级并发=1）并存不混用；本批端点不占跑轮租约、不跑 LLM；回合事件/工具结果的 epoch 校验接线与 AG-UI `CUSTOM(HANDOFF_*)` 下行属 H3。

**H3-min 端云接力回合（2026-12-03 同日追加，spec §11）**：`POST /agent/handoffs/{handoffId}/start`（SSE，AG-UI v2）——服务端即新 Owner：`confirmReady`（epoch+1，Owner=CLOUD）→ `HandoffSeeder` 把检查点按事件溯源种子落流（USER/ASSISTANT Message + Action/Observation 对；因 `AgentProjection` 只回灌 Message 载荷，端侧工具结果另以一条 USER Message 摘要 `[端侧工具结果] …` 进入云端上下文）→ 以 `[handoff] …继续完成用户任务` 续跑输入调 `runTurn` → 帧 `runId = turnId:epoch`（端侧 epoch fencing 锚点）→ 终结后服务端自关租约；通道/配额/并发闸/超时安全网与 `messages` 路由同口径。端侧（Android，设置「远程模型 → 端云协同回合（实验）」开关 `hybrid_turn_enabled`，仅云端 Agent 开时显示；消息前缀 `!hybrid ` 为零步移交的显式触发）：`ChatViewModel.runHybridTurn`——本地段以 `maxLlmRounds = 1` 运行，Koog 在首个工具结果写回后抛步数硬顶即安全点（`isHandoffSafePoint`），`HandoffCheckpointFactory` 构造检查点 → 出端闸 → `openLease`/`requestHandoff` → `CloudAgentTurnRunner.runHandoffSegment` 复用 AG-UI translator 与设备工具桥 → 与纯云端回合同口径落库；本地段一轮内直接答复 = 回合在本地结束（简单任务不上云）。已知限制：本地段不单独落库、Cloud→Local 回交/租约持久化/AG-UI CUSTOM 下行/iOS 不在本批。**2026-12-04 改进**：① 检查点携带端侧工具**真实结果**（显式安全点边 `hybridHandoff`：首个工具结果后经 `ToolResultTap` → `runChat(onToolResult)` → `ChatStreamEvent.ToolCallFinished`，经 `CloudToolProjectionGate.forbiddenHits` 清洗/2000 字截断；本地段工具面收窄为只读检索四件套），云端不再为拿端侧发现而重取设备工具——真机 A/B：云端段桥调用 1–3 次 → 0 次；② 回合留痕：端侧段步数以 `hybrid_local_steps` 写进末条消息性能 metadata，性能行渲染「端云协同 · 端侧 N 步 → 云端」标签。**H4 意图预判（2026-12-04）**：路由决策 `FullAgentLoop.deliverables` → `ChatIntentContract.isCloudFavoredDeliverable`（RENDER_RICH_HTML/DRAW_CHART）决定是否进协同；非协同回合走原本地路径零开销；`RemoteChatEngine.hybridAppliesTo` 复用路由 30s 缓存；协同本地段超时在引擎层（25s）经 `onHybridActive` 回调解释为移交。真机：简单浏览 `hybrid=false` 本地出卡无租约；相册精选 `hybrid=true` 云端零桥调用。**会话失效自愈（2026-12-03 真机回归）**：云端段熔断/异常把会话置终态后，同会话再开租约回 409 `session_terminal`——纯云端与协同两条路径同用 `isCloudSessionInvalid`（404 `session_not_found` / 409 `session_terminal`）：丢弃映射、重建云端会话、重试一次（协同路径重建发生在开租约之前，重试仍失败才上屏并带服务端 error 码）。

**收益模型（2026-12-04，受控重测修正）**：场景「本地检索 → 云端规划出卡」的首次对照（纯云端 49.7s vs 协同 ≈6s）经重测**不能归因于运行时位置**。重拆 49.7s：37.8s 是 6 次 `refine_media_search` 的端侧执行（自由文本检索要等 MobileCLIP 语义召回，收窄词不在词表时另走 OPUS-MT 翻译回退），10.3s 是 10 轮云端 LLM；桥协议开销实测每次仅 0.16–0.4s。同一模型（`deepseek-v4-flash`，两端相同）、同一句输入、全新会话的受控重测：纯云端加「只检索一次，拿到结果后直接出卡」引导 3/3 为服务端 6–7s、桥调用 1 次；协同 3/3 为端到端 8.5–9.3s、桥调用 0 次——**两者持平**。协同在本场景的真实价值是把端侧工具调用**结构性封顶在 1 次**（行为约束，可用提示 / skill 规则移植给纯云端），不是位置优势；其固定开销（路由 + 端侧 LLM 轮 + 租约 / 移交）与省下的一次桥调用相抵。重测同时暴露端侧检索的缺陷：日期参数字符串化时静默返回 0 张、空查询全库加载卡到 120s 超时、自由文本检索等语义召回、工具超时后应用停在运行态——各模式共担。其中日期参数容错、全库加载、端侧工具超时与「停止生成」（SSE 取消 + 协同取消通知）已于同日修复；数据、归因、缺陷清单与修复状态见 `docs/reviews/2026-12-04-hybrid-local-cloud-ab-evaluation.md`。

## 2.12 外部 MCP Apps（2026-12-12，Android M1）

- **接入**：设置 → 远程模型 → MCP 应用。`McpServerRegistry` 经 `McpClient` 完成 initialize（声明 `io.modelcontextprotocol/ui`）→ initialized → tools/list 分页（循环/空 cursor 失败关闭）。M1 支持无鉴权 Streamable HTTP 与明确只读的工具；App-only、畸形 visibility 与非只读工具不进模型目录，单个不支持 schema 的工具只降级自身。应用启动后台恢复已启用服务，停用/离线服务也可修改开关或删除。
- **身份与快照**：`serverId` 以主机首段为可读前缀，仅真实 endpoint 冲突时追加稳定哈希；`serverOrigin` 保存完整 `scheme://host[:port]` 供原生来源行展示，避免跨源覆盖与误删。registry 以互斥写入和不可变原子快照同时提供目录版本与工具列表，失败重连不替换旧连接。
- **动态工具**：`McpToolSchemaMapper` 将 object/primitive/array/enum/anyOf JSON Schema 映射为 Koog `Tool<JsonObject,String>`，内部名 `mcp_<server>__<tool>`。组合根按 `catalogVersion` 把外部工具与描述注入 `RemoteChatEngine`；registry/prompt 同源，目录变化重建 agent。
- **工具产物**：`McpKoogTool` 执行 tools/call；有 `_meta.ui.resourceUri` 时读取 resources/read。McpResourceStore 只保存 HTML/结果 JSON 快照，McpArtifactDraftFactory 产出带 THIRD_PARTY 信任域的 Draft；协调器消费 `artifact:<id>` 回执并经 TurnProjector/ConversationStore 交付 `data_artifact`。无 UI 资源时只回文本，恢复不自动重跑工具。
- **parts**：保存原始 toolName/internalToolName、argumentsJson/inputSchemaJson、resultText、resourceHash/resultSnapshotId；HTML 不进 Room 或模型上下文。历史恢复只读缓存，不重跑工具。缓存缺失时用户主动 Reload：外部服务经 `McpServerRegistry.readResource` 按需重连并仅执行 resources/read；第一方照片地图本地重渲染静态 HTML，不查相册。两者均按新内容 hash 更新目标 part、保护当前结果快照且不重跑 tools/call。
- **Host**：原生可信 shell + sandboxed iframe，View 经 JSON-RPC/postMessage 完成 ui/initialize→initialized→tool-input→tool-result；M1 支持尺寸、inline/fullscreen、open-link、teardown；其他方法明确返回 JSON-RPC error。全屏是单 WebView 的临时 UI 态，不随 Room 自动弹回；open-link 仅合法公网 HTTPS，经原生确认后交系统浏览器；第一方精确照片区域 URL 走本地相册，伪造或 `.invalid` 保留域名链接直接拒绝。
- **端侧照片地图**：`PhotoMapKoogTool`（`mcp_polang__show_photo_map`）与外部 registry 工具共享原子快照。`MediaDao` 只读 id/latitude/longitude/captureDate 四列与未定位 COUNT，shared 按两位小数网格聚类，复用 `McpAppArtifactRepository` 发布 `ui://polang/photo-map/v1.html`。结果 GPS/id 仅在 `structuredContent` 私有快照；模型文本只含计数。`ui://polang` 区域链接必须同时满足第一方三元组（`serverId=polang`、`serverOrigin=local://polang`、精确照片地图资源 URI）和精确 `https://gallery.polang.invalid/regions/{id}`，经快照反查后构造 `GalleryViewFilter.REGION`；伪造/第三方保留域名链接直接拒绝，普通公网链接才走原生确认。外部服务不得分配保留的 `polang` ID。
- **安全**：CSP 按资源 `_meta.ui.csp` 生成，未声明域名默认拒绝；仅主 shell WebMessage 可入原生，第三方 View 无相册媒体、通用原生桥、Cookie 或持久 DOM Storage。第一方 `tool_html` 零桥管线不变。

## 2.13 周期整理提醒（2026-12-18）

- 周期配置与提醒摘要仅存 DataStore（OFF/WEEKLY/MONTHLY + 时间 + `cycleId` + 聚合计数/字节/来源枚举），不存 URI/路径/OCR；AlarmManager 使用 `setAndAllowWhileIdle` 非精确闹钟，启动/开机/时间变化重排。
- 每轮先增量元数据刷新，pHash 去重仅在充电、息屏、无 TAG/去重会话时运行；候选来自同一个 `CleanupCandidateGrouper`，不生成执行任务、不自动批准或删除。
- 首次提醒阈值 = 预选 ≥10 项或 ≥50MiB；后续相对上次已展示摘要需同量新增；执行中、完成清理 7 天内、同周期重复唤醒均抑制。pending 只保留最新一条，Chat 激活时独立 `ChatCleanupReminderPublisher` 经 `TaskArtifactDelivery` 发布 `data_cleanup_reminder`，`deliveredCycleId` 跨重启去重。
- 「查看本轮方案」经 `CleanupPlanCoordinator.openPlan` 读取最新清单并进入既有审批页；「本次忽略」只忽略本周期；「关闭定期提醒」取消闹钟。动作状态 PENDING/OPENED/IGNORED/DISABLED 持久化，历史卡不删除。

## 3. 历史与上下文

本地历史采用主从制：Room 是有界长期轨 SSOT，Koog ChatMemory 是短期派生缓存；云端另有服务端事件溯源。

### 3.1 Room 长期轨

- `chat_messages` 保存完整 parts，但每会话最多 **500 行**；本地发送收尾物理删除最旧超限行，删后不能再重建或召回。
- Text 回灌为 TextMessage；Image 只回灌中性占位；EditResult 只回灌 description。
- Chart/HtmlCard/BrowserLive 回灌为 ToolCall + ToolResult，id 使用 `messageId:partId`；TaskCard 使用自身 task.toolCallId。
- ArtifactRef、OptimizeCandidates、OpenUiCard、Source、Reasoning、Tombstone 均剥离；模型只从对应 Observation/工具结果获知历史。服务端 Artifact 事件投影 `[已展示卡片] summary`，不回灌完整程序。

### 3.2 Koog 短期轨

Android 以 DataStore `koog_memory_<sessionId>` 保存。`KoogSessionHistoryProvider` 每轮前置当次 system prompt，store 不持久化 System；不设 windowSize，避免拆散 tool 块或裁掉 System。

`assembleForPersistence` 顺序：

1. 剔除 System。
2. 最近 2 实轮之外、超过 120 字符的 tool result 老化为短摘要。
3. 按 **8000 token** 估算预算裁剪；最近 3 实轮受保护，最新块永不丢。
4. 最多 **10 条**，tool 块原子裁剪，并双向剔除失配 Call/Result。

**冷重建**：短期轨为空时读取 Room 最近 50 条候选，经 `toModelInput` 投影后 save；save 仍执行上述 8000/10 裁剪。非空跳过，失败只记日志。它是投影面恢复，不是屏幕内容无损恢复。

**滚动压缩**：`SessionCompactor.maybeCompact` 在每轮前尝试运行，摘要若存在则注入 system；常规生产路径存在触发短路，见 §5。

**删除传播**：deleteSession/clearChat 后 best-effort 清理短期历史与摘要；store 失败仅记日志，不提供绝对无残留保证。

### 3.3 读取支路

- 工程师隧道：`Room → toModelInput → toHistoryPair → GET_CHAT_HISTORY`。
- 主链路冷重建：复用 `toModelInput`，出口为 Koog 记忆。
- recall_chat_history：独立 DAO 直查当前会话 text 投影，不经 `toModelInput`，不回灌 OpenUI/data parts，也不跨会话。

### 3.4 云端会话历史（事件溯源投影）

`agent_event` 是云端会话唯一真相（只追加、不删改）；发给模型的是 `AgentProjection.project` 的裁剪视图（2026-12-02 起与端侧 §3.2 同口径：8000 估算 token / 近 3 用户轮）。

- **滑动窗口**：近 3 个用户轮原文；更早的 assistant 消息若为 OpenUI 程序只投影 `// summary:` 摘要行（`[已展示卡片] …`，单条程序 2~4k token → ≤80 字符）；总量超 `DEFAULT_BUDGET_TOKENS` 从旧到新丢，最新一条永不丢，头部 system 恒保留。
- **滚动摘要**：`AgentCondenser` 在每轮投影前判定——未被上一条 Condensation 覆盖的对话（旧摘要 + 近轮）超预算且保护区外有候选轮 → 候选轮（老化后）经 `CompactionPrompt` 单发 LLM（temperature 0 / maxTokens 512）→ `CompactionSlots` 四槽位增量合并 → 编码 `SessionCompaction` 写入 `Condensation(summary, upToEventId)` 事件（AGENT/SYSTEM，不下行 SSE）；投影渲染为可读文本，`upToEventId` 之前的消息剔除。
- **失败静默**：摘要请求失败 / 不可解析 → 跳过本轮，滑动窗口兜底；`AgentRunner(rollingSummary = false)` 可关闭只留窗口。此前 `listBySession(limit = Int.MAX_VALUE)` 全量投影无上限，长会话每轮重发全部程序终稿（真机实锤单回合 204,763 prompt token）。

---

## 4. 设计不变式

1. **媒体隐私**：图片/视频字节不进入远程推理；URI 与图片历史仅作受控文本/占位。
2. **HTML 沙箱**：第一方 `tool_html` 无卡内到原生的 JS 指令桥；清洗上限 128KB，剔除远程 script、iframe、form 等高危内容。外部 `tool_interactive_app` 使用独立 MCP Apps Host：可信 shell + sandboxed iframe + CSP + 白名单 JSON-RPC；不继承该清洗器，也绝不开放相册媒体或通用原生桥。
3. **文案分离**：observation 可硬编码中文供模型消费；用户文案必须平台本地化。
4. **瞬态不落库**：流式快照、OpenUI 预览和浏览器帧不写 Room；结构性任务事件、测高和 viewState 的持久化不属于瞬态快照。
5. **parts-first**：partsJson 为权威，标量列只能由 projection 派生，运行时不得绕过 parts 写接缝。
6. **解码保底**：损坏行降级 Text；未知 part 类型用 Tombstone 保留位置。
7. **终稿附带物**：reasoning/source 只随成功终稿落库；普通文本与 OpenUI 的 parts 顺序按 §2.10，不混用规则。
8. **工具同源**：Android 内建 registry/prompt 共用反射真源；iOS 手工清单必须由一致性测试约束。外部 MCP 工具由 `McpServerRegistry` 按目录版本注入，registry/prompt 同源，App-only 工具不得进入模型目录。
9. **外部 App 恢复**：`tool_interactive_app` 的 partsJson 只存引用与文本结果；HTML/完整结果走私有缓存，历史恢复禁止自动重新执行外部工具。

---

## 5. 已知缺口与边界

| 项 | 当前事实 | 影响/限制 |
|---|---|---|
| 滚动压缩触发 | store.save 先裁到 8000/10，下轮 maybeCompact 再读取裁后历史并判断是否超预算；常规路径因此难以产生候选 | 滚动摘要通常不可达，实际主要依赖老化与裁剪；现有 FakeStore 测试未覆盖该生产顺序 |
| OpenUI 历史盲区 | 本地终稿的 OpenUiCard/reasoning/source 均被 toModelInput 剥离；recall 又只查 text | 冷重建与主动召回都看不到 assistant 的 OpenUI 终稿；不能直接改为整颗 data part 回灌 |
| AG-UI 纠正回环 | 新 stream-* 程序块 START 会按通用规则 flush 上一个 pendingFinal，中间没有工具边界 | 静态路径存在草稿与纠正稿双卡风险；未真机复现 |
| 本地视频/脚本句柄 | 视频搜索受 PHOTO 硬过滤；复合脚本结果不注册 handle | Video #videos 与精确复合集展示不可达 |
| prompt 缓存 | cached_tokens 已有端云观测；主动缓存优化未做 | OpenAI 官方流式观测依赖 stream_options；非流式和 Anthropic 键名不在当前采集面 |
| Koog 外部边界 | tool schema 的 OpenAI 转换位于 AbstractOpenAILLMClient | schema 缺陷修复依赖 Koog 版本或上游 |
| 双端范围 | iOS 本地工具 11 件、无 recall；本地 turn-native 已接 provider、流式预览与终结落卡；云端仅 v2 | 本文以 Android 本地链路为主；云端共享逻辑不表示本地能力完全对等 |

---

## 6. 文档索引

| 主题 | 文档 |
|---|---|
| 消息模型/渲染宪法 | ADR-016（`docs/02-ARCHITECTURE/ADR/`） |
| 意图路由契约 | ADR-015 + spec `2026-09-25-intent-routing-contract-design.md` |
| 逐卡协议、parts 与渲染实例 | `CHAT_CARD_CATALOG.md` |
| 图表/HTML 卡/脚本 | `JS_ENGINE_TECH_SPEC.md` §5/§7/§7.1 |
| Koog 接入与共享实现 | `shared/AGENTS.md` §2 |
| 服务端网关与云端 Agent | `server/AGENTS.md` + `SERVER_IMPLEMENTATION_PLAN.md` |
| 流式/parts 实施分期 | spec `docs/superpowers/specs/2026-09-27-chat-parts-rendering-design.md` |
