# Chat 回合 Prompt 预算优化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 OpenUI 契约段从"每回合必带"改为"按意图注入"，并按意图收紧 ReAct 轮数上限，让非出卡回合的每次 LLM 调用从 ≈25k prompt token 降到 ≈12k。

**Architecture:** 意图契约表 `ChatIntentContract` 新增 `turnNativeProgram` / `maxLlmRounds` 两个声明字段；路由策略层 `ChatRoutingPolicy.decide` 把它们连同既有工具子集一起放进 `FullAgentLoop`；`RemoteChatEngine.processChatReAct` 按回合经 `runChat` 透传；`KoogChatAgent` 把二者纳入 AIAgent 重建键，并用第三种策略形态（流式开、纠正器关）跑无契约回合。base system prompt、golden 文件、设置关闭路径一字不动。

**Tech Stack:** Kotlin Multiplatform（shared commonMain，Koog 1.3.0 `PoLangReActStrategyConfig` / `AIAgent.builder`），kotlin.test（commonTest），真机 `polang_llm_log.db` 观测。

**Spec:** 设计内嵌于本计划（源自 2026-12-01 真机 `llm_call_log` 诊断：单次调用 25~26k prompt，其中 OpenUI 契约段 ≈12~14k；一句话 = 2~4 次调用，同一轮内相邻调用仅 +130~650，历史不是大头）。上位约束：ADR-015（LLM 管意图、代码管策略）、`docs/03-TECHNICAL-SPECS/CHAT_PROTOCOL_TECH_SPEC.md` §1.3–1.6 / §3.2。

## Global Constraints

- commonMain 禁 `import android.*` / `java.*`；原子类只用 `kotlin.concurrent.*`；时间戳用 `kotlin.time.Clock`（shared/AGENTS.md §5/§6）。
- 构建一律 `JITPACK=true`；Android 侧编译门槛 `:shared:compileAndroidMain`；整体验证门槛 `:shared:assemble`。
- `local_turn_openui_enabled=false` 路径逐字节不变（既有"off 零扰动"不变式）；`chat_system_prompt_golden.txt` / `chat_tool_inventory_golden.txt` 不改。
- 不新增用户可见文案（[I18N]）；不新增依赖。
- `FullAgentLoop` 新字段带默认值：既有调用点（非 chat 路径、既有测试）零改动可编译。
- Koog `maxIterations` 计的是 plan step，换算 ×3（`KOOG_STEPS_PER_LLM_ROUND`），下限 3。

## Review Focus

1. 门控直通 OPEN_QA 但用户其实想看照片（"给我看看最近的"，无相册信号）→ 契约关、全量工具：模型仍可走 `search_media + render_html` 旧路径出 HTML 卡，不得卡死。→ Task 1 钉 `GATED_PASSTHROUGH → openUiContract=false`；Task 4 真机复验。
2. 无契约回合模型仍吐出程序形态文本（`root = …`）→ 无纠正器、无兜底会把未校验程序当文本落库。→ Task 3 `wrapFinalOutput`：契约关但 `looksLikeProgram` 为真时仍过 `ensureValidProgram`；测试钉住。
3. `maxLlmRounds` 收得过紧 → 合法多步流程撞顶变 `AgentLoopStuckException`。→ Task 1 钉每意图数值（最短路径 + 1~2 轮余量）；Task 4 真机跑一次看照片流程。
4. IM/飞书等非 chat 调用方不传 turn → 必须保持完整 turn-native 行为。→ Task 3 `effectiveOpenUiContract(true, null) == true`。
5. 意图交替触发 AIAgent 重建（契约开关进重建键）→ 只影响进程内重建成本，不影响正确性；日志可见。→ 无单测，Task 4 看日志。

---

