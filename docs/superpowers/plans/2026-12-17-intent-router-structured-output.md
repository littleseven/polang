# IntentRouter Koog Structured Output Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Migrate IntentRouter from raw text execution and manual JSON extraction to Koog 1.3.0 Structured Output without changing routing semantics.

**Architecture:** Keep IntentRouter outside the agent graph and call `PromptExecutor.executeStructured<RouterOutputDto>` directly. Split DTO-to-domain validation from transport, retain all deterministic routing policy, timeout, retry, cancellation, audit and degradation behavior.

**Tech Stack:** Kotlin Multiplatform, Koog 1.3.0 Structured Output, kotlinx.serialization, kotlinx-coroutines-test, kotlin.test

---

## File map

- Modify `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/IntentRouter.kt`: DTO schema annotations, DTO validation, structured executor call and response logging.
- Modify `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterCoreTest.kt`: DTO validation contract tests.
- Modify `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterTest.kt`: fake-executor end-to-end route tests and request assertions.
- Modify `docs/02-ARCHITECTURE/ADR/ADR-015-intent-routing-contract.md`: record Structured Output as the implementation mechanism.
- Modify `shared/AGENTS.md`: synchronize the IntentRouter implementation description.
- Modify `docs/superpowers/README.md`: index this plan while active; remove both process documents at delivery.

### Task 1: DTO validation separated from transport

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/IntentRouter.kt:200-230,313-326`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterCoreTest.kt:131-170`

- [ ] **Step 1: Write failing DTO validation tests**

Replace raw-string parser cases with direct DTO validation cases, including valid optional fields and rejection of invalid values:

```kotlin
@Test
fun `RouterOutputDto validates and maps to domain output`() {
    val valid = RouterOutputDto(
        deliverable = "VIEW_PHOTOS",
        confidence = 0.95,
        isRefinement = false,
        secondary = null,
        person = " 儿子 ",
        fromMs = null,
        toMs = null,
        label = null,
        constraint = null,
        hasFace = true,
    ).toRouterOutputOrNull()

    assertNotNull(valid)
    assertEquals(IntentId.VIEW_PHOTOS, valid.deliverable)
    assertEquals("儿子", valid.person)
    assertEquals(true, valid.hasFace)

    listOf(
        RouterOutputDto(deliverable = "FLY_TO_MOON", confidence = 0.9),
        RouterOutputDto(deliverable = "VIEW_PHOTOS", confidence = 0.9, secondary = "DRAW_CHRT"),
        RouterOutputDto(deliverable = "OPEN_QA", confidence = 1.5),
        RouterOutputDto(deliverable = "OPEN_QA", confidence = -0.1),
        RouterOutputDto(deliverable = "OPEN_QA", confidence = null),
    ).forEach { dto ->
        assertNull(dto.toRouterOutputOrNull(), "应拒绝非法 DTO: $dto")
    }
}
```

- [ ] **Step 2: Run the test and verify RED**

Run:

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*IntentRouterCoreTest'
```

Expected: compilation fails because `toRouterOutputOrNull` does not exist.

- [ ] **Step 3: Implement DTO annotations and deterministic mapping**

Add `@SerialName("IntentRouterOutput")` and field-level `@LLMDescription` annotations to `RouterOutputDto`. Implement this mapping in `IntentRouterCore`:

```kotlin
internal fun RouterOutputDto.toRouterOutputOrNull(): RouterOutput? {
    val intent = runCatching { IntentId.valueOf(deliverable) }.getOrNull() ?: return null
    val secondaryIntent = secondary?.let { value ->
        runCatching { IntentId.valueOf(value) }.getOrNull() ?: return null
    }
    val score = confidence
    if (score == null || score !in 0.0..1.0) return null
    return RouterOutput(
        deliverable = intent,
        confidence = score,
        isRefinement = isRefinement ?: false,
        secondary = secondaryIntent,
        person = person?.trim()?.ifEmpty { null },
        fromMs = fromMs,
        toMs = toMs,
        label = label?.trim()?.ifEmpty { null },
        constraint = constraint?.trim()?.ifEmpty { null },
        hasFace = hasFace,
    )
}
```

Remove the production dependency on hand-written JSON substring extraction; keep `Json { ignoreUnknownKeys = true }` only if the Koog structure configuration needs it for compatibility.

- [ ] **Step 4: Run tests and verify GREEN**

Run:

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*IntentRouterCoreTest'
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/IntentRouter.kt shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterCoreTest.kt
git commit -m "refactor: validate intent router DTO explicitly"
```

