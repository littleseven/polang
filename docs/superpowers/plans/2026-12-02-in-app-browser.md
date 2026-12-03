# 手机端内置浏览器（App 内 WebView）· 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 删除云端浏览器链路（picme-server `/v1/browser/*` + xuxing Node bridge），App 浏览器工具改为手机本机内置 WebView 执行。

**Architecture:** 新 `androidApp/core/browser/`：`WebViewBrowserEngine`（单会话 WebView，density=160、1280×720、挂 Activity content 最底层被 UI 遮盖、软件绘制截帧、定时推帧）实现 `BrowserEngine` + `BrowserFrameStream`；`InAppBrowserTransport` 实现 shared `BrowserTransport`；`BrowserScripts` 固定 JS 片段。直播卡/接管 UI 只把帧流依赖类型从 WS 客户端换成 `BrowserFrameStream`。服务端浏览器网关整删。

**Tech Stack:** Kotlin / android.webkit.WebView / Coroutines（Main.immediate + Mutex）/ Compose（既有 UI）/ Ktor server（删除）。

**Spec:** `docs/superpowers/specs/2026-12-02-in-app-browser-design.md`

**工作区:** `.worktrees/local-browser-use`（分支 `feat/local-browser-use-bridge`）。所有路径相对该目录。不提交 git（用户未要求）。

> 同日修订记录：初版按「电脑侧 browser-use 桥接」实施过一版（Python 包 + HTTP/WS 客户端 + 设置页桥接地址），用户澄清「browser use 指手机端」后整体作废并删除；本计划即修正后的终态。

---

## Task 1: 服务端删除（已完成）

- Delete `server/.../routes/BrowserRoute.kt`、`server/.../browser/`、两份测试、`infra/browser-bridge/`
- Modify `Application.kt`（装配 + WebSockets 插件）、`AppConfig`、`SettingsService`（去 browserDailyQuota）、`Tables.kt`/`Migrations.kt`（去 BrowserSessions 对象与播种，表保留）、`Admin{Queries,Routes,Views}.kt`、`.env.example`、`build.gradle.kts`（WS 依赖）、`deploy/nginx/api.polang.net.conf`、`AuthRoute`/`AgentRoundGate` 注释
- Modify tests：`CosServicePublicUrlTest`、`SettingsServiceTest`、`MigrationsSettingsTest`（2 行）、`AdminQueriesTest`、`AdminRoutesTest`、`AdminChannelsRoutesTest`、`AdminViewsTest`
- Verify `./gradlew -p server build` → 722 测试通过

## Task 2: shared 协议与文案

- Modify `domain/browser/BrowserProtocol.kt`：`SESSION_BUSY` 取代 `POOL_EXHAUSTED`、删 `QUOTA_EXCEEDED`、KDoc 改内置引擎
- Modify `agent/core/capability/BrowserSessionCapability.kt`：description「内置浏览器」；`degradation(status, reason, busySessionId)`——busy 附 sessionId 提示 close、unavailable「内置浏览器暂不可用…纯文本回答」
- Modify `ChatToolService.kt` 七 @Tool 描述、`ChatPromptRules.kt` browser_rules、`AgentCommands.kt`/`TurnPartsReducer.kt`/`MessagePart.kt`/`CommandExecutor.kt`/`CapabilityRegistry.kt` KDoc
- Modify tests `BrowserProtocolTest`（session_busy 解码）、`BrowserSessionCapabilityTest`（busy 提示 + 引擎不可用）
- `POLANG_WRITE_GOLDEN=1 JITPACK=true ./gradlew :shared:jvmTest --tests "*ChatSystemPromptGoldenTest*" --tests "*ToolPromptDeterminismTest*"` 再生 golden；随后 `JITPACK=true ./gradlew :shared:jvmTest` 全量

## Task 3: 内置浏览器引擎（androidApp `core/browser/`）

