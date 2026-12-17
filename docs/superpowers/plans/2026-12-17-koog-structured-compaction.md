# Koog Structured Compaction Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Produce typed `CompactionSlots` through Koog Structured Output on both client and server.

**Architecture:** Change the shared SummaryGenerator boundary from String to CompactionSlots. Both production generators delegate schema creation and decoding to Koog; compaction consumers only merge validated domain objects.

**Tech Stack:** Kotlin Multiplatform, Koog 1.3.0, kotlinx.serialization, kotlin.test, server Ktor/JVM tests

---

### Task 1: Move SummaryGenerator to typed slots

**Files:**
- Modify `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/SessionCompactor.kt`
- Modify `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/SessionCompaction.kt`
- Modify `server/src/main/kotlin/com/mamba/picme/server/agent/AgentCondenser.kt`
- Modify `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/SessionCompactorTest.kt`
- Modify `server/src/test/kotlin/com/mamba/picme/server/agent/AgentCondenserTest.kt`

- [ ] **Step 1: Change tests first**

Change fake generators to return slot objects:

```kotlin
private class FakeSummaryGenerator(
    var output: CompactionSlots = CompactionSlots(),
    var fail: Boolean = false,
) : SummaryGenerator {
    override suspend fun generate(promptText: String): CompactionSlots {
        if (fail) throw RuntimeException("simulated LLM failure")
        return output
    }
}
```

Replace JSON output fixtures with `CompactionSlots(intent=..., decisions=...)`; replace the free-text fallback test with the existing failure-skips requirement. Remove parseSlots tests from SessionCompactionTest while retaining merge/render/persistence tests.

- [ ] **Step 2: Verify RED**

Run:

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*SessionComp*'
JITPACK=true ./gradlew -p server test --tests '*AgentCondenserTest'
```

Expected: compilation fails until the interface and consumers are migrated.

- [ ] **Step 3: Change the interface and consumers**

Use:

```kotlin
fun interface SummaryGenerator {
    suspend fun generate(promptText: String): CompactionSlots
}
```

In both consumers replace parseSlots calls with:

```kotlin
val newSlots = generator.generate(promptText)
val merged = previous?.slots?.merge(newSlots) ?: newSlots
```

Annotate CompactionSlots fields with `@property:LLMDescription`, remove parseSlots and its Json instance. Do not change SessionCompaction encoding.

- [ ] **Step 4: Verify compilation remains RED only in production generators**

Expected unresolved return-type mismatches in `SummaryGeneratorViaExecutor` and `SummaryGeneratorViaBuiltExecutor`; no changes to merge semantics.

### Task 2: Adopt executeStructured in both production generators

**Files:**
- Modify `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/SummaryGeneratorViaExecutor.kt`
- Modify `server/src/main/kotlin/com/mamba/picme/server/agent/SummaryGeneratorViaBuiltExecutor.kt`
- Create `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/SummaryGeneratorViaExecutorTest.kt`
- Create `server/src/test/kotlin/com/mamba/picme/server/agent/SummaryGeneratorViaBuiltExecutorTest.kt`

- [ ] **Step 1: Add failing fake-executor tests**

Each fake records the outgoing Prompt and returns a queued Message.Assistant. Assert valid JSON produces the expected CompactionSlots, the outgoing prompt contains `NEXT MESSAGE OUTPUT FORMAT` and `CompactionSlots`, params remain temperature=0/maxTokens=512, and malformed JSON fails instead of returning free text.

Client bundle construction:

```kotlin
RemoteModelFactory.KoogExecutorBundle(
    executor = fake,
    model = LLModel(LLMProvider.OpenAI, "summary-test", listOf(LLMCapability.Completion)),
    baseParams = LLMParams(),
)
```

Server wraps the same fake in `AgentExecutorFactory.BuiltExecutor(fake, model, LLMParams())`.

- [ ] **Step 2: Run new tests and verify RED**

Expected: production still calls raw execute and returns String, so compilation or type assertions fail.

- [ ] **Step 3: Implement structured generation**

Both generators call:

```kotlin
val result = executor.executeStructured<CompactionSlots>(prompt = summaryPrompt, model = model)
val response = result.getOrNull()
val error = result.exceptionOrNull()
if (error != null) throw IllegalStateException("Structured summary generation failed", error)
return response?.data ?: error("Structured summary response missing")
```

The client records the raw `response.message.textContent()` for successful DEBUG diagnostics and records failures before throwing. The server preserves its no-llm_call_log behavior.

- [ ] **Step 4: Run focused tests and verify GREEN**

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*SessionComp*' --tests '*SummaryGeneratorViaExecutorTest'
JITPACK=true ./gradlew -p server test --tests '*AgentCondenserTest' --tests '*SummaryGeneratorViaBuiltExecutorTest'
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add shared server
git commit -m "feat: use Koog structured output for rolling summaries"
```

### Task 3: Verify and deliver

- [ ] **Step 1: Synchronize documents**

Update shared/server AGENTS.md and the layered-memory spec to describe typed Structured Output and failure-skips semantics. Preserve the historical free-text read compatibility note in AgentProjection.

- [ ] **Step 2: Run full verification**

```bash
python3 scripts/check_doc_sync.py
JITPACK=true ./gradlew :shared:jvmTest :shared:assemble :shared:iosX64Test
JITPACK=true ./gradlew -p server test
```

Expected: all BUILD SUCCESSFUL; run the combined shared command without a fixed background timeout because the initial iOS framework build can exceed 10 minutes.

- [ ] **Step 3: Clean process documents and commit delivery**

Remove this spec/plan and their README index entries. Verify final `git diff main --stat` contains only production code, tests and living documents, then commit:

```bash
git add -u
git commit -m "docs: record structured rolling summaries"
```
