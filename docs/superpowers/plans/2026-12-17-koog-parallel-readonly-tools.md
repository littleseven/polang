# Koog Parallel Read-Only Tools Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Execute eligible independent read-only Chat tool calls through Koog's native parallel node without weakening existing ordering and control edges.

**Architecture:** Add an opt-in `parallelReadOnlyTools` set to the shared strategy config. Route qualifying `ToolCalls` to a parallel `nodeExecuteTools` before the sequential fallback, and attach identical result edges to both nodes.

**Tech Stack:** Kotlin Multiplatform, Koog 1.3.0 graph DSL, kotlin.test

---

### Task 1: Add and test the parallel-call policy

**Files:**
- Create `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/ParallelToolCallPolicy.kt`
- Create `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/ParallelToolCallPolicyTest.kt`

- [ ] **Step 1: Write failing policy tests**

Construct `ToolCalls` using `MessagePart.Tool.Call(id, tool, args="{}")`. Cover empty/single calls, two eligible calls, mixed write calls, unknown tools and MCP names. Expected eligible only when call count is at least two and every name is in the allowed set.

- [ ] **Step 2: Verify RED**

Run `JITPACK=true ./gradlew :shared:jvmTest --tests '*ParallelToolCallPolicyTest'`; expected unresolved policy symbol.

- [ ] **Step 3: Implement the minimal policy**

```kotlin
internal object ParallelToolCallPolicy {
    val CHAT_READ_ONLY_TOOLS = setOf(
        "get_gallery_summary", "recall_memory", "recall_chat_history",
        "list_person_relations", "query_tag_scan_status", "get_storage_story", "web_search",
    )

    fun canParallelize(calls: ToolCalls, allowedTools: Set<String>): Boolean =
        allowedTools.isNotEmpty() && calls.toolCalls.size >= 2 &&
            calls.toolCalls.all { call -> call.tool in allowedTools }
}
```

- [ ] **Step 4: Verify GREEN and commit**

Run the focused test, then commit the policy and tests.

### Task 2: Wire parallel nodes into all strategy variants

**Files:**
- Modify `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/KoogReActStrategy.kt`
- Modify `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/koog/KoogChatAgent.kt`
- Modify `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/koog/PoLangReActStrategyTest.kt`

- [ ] **Step 1: Add failing graph tests**

For builtin, plain streaming and guarded strategies, build with `parallelReadOnlyTools=ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS`. Assert the first tool-call edge targets a node named `executeParallelTools`, the next targets the sequential node, and the parallel node retains loop-guard/fallback edges. Assert default strategies have no parallel route.

- [ ] **Step 2: Verify RED**

Run `JITPACK=true ./gradlew :shared:jvmTest --tests '*PoLangReActStrategyTest'`; expected missing config field or absent parallel route.

- [ ] **Step 3: Implement opt-in graph routing**

Add `parallelReadOnlyTools: Set<String> = emptySet()` to the config. In each strategy:

```kotlin
val nodeExecuteTool by nodeExecuteTools()
if (config.parallelReadOnlyTools.isNotEmpty()) {
    val nodeExecuteParallelTool by nodeExecuteTools("executeParallelTools", parallel = true)
    edge(
        source forwardTo nodeExecuteParallelTool
            onToolCalls { true }
            onCondition { calls -> ParallelToolCallPolicy.canParallelize(calls, config.parallelReadOnlyTools) },
    )
    wireToolResultEdges(nodeExecuteParallelTool)
}
edge(source forwardTo nodeExecuteTool onToolCalls { true })
```

Apply this after every LLM node that can emit tool calls. Extract the existing hybrid, loop-guard and fallback edges into a local `wireToolResultEdges` helper so both execution nodes have identical control flow. Keep sequential edges and text/tool priority unchanged.

Pass `ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS` in all three `chatReActStrategyConfig` branches. Camera, IM and server remain at the empty default.

- [ ] **Step 4: Verify GREEN**

Run `PoLangReActStrategyTest`, `KoogChatAgentOpenUiTurnNativeTest`, `KoogChatAgentHistoryWiringE2ETest` and `ToolLoopGuardTest`; expected BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

Commit strategy, config wiring and tests with `feat: parallelize eligible read-only chat tools`.

### Task 3: Verify and deliver

- [ ] **Step 1: Update living documentation**

Document the opt-in whitelist, sequential fallback and shared control edges in `shared/AGENTS.md`.

- [ ] **Step 2: Run full verification**

```bash
python3 scripts/check_doc_sync.py
JITPACK=true ./gradlew :shared:jvmTest :shared:assemble :shared:iosX64Test
```

Use a background task without a fixed timeout for the iOS build.

- [ ] **Step 3: Clean up and commit**

Delete the process spec/plan and README index entries, inspect the final diff, commit delivery documentation, merge with `--ff-only`, rerun focused tests on main, then remove the worktree and branch.