- Create `BrowserScripts.kt`：`quote`（`JSONObject.quote`）、`extractJs`、`locateJs`、`jsClickJs`、`focusClearJs`、`insertTextJs`、`scrollByJs`、`VIEWPORT_JS`、`frameToCss`、`unwrapEvaluate`（`JSONTokener`）、`KEY_WHITELIST`
- Create `BrowserEngine.kt`：`internal interface BrowserEngine { open/act/frame/close }`、`BrowserFrameEvent`/`BrowserDisconnectEvent`、`interface BrowserFrameStream { frameEvents/disconnectEvents/connectedSessions/connect/disconnect/disconnectAll }`
- Create `WebViewBrowserEngine.kt`：`@MainThread`，构造 `(activityProvider, scope, clock, navTimeoutMs=15s, idleTimeoutMs=120s, hardCapMs=10min, frameIntervalMs=250ms)`
  - 会话：`WebView(createConfigurationContext(densityDpi=160))`，JS/DOM storage 开，file/content access 关，zoom 关，桌面 UA，`isFocusable=false`，`LAYER_TYPE_SOFTWARE`，`LayoutParams(1280,720)`，`addView(content, 0)`；`WebViewClient`（onPageFinished 完成 pageLoad）、`WebChromeClient`（对话框 dismiss、弹窗拦截）
  - 动作串行（`Mutex`）：navigate / click（定位→rect 中心合成触摸，无盒退 `.click()`）/ type（focusClear→insertText）/ extract / screenshot / clickAt / typeText / scroll / drag（10 步）/ key（白名单→dispatchKeyEvent）
  - 截帧：`Bitmap.createBitmap(view.width, view.height)` + `view.draw(Canvas)`；非 1280×720 时缩放；JPEG q60 在 `Dispatchers.Default`
  - 推帧泵：`connect` 启动 `scope.launch { while (watched.isNotEmpty()) { pump; delay(interval) } }`
  - reap：30s 巡检，空闲/硬上限销毁
- Create `InAppBrowserTransport.kt`：`BrowserTransport` + `rawAction(sessionId, JSONObject)`

## Task 4: 装配与 UI 接缝

- Modify `PoLangApplication.kt`：`browserEngine: WebViewBrowserEngine` lazy（`{ currentActivity }`，`SupervisorJob() + Main.immediate`）；`registerCapability(BrowserSessionCapability(InAppBrowserTransport(browserEngine)))`
- Modify `di/AppContainer.kt`：`browserFrameStream: BrowserFrameStream` = `application.browserEngine`；传入 `ChatViewModelDependencies`
- Modify `ChatViewModelDependencies.kt`：`browserFrameStream: BrowserFrameStream? = null`（原 `browserWebSocketClient`）
- Modify `ChatViewModel.kt`：字段/`browserStreamConnected`/控制器构造改名
- Modify `BrowserLiveSessionController.kt`：参数类型 `BrowserFrameStream?`，`transport as? InAppBrowserTransport`，注释去 WS/bridge 措辞
- Delete `data/remote/browser/*`（HTTP/WS 客户端）、设置页桥接区块/字符串/DataStore 键

## Task 5: 测试

- Create `core/browser/BrowserScriptsTest.kt`（quote/片段/映射/解包/白名单）
- Create `core/browser/InAppBrowserTransportTest.kt`（fake engine：委派、wire 字段、透传、状态闭集）
- Modify `BrowserLiveSessionControllerTest.kt`（`browserFrameStream = null`）
- Create `androidTest/.../core/browser/WebViewBrowserEngineDeviceTest.kt`（真机冒烟：open/extract/click/takeover/推帧/busy/close/重开）
- Verify `./gradlew :androidApp:testDebugUnitTest --tests '*core.browser*' --tests '*Browser*'`、`:androidApp:assembleDebug`、`:androidApp:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.mamba.picme.core.browser.WebViewBrowserEngineDeviceTest`

## Task 6: 文档

- Spec：`docs/superpowers/specs/2026-12-02-in-app-browser-design.md`（取代 10-06 browser-vnc spec，已删）
- `docs/superpowers/README.md` §6 白名单；`server/AGENTS.md`/`shared/AGENTS.md`/`androidApp/AGENTS.md`/`androidApp/.../core/AGENTS.md`（新增 core/browser 段）；`docs/08-UI-SPECS/screens/chat.yaml` §18；`CHAT_CARD_CATALOG.md` §4.8；`CHAT_PROTOCOL_TECH_SPEC.md`；ADR-015/017/018 注记；`OVERSEAS_SERVER_DEPLOYMENT.md`；`CHANGELOG.md`
- `python3 scripts/check_doc_sync.py` → 通过