### Task 1: 意图契约 + 路由策略（纯数据 / 纯函数）

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/ChatIntentContract.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/ChatRoutingPolicy.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/ChatIntentContractTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/ChatRoutingPolicyTest.kt`

**Interfaces:**
- Consumes: 既有 `RoutingResult(path: RoutePath, output: RouterOutput(deliverable, secondary, …))`。
- Produces:
  - `IntentDef(id, uiContract, compositional = false, allowedTools, forbiddenTools = emptyList(), ruleText, turnNativeProgram: Boolean, maxLlmRounds: Int = ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS)`
  - `ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS: Int = 10`（镜像 `RemoteReActAgentConfig.maxIterations` 缺省，两处必须同值）
  - `turnNativeProgram`：VIEW_PHOTOS / REFINE_RESULTS / ANALYZE_STATS / DRAW_CHART / RENDER_RICH_HTML = true；EDIT_IMAGE / MEMORY / NAVIGATE / BROWSE_WEB / SETTINGS / CLEANUP_PHOTOS / OPEN_QA = false
  - `maxLlmRounds`：VIEW_PHOTOS 6、REFINE_RESULTS 5、ANALYZE_STATS 5、DRAW_CHART 5、EDIT_IMAGE 5、RENDER_RICH_HTML 6、MEMORY 5、NAVIGATE 4、BROWSE_WEB 8、SETTINGS 4、CLEANUP_PHOTOS 5、OPEN_QA 10
  - `ChatIntentContract.validate()` 新增违例：`maxLlmRounds !in 1..DEFAULT_MAX_LLM_ROUNDS`
  - `RouteDecision.FullAgentLoop(reason: String, toolNames: Set<String>? = null, openUiContract: Boolean = true, maxLlmRounds: Int = ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS)`
  - `ChatRoutingPolicy.decide(result: RoutingResult): RouteDecision.FullAgentLoop`（签名不变）：
    - 非 LLM 路径（`path !in {LLM_ROUTER, PATTERN_SHORTCUT, BROWSER_SHORTCUT}`）→ `FullAgentLoop("path:${path}", null, openUiContract = path != RoutePath.GATED_PASSTHROUGH, DEFAULT_MAX_LLM_ROUNDS)`
    - `secondary != null` → `FullAgentLoop("secondary:…", null, true, DEFAULT_MAX_LLM_ROUNDS)`
    - 其余 → `FullAgentLoop("intent:${id}", toolSubsetFor(id), def.turnNativeProgram, def.maxLlmRounds)`

- [ ] **Step 1: 写失败测试（ChatIntentContractTest）**

```kotlin
@Test
fun turnNativeProgramOnlyOnCardRenderingIntents() {
    val programIntents = ChatIntentContract.intents.filter { it.turnNativeProgram }.map { it.id }.toSet()
    assertEquals(
        setOf(IntentId.VIEW_PHOTOS, IntentId.REFINE_RESULTS, IntentId.ANALYZE_STATS, IntentId.DRAW_CHART, IntentId.RENDER_RICH_HTML),
        programIntents,
    )
}

@Test
fun maxLlmRoundsWithinRange() {
    assertTrue(ChatIntentContract.validate().isEmpty())
    assertEquals(10, ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS)
}
```

- [ ] **Step 2: 写失败测试（ChatRoutingPolicyTest，沿用文件内既有 `RoutingResult` 构造 helper）**

```kotlin
@Test
fun llmPathCarriesContractAndRoundsFromIntent() {
    val view = ChatRoutingPolicy.decide(routed(IntentId.VIEW_PHOTOS, RoutePath.LLM_ROUTER))
    assertTrue(view.openUiContract); assertEquals(6, view.maxLlmRounds)
    val browse = ChatRoutingPolicy.decide(routed(IntentId.BROWSE_WEB, RoutePath.LLM_ROUTER))
    assertFalse(browse.openUiContract); assertEquals(8, browse.maxLlmRounds)
}

@Test
fun gatedPassthroughDropsContractButDegradedKeepsIt() {
    val gated = ChatRoutingPolicy.decide(routed(IntentId.OPEN_QA, RoutePath.GATED_PASSTHROUGH))
    assertNull(gated.toolNames); assertFalse(gated.openUiContract); assertEquals(10, gated.maxLlmRounds)
    val degraded = ChatRoutingPolicy.decide(routed(IntentId.OPEN_QA, RoutePath.DEGRADED_TIMEOUT))
    assertNull(degraded.toolNames); assertTrue(degraded.openUiContract)
}

