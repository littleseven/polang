# BYOK Remote Model Catalog Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Serve a public BYOK catalog with GLM, Gemini, and domestic token plans, and let local/cloud agent runtimes share or independently override BYOK models without exposing PoLang gateway internals.

**Architecture:** Ktor serves a standalone versioned JSON asset. Shared KMP owns catalog decoding, stale cache fallback, endpoint normalization, plan restrictions, and model-selection resolution; Android and iOS provide only network/cache adapters and native settings UI. Existing local model JSON and cloud BYOK consent remain the persistence/security boundaries.

**Tech Stack:** Kotlin 2.3, Ktor 3.3, kotlinx.serialization, coroutines/StateFlow, Koog 1.3, Android Compose/DataStore/OkHttp, SwiftUI/URLSession/SKIE.

---

### Task 1: Server catalog asset and public route

**Files:**
- Create: `server/byok-catalog.json`
- Create: `server/src/main/kotlin/com/mamba/picme/server/byok/ByokCatalogCenter.kt`
- Create: `server/src/main/kotlin/com/mamba/picme/server/routes/ByokCatalogRoute.kt`
- Modify: `server/src/main/kotlin/com/mamba/picme/server/Application.kt`
- Modify: `server/build.gradle.kts`
- Test: `server/src/test/kotlin/com/mamba/picme/server/byok/ByokCatalogRouteTest.kt`

- [ ] **Step 1: Write route tests** covering public GET, schema/providers, GLM/Gemini/domestic plan IDs, `cloudAgentAllowed=false` for plans, ETag/304, and malformed asset 503. Assert the body has no `modelMap`, `defaultModel`, `ChannelConfig`, token, or gateway fields.
- [ ] **Step 2: Run `./gradlew -p server test --tests '*ByokCatalogRouteTest'`** and confirm failure because the route and asset do not exist.
- [ ] **Step 3: Add the complete catalog asset** with schema version 1, revision `2026-12-05-01`, all existing providers, and every provider/model/endpoint listed in spec §3.3–§3.4. Standard providers use `planKind=STANDARD` and `cloudAgentAllowed=true`; the eight domestic plan entries use their explicit plan kind and `false`.
- [ ] **Step 4: Implement the asset loader and route** around this contract:

```kotlin
class ByokCatalogCenter(private val file: File) {
    fun read(): String = file.readText().also { ByokCatalogCodec.parse(it) }
    fun etag(body: String): String = "\"" + MessageDigest.getInstance("SHA-256")
        .digest(body.toByteArray())
        .joinToString("") { "%02x".format(it) } + "\""
}

fun Route.byokCatalogRoute(center: ByokCatalogCenter) {
    get("/v1/byok/catalog") {
        val body = runCatching { center.read() }.getOrElse {
            return@get call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "byok_catalog_unavailable"))
        }
        val etag = center.etag(body)
        call.response.header(HttpHeaders.CacheControl, "public, max-age=300")
        call.response.header(HttpHeaders.ETag, etag)
        if (call.request.header(HttpHeaders.IfNoneMatch) == etag) {
            call.respond(HttpStatusCode.NotModified)
        } else {
            call.respondText(body, ContentType.Application.Json)
        }
    }
}
```

Use `java.security.MessageDigest` for SHA-256; do not read `ChannelRegistry` or the database. Register `/v1/byok/catalog` in `publicRoutes`, install the route with `File("byok-catalog.json")`, and include the JSON at distribution root in `installDist`.
- [ ] **Step 5: Run the route test and `./gradlew -p server installDist`**; confirm the test passes and the distribution contains `byok-catalog.json`.
- [ ] **Step 6: Commit** `feat(server): 下发独立 BYOK 模型目录`.