### Task 2: Migrate production routing to executeStructured

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/IntentRouter.kt:384-468`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterTest.kt`

- [ ] **Step 1: Add failing fake-executor route tests**

Create a `PromptExecutor` fake whose `execute` records `Prompt`, `LLModel` and `ToolDescriptor` list and returns queued assistant text:

```kotlin
private data class RecordedRequest(
    val prompt: Prompt,
    val model: LLModel,
    val tools: List<ToolDescriptor>,
)

private class RecordingPromptExecutor(vararg responses: String) : PromptExecutor() {
    private val responses = responses.toList()
    val requests = mutableListOf<RecordedRequest>()

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        requests += RecordedRequest(prompt, model, tools)
        return Message.Assistant(responses[requests.lastIndex], ResponseMetaInfo.Empty)
    }

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Flow<StreamFrame> = throw UnsupportedOperationException()

    override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
        throw UnsupportedOperationException()

    override fun close() = Unit
}
```

Build the bundle without network:

```kotlin
private fun bundle(executor: PromptExecutor): RemoteModelFactory.KoogExecutorBundle =
    RemoteModelFactory.KoogExecutorBundle(
        executor = executor,
        model = LLModel(LLMProvider.OpenAI, "router-test", listOf(LLMCapability.Completion)),
        baseParams = LLMParams(),
    )
```

Add these route-level tests using a gated query such as `帮我分析一下去年照片的构图风格`:

```kotlin
@Test
fun `structured response routes and preserves request contract`() = runTest {
    val executor = RecordingPromptExecutor(
        """{"deliverable":"ANALYZE_STATS","confidence":0.92,"isRefinement":false}""",
    )
    val result = IntentRouter { bundle(executor) }.route(
        "帮我分析一下去年照片的构图风格", CompactChatState(null, false), "2026-12-17", null,
    )

    assertEquals(RoutePath.LLM_ROUTER, result.path)
    assertEquals(IntentId.ANALYZE_STATS, result.output.deliverable)
    assertEquals(1, executor.requests.size)
    assertEquals(0.0, executor.requests.single().prompt.params.temperature)
    assertEquals(256, executor.requests.single().prompt.params.maxTokens)
    assertTrue(executor.requests.single().tools.isEmpty())
    val outbound = executor.requests.single().prompt.messages.joinToString("\n") { it.textContent() }
    assertTrue(outbound.contains("deliverable"))
    assertTrue(outbound.contains("confidence"))
}

@Test
fun `invalid structured output retries once then degrades`() = runTest {
    val executor = RecordingPromptExecutor("not-json", "still-not-json")
    val result = IntentRouter { bundle(executor) }.route(
        "帮我分析一下去年照片的构图风格", CompactChatState(null, false), "2026-12-17", null,
    )
    assertEquals(RoutePath.DEGRADED_SCHEMA, result.path)
    assertEquals(2, executor.requests.size)
}

@Test
fun `first invalid structured response can retry successfully`() = runTest {
    val executor = RecordingPromptExecutor(
        "not-json",
        """{"deliverable":"OPEN_QA","confidence":0.9}""",
    )
    val result = IntentRouter { bundle(executor) }.route(
        "帮我分析一下去年照片的构图风格", CompactChatState(null, false), "2026-12-17", null,
    )
    assertEquals(RoutePath.LLM_ROUTER, result.path)
    assertEquals(2, executor.requests.size)
}
```

The fake must also implement `executeStreaming`, `moderate`, and `close` following `KoogChatAgentHistoryWiringE2ETest.RecordingPromptExecutor`.