@Test
fun secondaryKeepsFullToolsAndContract() {
    val d = ChatRoutingPolicy.decide(routed(IntentId.VIEW_PHOTOS, RoutePath.LLM_ROUTER, secondary = IntentId.DRAW_CHART))
    assertNull(d.toolNames); assertTrue(d.openUiContract); assertEquals(10, d.maxLlmRounds)
}
```

- [ ] **Step 3: 跑两个测试类确认失败**：`JITPACK=true ./gradlew :shared:jvmTest --tests "*ChatIntentContractTest" --tests "*ChatRoutingPolicyTest"` → 编译失败（`turnNativeProgram` / `openUiContract` 未解析）。
- [ ] **Step 4: 实现 `IntentDef` 两字段 + 12 意图取值 + `DEFAULT_MAX_LLM_ROUNDS` + `validate()` 范围检查**（`ChatIntentContract.kt`）。KDoc 写明：`turnNativeProgram` 不可从 `uiContract` 派生（ANALYZE_STATS 是 TEXT_ONLY 但 turn-native 下要出统计卡）。
- [ ] **Step 5: 实现 `FullAgentLoop` 两字段 + `decide()` 三分支**（`ChatRoutingPolicy.kt`）。KDoc 写明门控直通关契约、降级保守开的理由。
- [ ] **Step 6: 跑测试通过**（同 Step 3 命令）。
- [ ] **Step 7: 提交** `git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/ shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/ && git commit -m "feat(intent): 意图契约声明 turnNativeProgram 与 maxLlmRounds，路由策略随工具子集一并下发"`

---

### Task 2: KoogChatAgent 逐轮契约开关、轮数上限与第三策略形态

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/KoogChatAgent.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/KoogChatAgentOpenUiTurnNativeTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/ComposeSystemPromptTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/KoogChatAgentHistoryWiringE2ETest.kt`（仅保证编译 + 可选补一例重建断言）

**Interfaces:**
- Consumes: Task 1 无（本任务只接 Boolean/Int）。
- Produces:
  - `internal fun chatReActStrategyConfig(openUiTurnNative: Boolean, openUiGuard: OpenUiProgramGuard, toolLoopGuard: ToolLoopGuard, openUiContract: Boolean = true): PoLangReActStrategyConfig` —— 三形态：setting off → `PoLangReActStrategyConfig(toolLoopGuard)`（不变）；on ∧ contract → 流式 + `openUiGuard.asCorrector()` + fallback 钩子（不变）；on ∧ ¬contract → `streaming = true, finalOutputCorrector = null, onStreamingFallback = 同一钩子, toolLoopGuard`。
  - `internal fun composeSystemPrompt(snapshot: String?, summaryText: String?, toolSet: ChatToolSetOverride?, skillSection: String?, openUiContract: Boolean = true): String` —— `openUiContract && openUiContractSection.isNotEmpty()` 才追加契约段。
  - `suspend fun runChat(input, traceId, onPartialText, onToolCall, onRoundStarted = {}, toolSetOverride = null, openUiContract: Boolean = config.openUiTurnNative, maxLlmRounds: Int = config.maxIterations, onReasoning = {})`（返回类型不变）。
  - 重建键新增 `builtOpenUiContract: Boolean` 与 `builtMaxLlmRounds: Int`；`buildAgent(systemPrompt, registry, strategyConfig, maxLlmRounds)`；`"Built Koog AIAgent"` 日志追加 `openUiContract=… maxRounds=…`。
  - 类级 `private val strategyConfig` 删除（改为每次 build 求值）。实现前先 grep `KoogReActAgent.kt` 对 `composeSystemPrompt` / `strategyConfig` 的引用——若是它自己的同名私有成员则不动。

- [ ] **Step 1: 写失败测试（KoogChatAgentOpenUiTurnNativeTest）**

```kotlin
@Test
fun turnNativeOnWithoutContractStreamsButDropsCorrector() {
    val guard = OpenUiProgramGuard()
    val loopGuard = ToolLoopGuard()
    val cfg = chatReActStrategyConfig(openUiTurnNative = true, openUiGuard = guard, toolLoopGuard = loopGuard, openUiContract = false)
    assertTrue(cfg.streaming)
    assertNull(cfg.finalOutputCorrector)
    assertNotNull(cfg.onStreamingFallback)
    assertSame(loopGuard, cfg.toolLoopGuard)
}
```

