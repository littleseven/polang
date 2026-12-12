# Chat MCP Apps 接入设计

> **状态**：M1 已交付，M2/M3 待排期
> **日期**：2026-12-12
> **分支**：`feat/chat-mcp-apps`
> **上游约束**：ADR-008、ADR-013、ADR-016、ADR-018；`CHAT_PROTOCOL_TECH_SPEC.md`；`CHAT_CARD_CATALOG.md`
> **协议基线**：MCP Apps Stable 2026-01-26（`io.modelcontextprotocol/ui`），MCP Streamable HTTP
> **首个基准服务**：WeatherSG `https://weathersg.sausheong.dev/mcp`

## 1. 目标与验收

把 PoLang Chat 建成通用 MCP Apps Host：用户能添加外部 MCP 服务，模型能发现、调用其工具，带 `_meta.ui.resourceUri` 的工具结果能以交互式 App 卡片嵌入对话。

首个端到端验收场景：

1. 用户粘贴 WeatherSG URL 并连接成功，无需账号或 API Key。
2. `tools/list` 同时发现普通天气工具和 `show_singapore_weather_map`。
3. 用户在 Chat 输入“显示新加坡天气地图”。
4. 本地 Agent 调用正确工具，Chat 原位出现 MCP App 卡片，而不是普通 HTML 文本或 Tombstone。
5. 地图可缩放/拖动，动态高度、全屏和外链按宿主策略工作。
6. 杀掉并重开 App 后，使用已缓存 HTML 与结果快照恢复卡片，不自动重新执行工具。
7. 未声明网络域名、非同一服务工具调用、相册媒体访问和非法原生桥调用均被拒绝。

已实测基准服务：初始化协商为 MCP `2025-11-25`；地图工具声明 `ui://weathersg/singapore-weather-map/v1.html`；资源 MIME 为 `text/html;profile=mcp-app`；HTML 875,290 字符；工具结果同时含文本与 `structuredContent`。公共服务只用于测试，不承诺可用性，CI 不依赖它。

## 2. 范围与分期

### M1：Android 垂直闭环（已交付）

- 无鉴权的远程 Streamable HTTP 服务：URL 添加、连接、停用、删除、重新连接。
- `initialize`、MCP Apps 扩展能力协商、`notifications/initialized`、`tools/list`、分页、`tools/call`、`resources/read`、取消与超时。
- 动态 JSON Schema 工具接入本地 Koog Agent；支持 object、string/number/integer/boolean、array、enum、required。不能安全映射的工具显示为不可用并记录原因，不静默伪装成无参工具。
- 模型可见与 App-only 工具隔离；MCP Apps 初始化、输入/结果、尺寸、全屏、外链和 teardown。
- 独立 `tool_interactive_app` part、私有资源/结果缓存、历史恢复、CSP、文本降级。
- WeatherSG 真机验收与本地假服务自动化测试。

### M2：完整 Apps 交互与凭据

- App 发起的 `tools/call`、App-only 工具、`ui/message`、`ui/update-model-context`、结构化日志、host-context-changed。
- 自定义 Header/Bearer Token，平台安全存储；官方 ext-apps conformance 场景。
- 用户确认策略、RPC 限流与更完整的网络回归。

### M3：iOS 对等实现

- 复用 shared MCP Client、协议状态机、part 与缓存契约。
- WKWebView 可信 shell + sandboxed iframe，主 frame/来源校验、原生审批和全屏。
- 按 UI spec 做双端验收；Android M1 期间 iOS 对未知交互卡显示升级提示，不伪装支持。

### 后续独立设计

- OAuth 2.1 + PKCE、浏览器授权回调、token 刷新。
- 云端 Agent 的第三方 MCP 桥接；本地 stdio 服务；PiP；OpenAI `window.openai` 专有扩展。

## 3. 架构

### 3.1 shared

`agent/core/mcp/`：

- `McpClient`：面向业务的初始化、发现、调用、读取、关闭接口。
- `McpTransport`：隔离官方 SDK/HTTP 实现、JSON-RPC id、SSE 帧、会话头和取消。
- `McpServerRegistry`：服务配置、连接状态、工具目录版本与生命周期。
- `McpToolSchemaMapper`：JSON Schema 到 Koog 动态工具描述。
- `McpAppsCapabilityNegotiator`：`io.modelcontextprotocol/ui` 和 `text/html;profile=mcp-app`。
- `McpAppsProtocol`：Apps JSON-RPC 消息、状态机与可见性校验，不依赖平台 UI。

`domain/chat/`：新增交互 App part、投影、回灌与拍平支持；大型内容只存引用。

官方 Kotlin SDK 0.16.0 已完成只读依赖验证：其 POM 将 `kotlin-stdlib` 拉至 2.4.21、Ktor 拉至 3.5.2，且不提供原生 MCP Apps Host 封装。决定不引入该依赖，在 `McpTransport` 后实现本项目所需窄范围 Streamable HTTP，保持项目 Kotlin 2.3.10 与现有 Koog/Ktor 依赖不变。shared 承载协议核心，M1 Android 使用 OkHttp；M3 iOS 实现同一传输接口。业务层不依赖具体 HTTP 类型。