### Task 2: Shared provider schema and catalog codec

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/config/RemoteModelConfig.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/catalog/ByokCatalogModels.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/catalog/ByokCatalogCodec.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/remote/catalog/ByokCatalogCodecTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/remote/config/RemoteModelConfigTest.kt`

- [ ] **Step 1: Write failing codec/JSON tests** for full catalog parsing, unknown protocol/provider filtering, unknown schema rejection, HTTPS/duplicate/nonempty validation, default plan fields, and `cloudAgentAllowed` local-config round trip.
- [ ] **Step 2: Run `JITPACK=true ./gradlew :shared:jvmTest --tests '*ByokCatalogCodecTest' --tests '*RemoteModelConfigTest'`** and confirm compilation failure for missing symbols.
- [ ] **Step 3: Extend the existing config model** without changing `PICME_SERVER_DEFAULT`:

```kotlin
enum class RemotePlanKind { STANDARD, TOKEN_PLAN, CODING_PLAN }

data class RemoteModelProvider(
    val providerId: String,
    val displayName: String,
    val baseUrl: String,
    val protocol: RemoteProtocol,
    val models: List<String>,
    val isVisible: Boolean = true,
    val apiKeyUrl: String = "",
    val planKind: RemotePlanKind = RemotePlanKind.STANDARD,
    val cloudAgentAllowed: Boolean = true,
)

// Add to RemoteModelConfig with a default so old JSON remains cloud-capable.
val cloudAgentAllowed: Boolean = true
```

Add GLM, Gemini, and the eight domestic plans to the bundled `PROVIDERS`. Preserve old custom JSON behavior and serialize `cloudAgentAllowed` explicitly; parse a missing field as true.
- [ ] **Step 4: Implement DTOs and codec** using private serializable wire DTOs with string protocol/plan fields. `parse(json): ByokCatalog` throws on invalid envelope and returns only valid unique providers; `parseOrNull` returns null for an empty valid result. Also implement `encodeCache/decodeCache` for `CachedByokCatalog(catalogJson, etag, syncedAtMs)`.
- [ ] **Step 5: Run both test classes and `:shared:compileAndroidMain`**; expect PASS.
- [ ] **Step 6: Commit** `feat(shared): 定义 BYOK 目录与套餐契约`.

### Task 3: Shared cached repository

**Files:**
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/catalog/ByokCatalogRepository.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/remote/catalog/ByokCatalogRepositoryTest.kt`

- [ ] **Step 1: Write failing fake-transport/fake-store tests** for initial bundled value, cache restore, valid remote replacement, network failure stale retention, malformed cache fallback, 304 timestamp update, 30-minute TTL, 60-second failure throttle, and concurrent refresh single-flight.
- [ ] **Step 2: Run `JITPACK=true ./gradlew :shared:jvmTest --tests '*ByokCatalogRepositoryTest'`** and confirm missing-class failure.
- [ ] **Step 3: Implement transport/cache interfaces and repository** with these public types:

```kotlin
sealed interface ByokCatalogFetchResult {
    data class Success(val body: String, val etag: String) : ByokCatalogFetchResult
    data object NotModified : ByokCatalogFetchResult
    data object Failure : ByokCatalogFetchResult
}

interface ByokCatalogTransport {
    suspend fun fetch(etag: String?): ByokCatalogFetchResult
}

interface ByokCatalogCacheStore {
    suspend fun read(): String?
    suspend fun write(snapshotJson: String)
}

class ByokCatalogRepository(
    private val transport: ByokCatalogTransport,
    private val store: ByokCatalogCacheStore,
    bundledProviders: List<RemoteModelProvider> = RemoteModelConfig.PROVIDERS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    val providers: StateFlow<List<RemoteModelProvider>>
    suspend fun refresh(force: Boolean = false)
}
```

Use a `Mutex` around load/refresh and keep the last valid catalog in memory. Never emit an empty list because of network, decode, or write failure.
- [ ] **Step 4: Re-run the repository test**; expect all cases PASS.
- [ ] **Step 5: Commit** `feat(shared): 增加 BYOK 目录缓存仓库`.

### Task 4: Endpoint normalization and runtime model selection

