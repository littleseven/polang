# 手机端内置浏览器（App 内 WebView）· 设计稿

> **日期**：2026-12-02（同日修订：初稿误读为「电脑侧 browser-use 桥接」，按用户澄清改为手机端本地浏览器）
> **状态**：M1 已实施（2026-12-03 合 main；M2 候选见 §7）
> **范围**：删除云端浏览器访问链路（picme-server `/v1/browser/*` 网关 + xuxing `browser-agent-bridge`），App 的浏览器工具改为**手机本机内置 WebView** 执行；直播卡/全屏接管 UI 零结构改动
> **取代**：`2026-10-06-browser-vnc-live-card-design.md`（云端 headless Chromium 路线，整体退役）
> **上位约束**：ADR-016（Chat parts 宪法，帧永不回灌 LLM）、根 AGENTS.md 全局红线

## 1. 背景与目标

现状：App Koog Agent 的 `browser_*` 七工具 → `BrowserSessionCapability` → `BrowserSessionClient`（HTTPS/WSS 到 api.polang.net）→ picme-server `BrowserRoute`（鉴权/每日配额/per-user 并发=1/管理后台统计）→ xuxing VPS 上的 Node bridge（Playwright headless Chromium，每会话 fresh profile）。链路长、无登录态、headless 易被反爬识别、消耗 VPS 资源，且离开服务器完全不可用。

目标：**浏览器执行面搬进手机**——App 进程内一块 WebView 承载会话，Agent 的全部动作（打开/导航/点击/输入/提取/截帧/接管输入）在本机完成，零网络、零配置、零外部依赖；登录态随 App 的 CookieManager 持久化。

非目标（本期不做）：接管页直接嵌入真实 WebView 交互（当前仍为「帧 + 合成触摸」模型，M2 候选）；多会话并行；iOS 实现（iOS 无浏览器直播卡实现，跟随时按本契约实现 WKWebView 引擎即可）。

## 2. 整体架构

```
┌─ App (Android) ───────────────────────────────────────────────┐
│ Koog Agent → browser_* @Tool → BrowserSessionCapability        │
│   → BrowserTransport = InAppBrowserTransport（进程内直连）      │
│       → WebViewBrowserEngine（core/browser/，主线程）           │
│           ├─ WebView 1280×720 CSS px（density=160 上下文）       │
│           │   挂 Activity content 最底层、被 UI 遮盖、VISIBLE     │
│           ├─ 动作：loadUrl / 固定 JS 片段 / 合成触摸 / KeyEvent   │
│           ├─ 帧：OnDrawListener 泵（~5fps）→ captureBitmap→JPEG   │
│           └─ BrowserFrameStream（替代旧 WS 客户端的帧流接口）     │
│ UI：BrowserLiveCard / BrowserFramePreviewOverlay /             │
│     BrowserLiveSessionController（通用件，零结构改动）            │
└───────────────────────────────────────────────────────────────┘
```

picme-server 从浏览器链路中**完全退出**（纯删除，§5）。

### 2.1 组件边界

| 组件 | 位置 | 职责 | 变化 |
|------|------|------|------|
| `WebViewBrowserEngine` | androidApp `core/browser/` | 会话/WebView 生命周期（单会话）、动作执行、截帧与推帧、对话框/弹窗处理；实现 `BrowserEngine` + `BrowserFrameStream` | 新增 |
| `InAppBrowserTransport` | androidApp `core/browser/` | shared `BrowserTransport` 实现：请求 → 引擎，takeover 原文透传 `rawAction` | 新增 |
| `BrowserScripts` | androidApp `core/browser/` | 固定 JS 片段（extract 打标、三模式定位、聚焦清空、插入文本、滚动）、坐标映射、求值结果解包（纯 Kotlin，JVM 可测） | 新增 |
| `BrowserProtocol` / `BrowserSessionCapability` / `ChatToolService` / `ChatPromptRules` | shared | 状态闭集调整、文案「云端」→「内置」、不可用降级 | 改 |
| `BrowserLiveCard` / 接管页 / `BrowserLiveSessionController` / `BrowserLiveOverlay` | shared + androidApp | 直播卡与接管 UI | **不变**（依赖类型由 WS 客户端改为 `BrowserFrameStream`） |
| server `BrowserRoute` / `browser/*` / admin 浏览器块 / 配额 | server | 云端网关 | **删除** |

### 2.2 关键架构决策