### 3.2 Android

新增 `features/chat/mcp/`：

- `McpChatDelegate`：连接配置、动态工具目录、App 会话和 Chat 接缝，遵守 `ChatViewModel` 膨胀冻结。
- `McpKoogToolAdapter`：动态工具注册与调用，内部名称带服务命名空间，保留原始工具名映射。
- `McpServerStore` / `McpResourceStore`：服务配置与私有文件缓存；M2 再增加独立 `McpSecretStore`。
- `McpAppWebView`：可信 shell、sandboxed iframe、CSP、原生事件路由。
- 原生审批、外链、全屏、错误和来源标识。

外部 MCP 只进入端侧 Agent 编排。M1 功能默认关闭；启用服务时若云端 Agent 开启，界面明确提示需切换到端侧编排，不静默改变当前回合。路由器的静态工具白名单不自动包含外部工具；OPEN_QA 全量路径可调用 MCP，后续再扩展意图契约。

现有 `HtmlCard`、QuickJS、内置浏览器及其安全策略不复用、不放宽。

## 4. 数据模型与缓存

### 4.1 `MessagePart.InteractiveApp`

线格式：`tool_interactive_app`。字段：

- `partId`、`toolCallId`、`serverId`（冲突时追加稳定哈希）、`serverOrigin`（完整来源，旧记录缺省回退 serverId）、`toolName`（服务原始名）、`internalToolName`（Koog 命名空间名）。
- `resourceUri`、`resourceHash`。
- `argumentsJson`：原始完整入参；入站调用在传输前限制为 64 KiB。
- `inputSchemaJson`：原始工具 schema，供 MCP Apps `toolInfo` 校验与恢复；缺省为 `{"type":"object"}` 兼容首批记录。
- `resultText`：模型回灌文本，最多 32 KiB；HTML 永不进入该字段。
- `resultSnapshotId`：完整 `CallToolResult` 的私有快照引用。
- `modelContextText`：M2 起保存最后一次 UI 上下文更新，最多 16 KiB。
- `state: ToolPartState`、`displayMode: McpAppDisplayMode`（INLINE/FULLSCREEN）、`measuredHeightPx`、`summary`。

`ChatMessageProjection` 将其归入 TOOL；`toModelInput` 恢复真实动态工具名、原始参数与文本结果。HTML、完整 `structuredContent`、资源文件不进模型上下文。M2 的 UI 上下文作为独立、明确标注的附加文本，不允许注入 system 角色。

新值遵守 ADR-016 命名规约，并补 commonTest/iosTest 编解码、Tombstone、投影、回灌和拍平测试。

### 4.2 缓存

- HTML：`serverId + resourceUri + SHA-256(content)` 寻址，单文件最大 8 MiB。
- 工具结果：完整 JSON 快照，单文件最大 4 MiB。
- 总缓存 64 MiB LRU；文件在应用私有目录，不进 TAG 备份。
- 删除会话：删除其结果快照；共享 HTML 可保留。
- 删除服务：关闭会话并删除服务配置、资源与关联快照。
- 历史恢复只重放原参数与结果快照；缺少资源时允许用户主动重试 `resources/read`，绝不自动重跑 `tools/call`。
- 资源内容变化产生新 hash，旧消息继续绑定原版本；缓存未命中时才读取新版本。

## 5. MCP Apps Host 协议

M1 必须实现：

- View → Host：`ui/initialize`、`ui/notifications/initialized`、`ping`、`ui/notifications/size-changed`、`ui/request-display-mode`、`ui/open-link`。
- Host → View：`ui/notifications/tool-input`、`ui/notifications/tool-result`、`ui/notifications/tool-cancelled`、`ui/notifications/host-context-changed`、`ui/resource-teardown`。
- HostContext：工具信息、light/dark、inline/fullscreen、容器尺寸、locale、timeZone、mobile、touch、安全区和设计 token 的标准 CSS 变量子集。
- 仅在收到 `initialized` 后发送输入；输入通知最多一次且先于结果；取消与 teardown 可终结在途请求。

M2 增加：`tools/call`、`resources/read` 的 View 代理、`ui/message`、`ui/update-model-context`、`notifications/message`、App-only 可见性执行和上下文去重。

不支持的方法返回标准 JSON-RPC 错误，不静默吞掉；部分参数流式通知 M1 可忽略，因为 Koog 当前向业务层提供完整工具参数。

## 6. 安全与隐私

### 6.1 沙箱

- Android 可信 shell 经 WebViewAssetLoader 在专用 HTTPS 虚拟 origin 加载。
- 第三方 HTML 进入内层 `iframe sandbox="allow-scripts"` 的 `srcdoc`；不授 `allow-same-origin`、顶层导航、弹窗、下载或表单提交。
- 原生仅与可信 shell 通过 WebMessage 通信；校验来源、frame、JSON-RPC 形状、方法和大小；不使用 `addJavascriptInterface`。
- 禁 file/content 访问、Cookie、持久 DOM Storage、相册 media resolver、通用 JS 原生桥和任意原生反射。
- 原生显示“外部应用 + 服务 origin”，该标识不属于 App HTML。