- [ ] **Step 2: Run route tests and verify RED**

Run:

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*IntentRouterTest'
```

Expected: new tests fail because the production route still performs raw `execute` and lacks Koog structure constraints.

- [ ] **Step 3: Replace raw execution with Koog Structured Output**

Import `ai.koog.prompt.executor.model.executeStructured`. Build the same prompt and call:

```kotlin
val structured = bundle.executor.executeStructured<RouterOutputDto>(
    prompt = routerPrompt,
    model = bundle.model,
)
val dto = structured.getOrNull()
val output = dto?.data?.toRouterOutputOrNull()
```

Return a small internal result containing the validated `RouterOutput`, diagnostic text and failure. Diagnostic text comes from `structured.getOrNull()?.message?.textContent()`; if absent, encode the validated DTO. A missing DTO or failed semantic validation follows the existing schema-failure branch. Preserve the existing two-attempt loop, timeout classification and low-confidence handling.

Remove the old text extraction from `Message.Assistant.parts` and the old raw JSON parsing call. Keep `recordRouterCall` at the same success/failure boundaries.

- [ ] **Step 4: Run focused tests and verify GREEN**

Run:

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*IntentRouter*'
```

Expected: `BUILD SUCCESSFUL`, including existing shortcut and no-executor tests.

- [ ] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/IntentRouter.kt shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterTest.kt
git commit -m "feat: use Koog structured output for intent routing"
```

### Task 3: Full verification, living documentation and process cleanup

**Files:**
- Modify: `docs/02-ARCHITECTURE/ADR/ADR-015-intent-routing-contract.md`
- Modify: `shared/AGENTS.md`
- Modify: `docs/superpowers/README.md`
- Delete: `docs/superpowers/specs/2026-12-17-intent-router-structured-output-design.md`
- Delete: `docs/superpowers/plans/2026-12-17-intent-router-structured-output.md`

- [ ] **Step 1: Run the complete shared JVM suite**

Run:

```bash
JITPACK=true ./gradlew :shared:jvmTest
```

Expected: `BUILD SUCCESSFUL`; do not treat unrelated existing compiler warnings as failures.

- [ ] **Step 2: Run all shared targets compilation**

Run:

```bash
JITPACK=true ./gradlew :shared:assemble
```

Expected: `BUILD SUCCESSFUL`, proving Android, JVM and iOS metadata compilation.

- [ ] **Step 3: Run iOS tests when supported by the host**

Run:

```bash
JITPACK=true ./gradlew :shared:iosX64Test
```

Expected: `BUILD SUCCESSFUL` on a supported macOS host; if the host architecture disables this task, report that limitation rather than claiming iOS verification.

- [ ] **Step 4: Synchronize living documents**

In ADR-015 and `shared/AGENTS.md`, state that LLM classification uses Koog `executeStructured`, with deterministic DTO validation, one retry, 3-second timeout and existing degradation. Remove statements implying that production still uses raw `execute` and hand-written JSON extraction.

- [ ] **Step 5: Remove process documents and their active index**

Delete this spec and plan, remove their entries from `docs/superpowers/README.md`, and restore the specs/plans counts to their pre-task values. Do not modify unrelated active entries.

- [ ] **Step 6: Review the final diff and repository state**

Run:

```bash
git diff --check
git status --short
git diff main...HEAD --stat
```

Expected: only IntentRouter, its tests, ADR-015 and `shared/AGENTS.md` remain as delivered changes; no build outputs or process documents are tracked.

- [ ] **Step 7: Commit delivery**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/intent/IntentRouter.kt shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterCoreTest.kt shared/src/commonTest/kotlin/com/mamba/picme/agent/core/intent/IntentRouterTest.kt shared/AGENTS.md docs/02-ARCHITECTURE/ADR/ADR-015-intent-routing-contract.md docs/superpowers/README.md docs/superpowers/specs/2026-12-17-intent-router-structured-output-design.md docs/superpowers/plans/2026-12-17-intent-router-structured-output.md
git commit -m "docs: record structured intent routing"
```