**Files:**
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/config/OpenAiEndpoint.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/config/RemoteModelSelectionResolver.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/remote/config/RemoteModelFactory.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/remote/config/OpenAiEndpointTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/remote/config/RemoteModelSelectionResolverTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/remote/config/RemoteModelFactoryTest.kt`

- [ ] **Step 1: Write failing endpoint tests** for origin, `/v1/`, GLM, Gemini, all domestic plan paths, full `/chat/completions`, explicit path passthrough, and query/fragment rejection. Write selection tests for spec §4.4’s full matrix, legacy modelId matching, deleted override fallback, and local-only plan cloud rejection.
- [ ] **Step 2: Run the three test classes** and confirm missing-symbol failure.
- [ ] **Step 3: Implement the pure policies**:

```kotlin
data class OpenAiEndpoint(val origin: String, val chatCompletionsPath: String)

enum class AgentRuntimeModelTarget { LOCAL, CLOUD }

data class RemoteModelSelectionKeys(
    val defaultKey: String = "",
    val localOverrideKey: String = "",
    val cloudOverrideKey: String = "",
)

object RemoteModelSelectionResolver {
    fun resolve(
        target: AgentRuntimeModelTarget,
        keys: RemoteModelSelectionKeys,
        configs: RemoteModelConfigs,
    ): RemoteModelConfig?
}
```

Resolve exact uniqueKey first and modelId second. An override wins only when configured and allowed for the target; otherwise use the default by the same rules, then null. Do not select the first arbitrary BYOK.
- [ ] **Step 4: Wire the factory** to use `OpenAiEndpoint.resolve` for OpenAI settings, preserve explicit server paths, add MiniMax `temperature=1.0`, and leave GLM/Gemini/plans out of thinking-disabled injection.
- [ ] **Step 5: Run shared JVM tests and `:shared:assemble`**; expect PASS.
- [ ] **Step 6: Commit** `feat(shared): 收口 BYOK 端点与双运行位置选模`.

### Task 5: Android catalog adapters and persisted selection keys

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/data/remote/picme/ByokCatalogClient.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/local/FileByokCatalogCacheStore.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/repository/UserSettingsRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/preferences/UserPreferencesRepository.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/settings/RemoteModelSelectionRepositoryTest.kt`

- [ ] **Step 1: Write failing DataStore tests** for empty override defaults, update/read, local/cloud resolution, and local-only plan rejection.
- [ ] **Step 2: Run `:androidApp:testDebugUnitTest --tests '*RemoteModelSelectionRepositoryTest'`** and confirm failure for missing keys/methods.
- [ ] **Step 3: Add DataStore keys and interface methods**:

```kotlin
val localAgentModelOverrideFlow: Flow<String>
suspend fun updateLocalAgentModelOverride(uniqueKey: String)
val cloudAgentModelOverrideFlow: Flow<String>
suspend fun updateCloudAgentModelOverride(uniqueKey: String)
suspend fun resolveAgentModel(target: AgentRuntimeModelTarget): RemoteModelConfig?
```

The default interface implementation reads the three selection flows plus config JSON and calls the shared resolver; fake repositories therefore need no new selection algorithm.
- [ ] **Step 4: Implement OkHttp transport and private-file cache** with `If-None-Match`, 200/304/failure mapping, cancellation, atomic writes, and `Dispatchers.IO`. Expose one lazy `byokCatalogRepository` in `AppContainer`; the public route needs no PoLang token or third-party key.
- [ ] **Step 5: Run Android selection tests and `:androidApp:compileDebugKotlin`**; expect PASS.
- [ ] **Step 6: Commit** `feat(android): 增加 BYOK 目录适配与选模持久化`.