### 6.2 网络

- 远程 MCP endpoint 仅 HTTPS；HTTP 仅 DEBUG loopback。
- 根据资源 `_meta.ui.csp` 生成 CSP；默认 `default-src 'none'`、`connect-src 'none'`、`frame-src 'none'`、`object-src 'none'`。
- 脚本、样式、图片、字体、媒体和连接只能访问显式声明的 HTTPS origin；平台请求拦截与 CSP 纵深防御。
- M1 不开放相机、麦克风、地理位置、剪贴板、嵌套任意 iframe、PiP。

### 6.3 授权与审计

- 模型只得到 `visibility` 含 `model` 的工具；View 只能调用同一服务且含 `app` 的工具。
- 只有明确 `readOnlyHint=true` 且非破坏性的工具可自动执行；其他或未知风险工具必须原生确认。annotations 是风险信号，不作为服务器可信证明。
- `ui/message` 必须显示文本并经用户确认；外链仅 HTTP/HTTPS，由原生打开。
- MCP Server 只收到初始化元数据和具体工具参数，不自动获得完整聊天或相册内容。
- 审计记录服务 id、工具名、RPC 方法、耗时、结果码；不记录 token、HTML 全文、完整结果或敏感参数。

### 6.4 ADR 修订

实施提交先修订 ADR-016 D3/D5/D6：第一方 LLM HTML 继续保持零入站桥；只有用户显式添加的 MCP App 可使用独立、白名单化、可审计的协议桥。同步更新 `CHAT_PROTOCOL_TECH_SPEC.md` 的不变式、`CHAT_CARD_CATALOG.md` 新卡登记与模块 AGENTS.md。

## 7. 错误与降级

| 场景 | 行为 |
|---|---|
| endpoint 非法/TLS 失败/超时 | 服务配置页显示本地化原因，Chat 不受影响 |
| 工具目录含不支持 schema | 该工具标为不可用并记录原因，其他工具继续 |
| 工具失败/取消 | 工具状态转 OUTPUT_ERROR 或取消，文本 observation 回喂模型 |
| 无 `resourceUri` | 走普通文本工具结果，不创建 App part |
| 资源缺失、MIME 错误、超限 | 保留文本结果，卡片显示原生错误与重试入口 |
| 非法 View RPC | 返回 JSON-RPC 错误并审计，不执行动作 |
| WebView 渲染进程失败 | 原生 summary/文本降级，可重试资源 |
| 历史缓存缺失 | 显示文本结果，仅允许主动重新读取资源 |

统一超时：连接 15s、工具目录 20s、资源读取 20s、工具调用 30s；协程取消必须传播到 HTTP 与 WebView 会话。View→Host RPC 单消息最大 64 KiB；Host→View 的工具结果受 4 MiB 快照上限约束；M2 上下文最大 16 KiB。删除服务后，历史 part 保留文本结果并按缓存缺失策略降级，不删除聊天消息。

## 8. 测试与交付

### 自动化

- commonTest：JSON-RPC/SSE、分页、会话头、能力协商、schema 映射、visibility、Apps 状态机、part 编解码/投影/回灌、Tombstone。
- Android JVM/Robolectric：服务仓库、缓存 LRU/hash/恢复、CSP 生成、URL/RPC 策略、Koog 动态工具、Chat delegate。
- Android 沙箱守卫：禁止 `addJavascriptInterface`、相册媒体注入、未声明域名、非主 frame 消息和现有 HtmlCard 策略回归。
- 本地假 MCP Server：无网络端到端覆盖 initialize→tools/list→tools/call→resources/read→part→WebView。
- WeatherSG 为显式启用的网络冒烟，不进入 CI。

### 真机验收

1. 编译、安装、启动后添加 WeatherSG。
2. 发送“显示新加坡天气地图”，确认真实工具调用、App part 和地图出现。
3. 操作地图、切全屏、开外链、滚动 Chat，确认无手势卡死或高度抖动。
4. 断网/重连、进程重启、会话切换，确认降级与快照恢复。
5. 抓包/日志确认无相册媒体、token、完整 HTML 泄漏。
6. 跑项目标准构建、相关单测、detekt、五语资源与文档同步检查。

## 9. 交付顺序

1. spec/plan 与 ADR-016 修订。
2. shared MCP Client、动态工具和测试。
3. Android 服务配置、Chat delegate、part/缓存。
4. 独立 MCP App WebView 与 Apps 协议。
5. WeatherSG 真机闭环、文档沉淀和回归。

M1 交付以真实 WeatherSG 卡片在 Android Chat 可操作并通过恢复/安全测试为准，不以“协议类已添加”或“静态 Demo 卡片”冒充完成。
