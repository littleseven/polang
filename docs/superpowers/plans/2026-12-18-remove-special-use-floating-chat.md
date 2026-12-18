# Remove specialUse Floating Chat Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove the specialUse foreground-service permission by removing the floating chat service and its user-facing entry coherently.

**Architecture:** Delete the only specialUse service and its settings integration. Keep dataSync services unchanged and update privacy/product references to no longer advertise floating chat.

**Tech Stack:** Android manifest, Kotlin Compose settings, XML resources, Gradle/R8

---

### Task 1: Remove floating chat and add regression guard

- [ ] **Step 1: Add a failing manifest/source guard**

Create `androidApp/src/test/java/com/mamba/picme/ManifestFeatureGuardTest.kt`. Read `src/main/AndroidManifest.xml` and `SettingsScreen.kt` relative to the module working directory and assert:

```kotlin
assertFalse(manifest.contains("FOREGROUND_SERVICE_SPECIAL_USE"))
assertFalse(manifest.contains("FloatingChatBubbleService"))
assertFalse(settings.contains("floating_chat_"))
```

- [ ] **Step 2: Verify RED**

Run `JITPACK=true ./gradlew :androidApp:testDebugUnitTest --tests '*ManifestFeatureGuardTest'`; expected assertion failure because all three remain.

- [ ] **Step 3: Remove the feature**

Delete `service/chat/FloatingChatBubbleService.kt`; remove its manifest service and specialUse/SYSTEM_ALERT_WINDOW permissions; remove the floating-chat settings block and now-unused activity-result imports; remove five-language floating_chat_* resources.

- [ ] **Step 4: Verify GREEN and compile**

Run the guard plus `:androidApp:compileDebugKotlin`; expected BUILD SUCCESSFUL and no references.

- [ ] **Step 5: Commit**

Commit with `fix: remove unused specialUse floating chat service`.

### Task 2: Synchronize documents and release 1.0.139

- [ ] **Step 1: Update living documents**

Update privacy policy, CAPABILITY_REGISTRY, CHAT_CARD_CATALOG, IOS_TASK_STATUS and androidApp/Settings AGENTS to remove the feature as an existing capability. Keep historical review documents unchanged.

- [ ] **Step 2: Clean process documents**

Delete this spec/plan and any README index entries added for them.

- [ ] **Step 3: Verify and commit documentation**

Run `python3 scripts/check_doc_sync.py`, App unit tests and AAB build; commit documentation updates.

- [ ] **Step 4: Publish the corrected release**

Use release-automation to produce 1.0.139, update five-language internal notes, push main, and publish the new AAB to Play internal through the known proxy. Do not reuse the old edit for different code. Verify the Play commit response.