1. **内置 WebView 而非系统 Chrome / Custom Tabs**：只有 WebView 能给 Agent 提供 JS 求值（正文/元素）、截帧与输入注入；Custom Tabs 无自动化面，无障碍服务驱动系统 Chrome 脆弱且权限敏感。
2. **density=160 配置上下文 + 1280×720 固定视口**：`createConfigurationContext(densityDpi=160)` 让 CSS 像素 = 视图像素，`captureBitmap` 直接得到 1280×720（≈3.7MB，~5fps 可承受），帧坐标与页面坐标 1:1（接管点击零换算；回退路径按 `view.width / cssW` 换算）；桌面 UA 走桌面版页面，与旧云端 1280×720 口径一致。
3. **挂在 Activity content 最底层、被 UI 遮盖但保持 VISIBLE**：WebView 只有附着在窗口上且可见才持续渲染（才有 `OnDrawListener` 回调与可截帧）；App 各页根背景不透明，用户看不到它。`Activity` 经 `PoLangApplication.currentActivity` 取；Activity 重建后下次动作前自动重新附着（WebView 状态随视图保留）。
4. **不可聚焦**（`isFocusable=false`）：不抢窗口焦点、不弹 IME；文本输入走 `execCommand('insertText')`，特殊键走 `dispatchKeyEvent`。
5. **帧流接口而非 WS**：`BrowserFrameStream`（frameEvents/disconnectEvents/connectedSessions/connect/disconnect/disconnectAll）与旧 WS 客户端同形，控制器/VM 只换类型；页面静止时无绘制回调即无新帧——UI 侧既有「静止≠断流」口径不变。
6. **单会话**：一块 WebView 承载一个会话，`open` 撞占用回 `session_busy` 并带现有 `sessionId`，能力层降级文本提示 LLM 先 `browser_close`；空闲 120s / 硬上限 10min 自动销毁。
7. **定位三模式 + 坐标点击**：`extract` 给前 60 个可交互元素打 `data-polang-el=i` 标记并返回 `{index,tag,text,href,type}`（wire 形态不变）；`click/type` 按 index/可见文本/选择器找到元素 → `scrollIntoView` → rect 中心 → 合成触摸；无布局盒退化为 DOM `.click()`。**不执行调用方任意 JS**（所有片段固定，参数只经 `JSONObject.quote` 注入）。
8. **端侧 `BrowserStatus` 闭集调整**：`ok | action_failed | session_busy | session_expired | browser_unavailable`——`pool_exhausted` 改名 `session_busy`，删除 `quota_exceeded`，`browser_unavailable` 扩义为「引擎不可用（无宿主 Activity 等）」。
9. **`browser_sessions` 表保留为孤儿**：迁移文件 `011_browser_session.sql` 不删、表不 DROP；代码侧删除 Table 对象与全部读写点，`server/AGENTS.md` 登记。

## 3. 契约（工具 → 引擎，进程内 JSON 形态）

`BrowserActionRequest`（shared）或 takeover 原文 `JSONObject`（参数平铺顶层）→ `BrowserActionResult`：

| 动作 | 实现 |
|------|------|
| `open(url?, wantFrame)` | 建 WebView 会话 → `loadUrl` 等 `onPageFinished`（上限 15s，超时不算失败）→ 可选截帧 |
| `navigate` | 同上 |
| `extract` | 固定 JS：`innerText` 截断 4000 + 枚举 `a, button, input, select, textarea, [role=button]` 前 60 个打标 |
| `click` | index → `[data-polang-el="i"]`；targetText → 首个可见且 `innerText` 包含文本的元素；selector → `querySelector`。`scrollIntoView({block:'center'})` → rect 中心合成触摸（命中链接时等导航开始 ≤5s + 完成 ≤5s 再读 URL）；无盒退化为 `.click()` |
| `type` | 同上定位 → `focus()` + 全选/清空 → `execCommand('insertText')` |
| `screenshot` / `wantFrame` | `captureBitmap`（API<26 回退 `View.draw` 软件绘制）→ JPEG q60 |
| `clickAt` / `drag` | 帧坐标 × (cssW ÷ frameW) → WebView 视图坐标 → 合成 `MotionEvent`（拖拽 10 步插值，16ms 间隔） |
| `typeText` | `execCommand('insertText')` |
| `scroll` | `window.scrollBy(dx, dy)` |
| `key` | 白名单 Enter/Tab/Escape → `dispatchKeyEvent` DOWN/UP |

`errorCode`：`unknown_action` / `missing_target` / `stale_element` / `element_not_found` / `invalid_coords` / `invalid_key` / `extract_failed` / `screenshot_failed` / `no_activity` / `internal`。

### 3.1 推帧

`connect(sessionId)` 把会话加入观看集 → WebView 的 `OnDrawListener` 每次绘制后节流（200ms）→ `post` 截帧 → `Default` 线程 JPEG 编码 → `frameEvents` 推 `BrowserFrameEvent(sessionId, jpeg, seq, 1280, 720)`；`disconnect` 移出观看集即停；`disconnectAll` 清空（VM onCleared）。原生对话框（alert/confirm/prompt）自动 dismiss，`window.open` 弹窗拦截。

## 4. App 端变化

- **装配**：`PoLangApplication` 持有 `browserEngine: WebViewBrowserEngine`（Main 作用域），`BrowserSessionCapability(InAppBrowserTransport(browserEngine))` 注册到编排器；`AppContainer.browserFrameStream = application.browserEngine` → `ChatViewModelDependencies.browserFrameStream` → `BrowserLiveSessionController`。
- **能力层**：`BrowserSessionCapability` 降级文案——`session_busy` 附「已有会话 sessionId=X，先 browser_close」；`browser_unavailable`「内置浏览器暂不可用…改纯文本回答」；删除 quota 分支。
- **工具描述与 prompt 规则**：「云端浏览器」→「手机内置浏览器」；prompt 明示 `[browser_unavailable]` 不重试改纯文本、`[session_busy]` 先 close 再重开。
- **超时层叠**：引擎页面加载上限 15s < registry 内层 25s = dispatch 外层 25s（网关/客户端层退出）。
- **设置页**：无需任何配置。