### Task 6: Android settings UI and new-BYOK default behavior

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/SettingsViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/MainActivity.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/AddRemoteProviderScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/ProviderConfigScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/SettingsRemoteModels.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/SettingsScreen.kt`
- Modify: all five `androidApp/src/main/res/values*/strings.xml`
- Test: `androidApp/src/test/java/com/mamba/picme/features/settings/ByokCatalogSettingsTest.kt`

- [ ] **Step 1: Write failing ViewModel tests** proving provider flow exposure, refresh delegation, new config sets default selection, and overrides remain unchanged.
- [ ] **Step 2: Run the focused test** and confirm failure.
- [ ] **Step 3: Inject `ByokCatalogRepository` through `SettingsViewModelFactory`**, expose `byokProviders` and two override StateFlows, and add `refreshByokCatalog`, `setLocalAgentModelOverride`, `setCloudAgentModelOverride`, and an atomic `addRemoteModel(configsJson, config)` operation.
- [ ] **Step 4: Pass providers from `MainActivity` into add/config screens**, trigger refresh on the add route, remove direct `PROVIDERS` reads, and save `cloudAgentAllowed` from the selected provider. Keep custom provider behavior unchanged.
- [ ] **Step 5: Add plan badges/notes and two runtime selectors** to the remote-model settings page. “Follow default” writes an empty override; cloud candidates filter `cloudAgentAllowed`. Remove GLM/Gemini/Qwen/MiniMax placeholders now represented by real catalog entries. Add English, zh-CN, zh-TW, ES, and FR strings for plan labels, usage note, local-only label, runtime headings, and follow-default.
- [ ] **Step 6: Run settings tests and `:androidApp:assembleDebug`**; expect PASS and no hardcoded user-visible additions.
- [ ] **Step 7: Commit** `feat(android): 数据驱动 BYOK 设置与独立选模`.

### Task 7: Android local/cloud runtime consumption

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/PoLangApplication.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/ChatViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/cloudagent/CloudAgentChatViewModel.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/cloudagent/CloudAgentChannelResolver.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/cloudagent/CloudAgentChannelResolverTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/ChatViewModelCloudTurnTest.kt`

- [ ] **Step 1: Write failing tests** for local-only plans never becoming cloud BYOK, cloud override winning default, default fallback, and cloud session recreation when channel/model/baseUrl/key changes.
- [ ] **Step 2: Run the two test classes** and confirm the new cases fail.
- [ ] **Step 3: Update application observation** to combine configs/default/local override/token and use `RemoteModelSelectionResolver.LOCAL`; remove first-configured fallback. Chat local turns read `resolveAgentModel(LOCAL)` immediately before configuring the orchestrator.
- [ ] **Step 4: Update cloud preparation** to resolve `CLOUD` through the repository in both main/debug cloud paths. Add an in-memory cloud session signature containing channel/model/baseUrl/key; inequality drops the cached mapping and creates a fresh session. Never log the key or signature.
- [ ] **Step 5: Re-run cloud tests plus hybrid tests**; expect existing consent and HYBRID tests to remain green.
- [ ] **Step 6: Commit** `feat(android): 应用本地云端独立 BYOK 选模`.

### Task 8: iOS shared bridges and catalog observation

**Files:**
- Create: `shared/src/iosMain/kotlin/com/mamba/picme/agent/core/remote/catalog/IosByokCatalogAssets.kt`
- Create: `iosApp/PoLang/Platform/Byok/ByokCatalogBridges.swift`
- Modify: `iosApp/PoLang/Features/Settings/ModelConfigStore.swift`
- Modify: `iosApp/PoLang/Features/Settings/AddRemoteProviderView.swift`
- Modify: `iosApp/PoLang/Features/Settings/ProviderConfigView.swift`
- Test: `iosApp/PoLangTests/ModelConfigStoreTest.swift`