既有 on/off 两形态测试保持不变（默认参数 `openUiContract = true` 零扰动）。

- [ ] **Step 2: 写失败测试（ComposeSystemPromptTest）**：agent 以 `openUiTurnNative = true` 构造、契约段非空；`composeSystemPrompt(null, null, null, null, openUiContract = false)` 的结果 **不含** `"root ="` 与 `OpenUiTurnNativeContract` 身份行，且等于 `composeChatSystemPrompt(config.systemPrompt, null, null, null)`。

- [ ] **Step 3: 跑两类确认失败**：`JITPACK=true ./gradlew :shared:jvmTest --tests "*KoogChatAgentOpenUiTurnNativeTest" --tests "*ComposeSystemPromptTest"`。
- [ ] **Step 4: 实现三形态策略工厂**（`chatReActStrategyConfig`）；fallback 钩子抽成局部 lambda 供两分支共用。
- [ ] **Step 5: 实现逐轮覆写**：删类级 `strategyConfig`；`runChat` 加两参数并透传到 `agent(...)`；`agent()` 重建键加两字段；`buildAgent` 接 `strategyConfig` 与 `maxLlmRounds`；`composeSystemPrompt` 加 `openUiContract`；日志补字段。
- [ ] **Step 6: 跑全部 KoogChatAgent 相关测试通过**：`--tests "*KoogChatAgent*" --tests "*ComposeSystemPromptTest"`（含 HistoryWiringE2E / StreamingRecord）。
- [ ] **Step 7: 提交** `git commit -am "feat(chat-agent): OpenUI 契约与 LLM 轮数上限按回合覆写并进重建键，新增流式无纠正器策略形态"`

---

### Task 3: RemoteChatEngine 接线、终稿兜底口径、文档同步

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/RemoteChatEngine.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/RemoteChatEngineTest.kt`（或 `RemoteChatEngineToolSubsetTest.kt`，放在已有 companion 纯函数测试的那个文件）
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_PROTOCOL_TECH_SPEC.md`（§1.3 / §1.4 / §1.6）
- Modify: `shared/AGENTS.md`（§2 `inference/remote/` 行的 `KoogChatAgent` 与 `RemoteChatEngine` 条目、`intent/` 行的 `ChatRoutingPolicy` 条目）

**Interfaces:**
- Consumes: Task 1 `FullAgentLoop(reason, toolNames, openUiContract, maxLlmRounds)`；Task 2 `runChat(..., openUiContract, maxLlmRounds)`。
- Produces:
  - `private suspend fun routeTurn(input: String, agentContext: AgentContext): RouteDecision.FullAgentLoop`（替代 `routeForToolSubset`，返回整个决策）。
  - `streamChatReAct(input, agentContext, onEvent, turn: RouteDecision.FullAgentLoop)`。
  - `processChatReAct(input, sessionId, timeoutMs = 120_000L, traceId = null, persona = DEFAULT, replyLanguage = SIMPLIFIED_CHINESE, onEvent = null, turn: RouteDecision.FullAgentLoop? = null)`（原 `toolNames: Set<String>?` 参数移除；null = 全量工具 + 契约随设置 + 10 轮）。
  - `internal fun effectiveOpenUiContract(settingOn: Boolean, turn: RouteDecision.FullAgentLoop?): Boolean = settingOn && (turn?.openUiContract ?: true)`（companion，纯函数）。
  - `internal fun wrapFinalOutput(summary: String, enabled: Boolean, language: ReplyLanguage): String`：`enabled` → `ensureValidProgram`；`!enabled` 且 `OpenUiProgramSummary.looksLikeProgram(summary)` → 仍 `ensureValidProgram`（无纠正器回合的防御归一）；否则原样。
  - `processChatReAct` debug 日志追加 `openUiContract=… maxRounds=…`。

- [ ] **Step 1: 写失败测试（companion 纯函数）**