## 5. 服务端删除清单

- `routes/BrowserRoute.kt`、`browser/{BrowserBridgeClient,BrowserConcurrencyRegistry,BrowserSessionStats}.kt`、`routes/BrowserRouteTest.kt`、`BrowserConcurrencyRegistryTest.kt`。
- `Application.kt` 装配段与 `WebSockets` 插件；`AppConfig` 的 `browserBridgeUrl/Token/browserDailyQuota`；`.env.example` 对应键；`SettingsService.KEY_BROWSER_DAILY`；`Migrations.kt` 的 `browser_daily_quota` 播种；`RateLimiter.peek` 保留（通用工具）。
- 管理后台：`AdminQueries.browserOverview`/`BrowserOverview`、`AdminViews` 概览「Browser sessions」行与设置页「Browser 每日会话配额」字段、`AdminRoutes` 对应参数；`db/Tables.kt` 的 `BrowserSessions` 对象（表物理保留）。
- `server/deploy/nginx/api.polang.net.conf` WS 透传段；`infra/browser-bridge/` 整目录；旧 spec/plan 两份文档。

## 6. 错误处理

| 层 | 故障 | 表现 |
|----|------|------|
| 引擎/页面 | 加载超时（15s）、元素未找到、evaluate 超时（5s） | `action_failed` + `errorCode` + `lastGoodFrame`，卡片定格，LLM 重试或换策略 |
| 引擎会话 | 已有会话 / 会话已销毁 | `session_busy`（附 sessionId）/ `session_expired` |
| 宿主 | 无 Activity（后台冷启） | `browser_unavailable`，纯文本回答 |

原则不变：**browser 能力整体可降级**——任何一环失败退化为普通文本回答，不白屏不卡死。

## 7. 分期与平台

- **M1（本 spec）**：内置引擎 + 装配 + 服务端删除 + 文档同步。Android 首发。
- **iOS**：无浏览器直播卡/客户端实现；跟随时按本契约实现 WKWebView 引擎（`evaluateJavaScript` / `takeSnapshot` / 合成触摸），`BrowserFrameStream` 同形。
- **M2 候选**：接管页直接嵌入真实 WebView（用户可直接交互/登录）；多会话（多 WebView）；页面级登录引导。

## 8. 隐私与安全

- [PRIVACY]：网页内容与帧只在设备内存中，不经任何服务器；卡片帧照旧不进遥测/问题上报。
- 不执行调用方任意 JS；`key` 白名单；弹窗拦截；`allowFileAccess=false`/`allowContentAccess=false`；WebView 不可聚焦不弹 IME。
- CookieManager 随 App 数据持久（清除 App 数据即清空登录态）。

## 9. 测试策略

| 层 | 测试 | 位置 |
|----|------|------|
| 脚本/映射 | `BrowserScriptsTest`：quote 编码、片段无任意 JS、三模式定位、坐标映射、求值解包、key 白名单 | androidApp/src/test |
| 传输 | `InAppBrowserTransportTest`（fake engine）：wire 字段 `index`、takeover 透传、状态闭集透传 | androidApp/src/test |
| 控制器 | `BrowserLiveSessionControllerTest`（帧流接口改名后不变） | androidApp/src/test |
| shared | `BrowserProtocolTest` / `BrowserSessionCapabilityTest`（busy 提示、不可用降级） | shared commonTest |
| 引擎真机 | `WebViewBrowserEngineDeviceTest`（androidTest，不经 LLM）：open→extract→click[0] 跳转→clickAt/scroll/typeText/key→推帧→busy→close→重开 | `connectedDebugAndroidTest` |
| 端到端 | dev-loop 手跑：chat「打开 example.com 并提取正文」→ 直播卡 → 接管页点按/滚动/输入 → close 定格 | 手跑 |
| server | 全量 `./gradlew -p server build`（删除后回归） | server/src/test |

验证门槛：`JITPACK=true ./gradlew :shared:jvmTest` + `:androidApp:testDebugUnitTest`（browser 相关）+ `:androidApp:assembleDebug`；服务端 `./gradlew -p server build`。

## 10. 文档同步（DoD）

- 本 spec 取代旧 `2026-10-06-browser-vnc-live-card-design.md`（已删）；`docs/superpowers/README.md` §6 白名单更新。
- `server/AGENTS.md`（删网关章节/路由表/tree，登记孤儿表）、`shared/AGENTS.md`、`androidApp/AGENTS.md`、`androidApp/.../core/AGENTS.md`（新增 `core/browser/`）、`docs/08-UI-SPECS/screens/chat.yaml` §18 传输说明、`CHAT_CARD_CATALOG.md` §4.8、ADR-015/017/018 退役注记、`CHANGELOG.md`。