- [ ] **Step 1: Add failing Swift store tests** for bundled providers, remote catalog publication, new BYOK default selection, and override preservation.
- [ ] **Step 2: Implement iosMain callback bridges and factory** matching Skill assets: transport callback returns success body+etag, 304, or failure; cache bridge reads/writes opaque snapshot JSON without throwing across Kotlin/Swift.
- [ ] **Step 3: Implement Swift URLSession and atomic file bridges** at `/v1/byok/catalog`, preserving the real app identity and using no third-party key. Collect `repository.providers` with SKIE `for await`, and call `refresh` from the add-provider view’s `.task`.
- [ ] **Step 4: Render add/config views from store providers**, copy `cloudAgentAllowed` into new configs, remove plan placeholders, and show plan/local-only labels using the same five-language semantics as Android.
- [ ] **Step 5: Build `:shared:assembleSharedKitDebugXCFramework` and run the iOS settings tests**; expect PASS.
- [ ] **Step 6: Commit** `feat(ios): 接入 BYOK 目录与套餐展示`.

### Task 9: iOS independent local/cloud model selection

**Files:**
- Modify: `iosApp/PoLang/Features/Settings/ModelConfigStore.swift`
- Modify: `iosApp/PoLang/Features/Settings/ModelCenterView.swift`
- Modify: `iosApp/PoLang/Features/CloudAgent/CloudAgentChatStore.swift`
- Modify: iOS localization catalog(s)
- Test: `iosApp/PoLangTests/ModelConfigStoreTest.swift`

- [ ] **Step 1: Write failing tests** for uniqueKey migration, default sharing, local/cloud overrides, deleted override fallback, local-only cloud rejection, and new BYOK default behavior.
- [ ] **Step 2: Persist `selected_model_id`, `local_agent_model_override`, `cloud_agent_model_override` as uniqueKeys**, resolve through shared `RemoteModelSelectionResolver`, and stop selecting the first arbitrary config. `activeConfig()` means LOCAL; add `cloudConfig()` for cloud paths.
- [ ] **Step 3: Add native selectors** with “Follow default”, local-only filtering, and five-language text. New adds set only the default key. Existing cloud consent remains mandatory.
- [ ] **Step 4: Use `cloudConfig()` in cloud session preparation**, recreating the session when its model/baseUrl/key changes; keep API keys memory-only in transit.
- [ ] **Step 5: Run iOS unit tests and simulator build**; expect PASS.
- [ ] **Step 6: Commit** `feat(ios): 支持本地云端独立 BYOK 选模`.

### Task 10: Documentation and end-to-end verification

**Files:**
- Modify: `shared/AGENTS.md`
- Modify: `server/AGENTS.md`
- Modify: `androidApp/AGENTS.md`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/AGENTS.md`
- Modify: `docs/08-UI-SPECS/screens/settings.yaml`
- Modify: `docs/superpowers/README.md`
- Delete after landing conclusions: this plan and `docs/superpowers/specs/2026-12-05-byok-remote-model-catalog-design.md`

- [ ] **Step 1: Update living documents** with the public route/asset, catalog repository, endpoint normalization, plan restrictions, uniqueKey overrides, and UI contract; remove stale hardcoded-PROVIDERS descriptions.
- [ ] **Step 2: Run all standard checks**:

```bash
./gradlew -p server test
JITPACK=true ./gradlew :shared:jvmTest :shared:assemble
./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug
./scripts/ai-gate.sh
xcodebuild test -workspace iosApp/PoLang.xcworkspace -scheme PoLang -destination 'platform=iOS Simulator,name=iPhone 16'
```

- [ ] **Step 3: Exercise local server + Android/iOS UI** to verify remote catalog rendering, offline bundled fallback, adding GLM/Gemini/plan configs, default and per-runtime selection, cloud consent, and cloud session recreation. Verify request URLs with a controlled mock upstream. Do not claim real GLM/Gemini/plan inference without valid user keys.
- [ ] **Step 4: Inspect `git status`**, remove generated logs/reports not required for delivery, and confirm only task files remain.
- [ ] **Step 5: Apply the documentation sedimentation pipeline**, remove process docs and their whitelist entries, and commit `docs(byok): 收口远程模型目录实现约束`.