```kotlin
@Test
fun effectiveContractDefaultsToSettingWhenNoTurn() {
    assertTrue(RemoteChatEngine.effectiveOpenUiContract(settingOn = true, turn = null))
    assertFalse(RemoteChatEngine.effectiveOpenUiContract(settingOn = false, turn = null))
    assertFalse(RemoteChatEngine.effectiveOpenUiContract(true, RouteDecision.FullAgentLoop("intent:BROWSE_WEB", null, openUiContract = false)))
}

@Test
fun wrapFinalOutputNormalizesProgramShapeEvenWhenContractOff() {
    val raw = "// summary: x\nroot = Markdown(\"hi\")"
    val out = RemoteChatEngine.wrapFinalOutput(raw, enabled = false, language = ReplyLanguage.SIMPLIFIED_CHINESE)
    assertTrue(out.startsWith("// summary:"))
    assertEquals(raw, RemoteChatEngine.wrapFinalOutput("plain text", enabled = false, language = ReplyLanguage.SIMPLIFIED_CHINESE))
}
```

（`looksLikeProgram` 对 `"plain text"` 为 false，对 `root = …` 为 true；断言 `enabled=false` 时程序形态仍过归一——以 `OpenUiLayoutNormalizer.normalize` 对该输入的不动点为前提，若 normalize 改写文本则改断言为 `assertTrue(out.contains("root ="))`。）

- [ ] **Step 2: 跑确认失败**：`--tests "*RemoteChatEngine*"`。
- [ ] **Step 3: 实现接线**：`routeForToolSubset` → `routeTurn`；`streamChat` / `streamChatReAct` / `processChatReAct` 改传 `turn`；`val openUiContract = effectiveOpenUiContract(openUiTurnNative, turn)`；`runChat(..., openUiContract = openUiContract, maxLlmRounds = turn?.maxLlmRounds ?: agentMaxRounds)`（`agentMaxRounds` 取 `KoogChatAgent` 暴露的 `config.maxIterations`——若 config 不公开则给 `KoogChatAgent` 加 `val defaultMaxLlmRounds: Int` 只读属性）；`wrapFinalOutput(summary, openUiContract, replyLanguage)`。
- [ ] **Step 4: 文档同步**：CHAT_PROTOCOL §1.3 增"契约按意图注入"小节（取值表 + 门控/降级规则）；§1.4 工具裁剪段补 `maxLlmRounds`；§1.6 终止条件第 2 条改为"按意图 maxIterations（×3 步），兜底 10"；`shared/AGENTS.md` 对应三处条目追加 2026-12-02 说明。
- [ ] **Step 5: 跑 `JITPACK=true ./gradlew :shared:jvmTest`（全量，含 golden）通过**。
- [ ] **Step 6: 提交** `git commit -am "feat(chat): 路由决策携带契约开关与轮数上限贯通 RemoteChatEngine，无契约回合终稿程序形态仍归一；同步协议文档"`

---

### Task 4: 编译门槛 + 真机端到端验证

**Files:** 无源码改动；产物不入库。

- [ ] **Step 1: 编译门槛**：`JITPACK=true ./gradlew :shared:compileAndroidMain :shared:assemble` → BUILD SUCCESSFUL。
- [ ] **Step 2: 装 debug 包**：`JITPACK=true ./gradlew :androidApp:assembleDebug` → `adb install -r <apk>`（同 debug 签名，数据不丢）。
- [ ] **Step 3: 真机发两条消息**（ui-driver）：A = "你好，讲个冷笑话"（预期门控直通 OPEN_QA，契约关）；B = "找上个月拍的照片"（预期 pattern 捷径 VIEW_PHOTOS，契约开）。
- [ ] **Step 4: 拉 `polang_llm_log.db`（含 -wal/-shm）**，按 traceId 聚合：A 每次 `promptTokens` ≤ 16k 且 `requestJson` 不含 `root =` / `FollowupBar`；B 仍含契约且 ≈25k；A 终稿为文本气泡、B 出卡。
- [ ] **Step 5: 删除 /tmp 库副本**；记录前后数值到交付说明。
