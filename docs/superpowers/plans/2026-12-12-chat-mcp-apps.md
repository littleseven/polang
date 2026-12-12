# Chat MCP Apps Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 在 Android Chat 中接入任意外部 MCP Streamable HTTP 服务，并让 WeatherSG 地图以可恢复、可交互、受沙箱约束的 MCP App part 出现在真实对话中。

**Architecture:** shared commonMain 承载 MCP 协议、动态工具描述、Apps 状态机与 `tool_interactive_app` part；Android 以 OkHttp 实现传输，经组合根按回合把动态工具注入 Koog。工具产物由独立发布器写私有缓存和 parts-first Room，WebView 使用可信 shell + 无 same-origin 的内层 iframe；现有 HtmlCard 与 ChatViewModel 冻结边界不变。

**Tech Stack:** Kotlin Multiplatform、kotlinx.serialization、Koog 1.3.0 `Tool<JsonObject,String>`、Android OkHttp 5.2.1、Room parts-first、Compose、AndroidX WebKit `WebViewCompat.addWebMessageListener`、MockWebServer、JUnit/Robolectric。

**Spec:** `docs/superpowers/specs/2026-12-12-chat-mcp-apps-design.md`

---

## 文件结构

- shared `agent/core/mcp/`：`McpModels.kt`（DTO/元数据）、`McpClient.kt`（握手/分页）、`McpTransport.kt`（传输接口）、`McpToolSchemaMapper.kt`、`McpKoogTool.kt`、`McpServerRegistry.kt`、`McpAppsProtocol.kt`。
- shared `domain/chat/`：`MessagePart.kt`、`ChatMessageProjection.kt`、`ChatModelInput.kt`、`ChatListFlattener.kt` 各只承担既有职责，新增一种 part 和映射。
- Android `data/remote/mcp/`：OkHttp 传输与 SSE 解码。
- Android `data/repository/McpServerRepository.kt`：DataStore 配置；`McpAppArtifactRepository.kt`：文件缓存、parts-first 发布与恢复。
- Android `features/chat/mcp/`：MCP 设置条目、App 协议宿主、CSP、WebView、Compose 卡片。
- Android `agent/AndroidAgentComposition.kt` + `di/AppContainer.kt`：组合根；不给 `ChatViewModel` 增加字段或方法。

### Task 1: ADR-016 与协议文档先行修订

**Files:**
- Modify: `docs/02-ARCHITECTURE/ADR/ADR-016-chat-parts-model-mainstream-alignment.md`
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_PROTOCOL_TECH_SPEC.md`
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`
- Modify: `shared/AGENTS.md`
- Modify: `androidApp/AGENTS.md`

- [x] **Step 1: 增加 MCP Apps 决策记录和 `tool_interactive_app` 登记**

在 ADR-016 顶部增加 2026-12-12 修订：值域 15→16；D3/D6 零桥只约束第一方 LLM HTML；MCP App 使用独立可信 shell、白名单 JSON-RPC 和 CSP，不开放相册媒体。`CHAT_CARD_CATALOG` 增加字段示例：

```json
{
  "type": "tool_interactive_app",
  "partId": "p0",
  "toolCallId": "mcp-7f3…",
  "serverId": "weathersg",
  "toolName": "show_singapore_weather_map",
  "internalToolName": "mcp_weathersg__show_singapore_weather_map",
  "resourceUri": "ui://weathersg/singapore-weather-map/v1.html",
  "resourceHash": "sha256…",
  "argumentsJson": "{\"layer\":\"all\"}",
  "resultText": "No forecast areas currently indicate rain…",
  "resultSnapshotId": "result-7f3…",
  "state": "OUTPUT_AVAILABLE",
  "summary": "Singapore weather map"
}
```

- [x] **Step 2: 运行文档门禁**

Run: `python3 scripts/check_doc_sync.py`
Expected: PASS；若只报仓库既有问题，记录输出且不修改无关文档。

- [x] **Step 3: Commit**

```bash
git add docs/02-ARCHITECTURE/ADR/ADR-016-chat-parts-model-mainstream-alignment.md docs/03-TECHNICAL-SPECS/CHAT_PROTOCOL_TECH_SPEC.md docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md shared/AGENTS.md androidApp/AGENTS.md
git commit -m "docs(chat): allow isolated MCP Apps host"
```

### Task 2: MCP DTO、元数据解析与 Client 握手

**Files:**
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpModels.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpTransport.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpClient.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp/McpClientTest.kt`

- [x] **Step 1: 写失败的元数据、分页和握手测试**

```kotlin
@Test
fun uiMetadataAndVisibilityAreReadFromNestedMeta() {
    val tool = McpTool(
        name = "show_map", description = "map", inputSchema = buildJsonObject { },
        meta = buildJsonObject {
            putJsonObject("ui") {
                put("resourceUri", "ui://weather/map")
                putJsonArray("visibility") { add("app") }
            }
        },
    )
    assertEquals("ui://weather/map", tool.resourceUri)
    assertFalse(tool.visibleToModel)
    assertTrue(tool.visibleToApp)
}

@Test
fun initializeAdvertisesAppsAndListsAllPages() = runTest {
    val transport = FakeMcpTransport()
    transport.toolsPages += null to """{"tools":[],"nextCursor":"next"}"""
    transport.toolsPages += "next" to """{"tools":[]}"""
    val client = McpClient("https://example.test/mcp", transport)
    client.connect()
    client.listTools()
    assertTrue(transport.initialize.capabilitiesContainsUiExtension())
    assertEquals(listOf(null, "next"), transport.listCursors)
}
```

- [x] **Step 2: 运行测试确认编译失败**

Run: `./gradlew :shared:jvmTest --tests '*McpClientTest*'`
Expected: FAIL，引用 `McpTool`/`McpClient` 尚未定义。

- [x] **Step 3: 实现 DTO、传输接口与 Client**

```kotlin
@Serializable
data class McpTool(
    val name: String,
    val description: String = "",
    val inputSchema: JsonObject,
    val meta: JsonObject? = null,
    val annotations: JsonObject? = null,
) {
    val resourceUri: String? get() =
        meta?.jsonObject("ui")?.string("resourceUri") ?: meta?.string("ui/resourceUri")
    val visibleToModel: Boolean get() = visibility.contains("model")
    val visibleToApp: Boolean get() = visibility.contains("app")
    val readOnly: Boolean get() = annotations?.bool("readOnlyHint") == true &&
        annotations?.bool("destructiveHint") != true
    private val visibility: Set<String> get() =
        meta?.jsonObject("ui")?.jsonArray("visibility")?.mapNotNull { it.stringOrNull() }?.toSet()
            ?: setOf("model", "app")
}

interface McpTransport {
    suspend fun post(request: JsonObject): JsonObject
    suspend fun close()
}

class McpClient(private val endpoint: String, private val transport: McpTransport) {
    suspend fun connect(): JsonObject { /* initialize → notifications/initialized */ }
    suspend fun listTools(): List<McpTool> { /* cursor 循环至无 nextCursor */ }
    suspend fun callTool(name: String, arguments: JsonObject): JsonObject { /* tools/call */ }
    suspend fun readResource(uri: String): McpResource { /* resources/read + MIME/text 校验 */ }
}
```

请求必须携带 `protocolVersion=2026-01-26` 和 `capabilities.extensions["io.modelcontextprotocol/ui"].mimeTypes=["text/html;profile=mcp-app"]`；ID 原子递增，错误响应抛 `McpException(code,message)`。资源仅接受 `ui://`、`text/html;profile=mcp-app`、非空 `text`，blob 在 Android 传输适配层预先解码。

- [x] **Step 4: 运行测试确认通过**

Run: `./gradlew :shared:jvmTest --tests '*McpClientTest*'`
Expected: PASS，含嵌套/deprecated 元数据、app-only、两页目录、JSON-RPC 错误。

- [x] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp
git commit -m "feat(mcp): add protocol client and app metadata"
```

### Task 3: Android OkHttp Streamable HTTP 传输

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/data/remote/mcp/McpOkHttpTransport.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/remote/mcp/McpSseDecoder.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/remote/mcp/McpOkHttpTransportTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/remote/mcp/McpSseDecoderTest.kt`

- [x] **Step 1: 写 MockWebServer 失败测试**

```kotlin
@Test
fun initializeKeepsSessionAndDecodesSse() = runTest {
    server.enqueue(MockResponse().setResponseCode(200)
        .setHeader("Mcp-Session-Id", "session-1")
        .setHeader("Content-Type", "text/event-stream")
        .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}\n\n"))
    val transport = McpOkHttpTransport(server.url("/mcp").toString(), client)
    transport.post(buildJsonObject { put("jsonrpc", "2.0"); put("id", 1); put("method", "initialize") })
    server.takeRequest()
    server.enqueue(MockResponse().setResponseCode(200)
        .setBody("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{}}"))
    transport.post(buildJsonObject { put("jsonrpc", "2.0"); put("id", 2); put("method", "ping") })
    assertEquals("session-1", transport.sessionId)
    assertEquals("session-1", server.takeRequest().getHeader("Mcp-Session-Id"))
}
```

另写：raw JSON、多个 data 行、HTTP 401、跨 origin 重定向拒绝、空 202、调用取消触发 `Call.cancel`、body 超过 12 MiB 拒绝。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*McpOkHttpTransportTest*' --tests '*McpSseDecoderTest*'`
Expected: FAIL，类不存在。

- [x] **Step 3: 实现传输**

```kotlin
class McpOkHttpTransport(
    private val endpoint: String,
    private val client: OkHttpClient,
) : McpTransport {
    var sessionId: String? = null
    override suspend fun post(request: JsonObject): JsonObject = suspendCancellableCoroutine { cont ->
        val call = client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).build()
            .newCall(Request.Builder().url(endpoint)
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
                .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
                .post(request.toString().toRequestBody("application/json".toMediaType())).build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(callbackWithSseJsonAndSizeLimit(cont))
    }
    override suspend fun close() { /* best-effort DELETE + 清 session */ }
}
```

仅 HTTPS；`BuildConfig.DEBUG` 才允许 `localhost/127.0.0.1/[::1]` HTTP。非 2xx、3xx、JSON-RPC error 均映射结构化 `McpException`，不记录 body/token。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/data/remote/mcp androidApp/src/test/java/com/mamba/picme/data/remote/mcp
git commit -m "feat(mcp): add Android streamable HTTP transport"
```

### Task 4: JSON Schema 映射与动态 Koog 工具

**Files:**
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpToolSchemaMapper.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpKoogTool.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpServerRegistry.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp/McpToolSchemaMapperTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp/McpServerRegistryTest.kt`

- [x] **Step 1: 写失败测试**

```kotlin
@Test
fun weatherSchemaMapsEnumLayerAsOptional() {
    val descriptor = McpToolSchemaMapper.map(weatherTool, internalName = "mcp_weather__show_map")
    assertEquals(ToolParameterType.Enum::class, descriptor.optionalParameters.single().type::class)
    assertEquals(listOf("all", "forecast", "rainfall"),
        (descriptor.optionalParameters.single().type as ToolParameterType.Enum).entries.toList())
}

@Test
fun appOnlyToolNeverAppearsInModelRegistry() {
    val registry = McpServerRegistry(store, clientFactory, artifactHandler)
    registry.installConnectedTools(listOf(appOnlyTool, modelTool))
    assertEquals(listOf(modelTool.name), registry.modelTools().map { it.originalName })
}
```

覆盖 object/list/anyOf/null、required、嵌套 object、未知 type 拒绝、内部名冲突、只读注解、结果委托。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :shared:jvmTest --tests '*McpToolSchemaMapperTest*' --tests '*McpServerRegistryTest*'`
Expected: FAIL。

- [x] **Step 3: 实现映射、工具与注册表**

```kotlin
object McpToolSchemaMapper {
    fun map(tool: McpTool, internalName: String): ToolDescriptor = ToolDescriptor(
        name = internalName,
        description = tool.description,
        requiredParameters = parameters(tool, required = true),
        optionalParameters = parameters(tool, required = false),
    )
}

class McpKoogTool(
    val originalName: String,
    private val server: McpServerConfig,
    private val definition: McpTool,
    private val client: McpClient,
    private val artifacts: McpArtifactHandler,
) : Tool<JsonObject, String>(
    argsType = typeToken<JsonObject>(), resultType = typeToken<String>(),
    descriptor = McpToolSchemaMapper.map(definition, McpToolNaming.internal(server.id, originalName)),
) {
    override suspend fun execute(args: JsonObject): String {
        require(definition.readOnly) { "approval_required" }
        val result = client.callTool(originalName, args)
        return artifacts.onResult(server, definition, args, result)
    }
}
```

`McpServerRegistry` 显式持有 store/clientFactory/artifactHandler，暴露 `modelTools(): List<McpKoogTool>`、`catalogVersion: Int`、`connect/remove/setEnabled`。M1 对非只读工具返回 `approval_required`，不把其静默注册成可自动执行工具。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp
git commit -m "feat(mcp): map remote schemas into Koog tools"
```

### Task 5: 按回合把动态工具注入 RemoteChatEngine

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/facade/AgentDependencies.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/RemoteChatEngine.kt:190-205,505-635`
- Modify: `androidApp/src/main/java/com/mamba/picme/agent/AndroidAgentComposition.kt:69-94`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/RemoteChatEngineTest.kt`

- [x] **Step 1: 写失败测试**

新增 fake provider：版本 1 无外部工具时复用原 agent；版本 2 加 `mcp_weather__show_map` 后必须重建，prompt 和 registry 同时包含该工具；静态工具子集回合不得意外纳入 MCP。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :shared:jvmTest --tests '*RemoteChatEngineTest*'`
Expected: FAIL，`externalChatToolsProvider` 不存在。

- [x] **Step 3: 实现组合根接缝**

```kotlin
data class AgentDependencies(
    // 既有参数保持原顺序
    val externalChatToolsProvider: () -> List<ToolBase<*, *>> = { emptyList() },
    val externalToolSetVersionProvider: () -> Int = { 0 },
)
```

`RemoteChatEngine` 每回合读取外部工具和版本；全量路径合并静态+外部工具，prompt 由合并 descriptors 重建，cache 增加 `externalToolSetVersion`。`resolveToolSetOverride` 用合并列表做白名单过滤；外部列表为空时逐行走旧路径。Android 组合根注入 `{ registry.modelTools() }` 与 `{ registry.catalogVersion }`。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS，旧缓存行为不变，外部版本变化触发一次重建。

- [x] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/facade/AgentDependencies.kt shared/src/commonMain/kotlin/com/mamba/picme/agent/core/inference/remote/RemoteChatEngine.kt androidApp/src/main/java/com/mamba/picme/agent/AndroidAgentComposition.kt shared/src/commonTest/kotlin/com/mamba/picme/agent/core/inference/remote/RemoteChatEngineTest.kt
git commit -m "feat(chat): inject dynamic MCP tools per turn"
```

### Task 6: `tool_interactive_app` parts-first 全链路

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/MessagePart.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/ChatMessageProjection.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/ChatModelInput.kt`
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/ChatListFlattener.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/MessagePartsCodecTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/ChatModelInputTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/ChatListFlattenerTest.kt`
- Test: `shared/src/iosTest/kotlin/com/mamba/picme/data/history/ChatHistoryStoreCodecTest.kt`

- [x] **Step 1: 写编解码、投影、回灌和拍平失败测试**

```kotlin
@Test
fun interactiveAppRoundTripsAndReplaysWithoutHtml() {
    val part = sampleInteractiveApp()
    val decoded = MessagePartsCodec.decode(MessagePartsCodec.encode(listOf(part)))!!.single()
    assertEquals(part, decoded)
    assertEquals("tool_interactive_app", projectChatRow(listOf(part), ModelInputRole.ASSISTANT).type)
    val input = listOf(part).toModelInput(ModelInputRole.ASSISTANT, "message-1")
    assertEquals(part.argumentsJson, (input[0] as ModelInputItem.ToolCall).argsSummary)
    assertFalse(input.joinToString().contains("875290-char-html"))
}
```

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :shared:jvmTest --tests '*MessagePartsCodecTest*' --tests '*ChatModelInputTest*' --tests '*ChatListFlattenerTest*'`
Expected: FAIL，sealed when 与类型不存在。

- [x] **Step 3: 实现 part 与所有映射**

```kotlin
@Serializable
@SerialName("tool_interactive_app")
data class InteractiveApp(
    override val partId: String,
    val toolCallId: String,
    val serverId: String,
    val toolName: String,
    val internalToolName: String,
    val resourceUri: String,
    val resourceHash: String,
    val argumentsJson: String,
    val resultText: String,
    val resultSnapshotId: String,
    val modelContextText: String? = null,
    val state: ToolPartState = ToolPartState.OUTPUT_AVAILABLE,
    val displayMode: McpAppDisplayMode = McpAppDisplayMode.INLINE,
    val measuredHeightPx: Int? = null,
    val summary: String? = null,
) : MessagePart { override val category = PartCategory.TOOL }

enum class McpAppDisplayMode { INLINE, FULLSCREEN }
```

投影 content=`resultText`、metadata=null；回灌 ToolCall 使用真实内部工具名与原始 args，ToolResult 使用 `resultText`；新增 `ChatListItem.TYPE_INTERACTIVE_APP` 独立桶，OUTPUT_AVAILABLE 之外的中间/错误态沿用 `cardContentType`。

- [x] **Step 4: 运行 JVM 与 iOS 编解码测试**

Run: `./gradlew :shared:jvmTest --tests '*MessagePartsCodecTest*' --tests '*ChatModelInputTest*' --tests '*ChatListFlattenerTest*'`
Expected: PASS。

Run: `./gradlew :shared:iosX64Test --tests '*ChatHistoryStoreCodecTest*'`
Expected: PASS；主机不支持该任务时明确记录，不以跳过冒充通过。

- [x] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/domain/chat shared/src/commonTest/kotlin/com/mamba/picme/domain/chat shared/src/iosTest
git commit -m "feat(chat): add interactive app message part"
```

### Task 7: Android 服务仓库、资源缓存与产物发布

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/domain/repository/UserSettingsRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/preferences/UserPreferencesRepository.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/repository/McpServerRepository.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/repository/McpAppArtifactRepository.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/repository/McpAppArtifactRepositoryTest.kt`

- [x] **Step 1: 写缓存和发布失败测试**

使用 Robolectric `ApplicationProvider.getApplicationContext()` 与 Room in-memory DAO：

```kotlin
@Test
fun weatherResultPersistsSmallPartAndLargeFiles() = runTest {
    val html = "<html>" + "x".repeat(875_290) + "</html>"
    repository.publish(server, uiTool, args, result(html = html), sessionId = "default")
    val row = dao.getMessagesBySession("default").first().single()
    val part = row.decodeParts().single() as MessagePart.InteractiveApp
    assertTrue(row.partsJson.length < 4_000)
    assertEquals(html.length, repository.readResource(part).html.length)
    assertEquals(result, repository.readResult(part))
}
```

另写：同 hash 复用、8 MiB 拒绝、结果快照恢复、displayMode/height 原位更新、删除服务保留文本 part 但缓存失效、无 resourceUri 不写卡。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*McpAppArtifactRepositoryTest*'`
Expected: FAIL。

- [x] **Step 3: 实现 DataStore 配置、文件缓存和发布器**

```kotlin
interface McpAppArtifactHandler {
    suspend fun onResult(
        server: McpServerConfig,
        tool: McpTool,
        arguments: JsonObject,
        result: JsonObject,
    ): String
}

class McpAppArtifactRepository(
    context: Context,
    private val dao: ChatMessageDao,
    private val sessionId: () -> String,
) : McpAppArtifactHandler {
    override suspend fun onResult(...) = withContext(Dispatchers.IO) {
        val text = result.modelText().take(MAX_MODEL_RESULT_CHARS)
        if (tool.resourceUri == null) return@withContext text
        // client 由 registry 传入 publish 所需 resource；缓存 html/result 后 insertPartsMessage
        text
    }
}
```

实际实现将 `McpClient` 作为 `publish` 参数读取资源；onResult 失败只回文本。HTML 用 SHA-256 文件名，快照用 UUID JSON 文件，64 MiB LRU 清最旧未引用文件。更新卡片必须 `dao.getMessageById`→定位 partId→`replacePartsMessage`。

DataStore 新增 `mcp_servers_json` Flow/setter；`McpServerRepository` 实现 shared `McpServerConfigStore`。AppContainer 以 `by lazy` 暴露 registry/repository。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/domain/repository/UserSettingsRepository.kt androidApp/src/main/java/com/mamba/picme/data/preferences/UserPreferencesRepository.kt androidApp/src/main/java/com/mamba/picme/data/repository androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt androidApp/src/test/java/com/mamba/picme/data/repository
git commit -m "feat(mcp): persist servers and app artifacts"
```

### Task 8: 无鉴权服务添加/停用/删除 UI

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/settings/McpServerSettingsEntry.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/SettingsScreen.kt`
- Modify: `androidApp/src/main/res/values/strings.xml`
- Modify: `androidApp/src/main/res/values-zh-rCN/strings.xml`
- Modify: `androidApp/src/main/res/values-zh-rTW/strings.xml`
- Modify: `androidApp/src/main/res/values-es/strings.xml`
- Modify: `androidApp/src/main/res/values-fr/strings.xml`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/settings/AGENTS.md`
- Test: `androidApp/src/test/java/com/mamba/picme/features/settings/McpEndpointPolicyTest.kt`

- [x] **Step 1: 写 endpoint 与状态失败测试**

```kotlin
@Test
fun remoteEndpointRequiresHttps() {
    assertFalse(McpEndpointPolicy.isAllowed("http://example.com/mcp", debug = false))
    assertTrue(McpEndpointPolicy.isAllowed("https://weathersg.sausheong.dev/mcp", debug = false))
    assertTrue(McpEndpointPolicy.isAllowed("http://127.0.0.1:3001/mcp", debug = true))
}
```

再测 userinfo、非 HTTP scheme、空白 URL 拒绝。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*McpEndpointPolicyTest*'`
Expected: FAIL。

- [x] **Step 3: 实现自包含设置条目**

参照 `ReportIssueEntry` 经 Application container 取 registry，使用 `collectAsState` 展示连接状态和工具数。提供 URL 输入、默认 WeatherSG 快捷填充、连接/重试、停用/启用、删除；云端 Agent 开启时显示“外部 MCP 需端侧 Agent 编排”并不发起连接。全部文案五语同步。

- [x] **Step 4: 运行测试与资源检查**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*McpEndpointPolicyTest*'`
Expected: PASS。

Run: `python3 - <<'PY'
from pathlib import Path
import re
root = Path('androidApp/src/main/res')
files = [root/'values/strings.xml', root/'values-zh-rCN/strings.xml', root/'values-zh-rTW/strings.xml', root/'values-es/strings.xml', root/'values-fr/strings.xml']
keys = [{*re.findall(r'<string name="([^"]+)"', p.read_text())} for p in files]
assert all(k == keys[0] for k in keys[1:]), [sorted(keys[0] ^ k) for k in keys[1:]]
PY`
Expected: PASS，五语 key 对齐。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/settings androidApp/src/main/res androidApp/src/test/java/com/mamba/picme/features/settings/McpEndpointPolicyTest.kt
git commit -m "feat(settings): add external MCP server management"
```

### Task 9: MCP Apps 协议状态机与 CSP

**Files:**
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpAppsProtocol.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/McpAppCsp.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/McpAppHostController.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp/McpAppsProtocolTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/McpAppCspTest.kt`

- [x] **Step 1: 写协议和 CSP 失败测试**

```kotlin
@Test
fun resultIsNotSentBeforeViewInitialized() {
    val host = McpAppsProtocol(toolInput, toolResult)
    host.onMessage(initializeMessage)
    assertTrue(host.outbound.none { it.method == "ui/notifications/tool-input" })
    host.onMessage(initializedNotification)
    assertEquals(listOf("ui/notifications/tool-input", "ui/notifications/tool-result"), host.outbound.map { it.method })
}

@Test
fun undeclaredDomainsAreBlocked() {
    val policy = McpAppCsp.from(resourceMeta)
    assertFalse(policy.allows("https://evil.test/x.js"))
    assertTrue(policy.allows("https://www.onemap.gov.sg/tiles/1.png"))
}
```

另写：tool-input 仅一次且在 result 前、size 限制 120..1200、pip 回 inline、未知 method JSON-RPC error、M1 tools/call 拒绝、open-link 仅 http/https、CSP 默认拒绝、meta 注入完整文档。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :shared:jvmTest --tests '*McpAppsProtocolTest*' :androidApp:testDebugUnitTest --tests '*McpAppCspTest*'`
Expected: FAIL。

- [x] **Step 3: 实现协议与策略**

`McpAppsProtocol` 输出 sealed `Effect`：`SendToView(json)`、`Resize(height)`、`SetDisplayMode(mode)`、`OpenLink(url)`、`Reject(id,code,message)`、`Audit(method)`。`McpAppHostController` 把 Effect 映射为原生事件，不暴露通用 Kotlin 对象给 JS。`McpAppCsp` 将声明域名写入首个 `<head>`，缺省生成 spec 的 restrictive CSP。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpAppsProtocol.kt shared/src/commonTest/kotlin/com/mamba/picme/agent/core/mcp/McpAppsProtocolTest.kt androidApp/src/main/java/com/mamba/picme/features/chat/mcp androidApp/src/test/java/com/mamba/picme/features/chat/mcp
git commit -m "feat(mcp): add app host protocol and CSP policy"
```

### Task 10: 可信 shell WebView 与 Chat 卡片

**Files:**
- Create: `androidApp/src/main/assets/mcp_app_shell.html`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/McpAppWebView.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/McpAppCard.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt:806-1096`
- Modify: `androidApp/compose-stability.conf`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/McpAppSandboxGuardTest.kt`

- [x] **Step 1: 写静态沙箱守卫和恢复失败测试**

```kotlin
@Test
fun mcpContainerNeverUsesNativeObjectBridgeOrGalleryMedia() {
    val source = File("src/main/java/com/mamba/picme/features/chat/mcp/McpAppWebView.kt").readText()
    assertFalse(source.contains("addJavascriptInterface("))
    assertFalse(source.contains("LocalMediaWebViewAssets"))
    assertTrue(source.contains("WebViewCompat.addWebMessageListener"))
    assertTrue(source.contains("allowFileAccess = false"))
    assertTrue(source.contains("domStorageEnabled = false"))
}
```

恢复测试：part 只传 `resourceHash/resultSnapshotId`，`McpAppCard` 经 repository 读取 HTML/result，不调用 tools/call。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*McpAppSandboxGuardTest*'`
Expected: FAIL，容器不存在。

- [x] **Step 3: 实现可信 shell 和原生容器**

shell 使用固定 origin `https://mcp-app-host.invalid/shell.html`，内层 iframe 仅 `sandbox="allow-scripts"`。shell 只接受 `event.source === frame.contentWindow && event.origin === "null"` 的 JSON-RPC，转发给名为 `PolangHost` 的 WebMessageListener；原生 outbound 经 shell 再 `postMessage` 给 iframe。原生校验 `isMainFrame` 和 sourceOrigin。

`McpAppWebView`：禁 file/content/domStorage/cookie/cache，CSP+域名拦截，禁止主文档导航，处理 `ui/initialize`、initialized、input/result、size、fullscreen、open-link、teardown。`McpAppCard` 显示原生来源行和 summary，按 snapshot 加载，高度 120..1200dp，fullscreen 用 Compose Dialog；M1 全屏重建 View 时按快照重放，不自动调工具。

`ChatScreen` 只新增 `TYPE_INTERACTIVE_APP` 分支并调用 `McpAppCard`，逻辑委托给 `features/chat/mcp`。

- [x] **Step 4: 运行沙箱、Chat 编译与现有 HTML 守卫测试**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*McpAppSandboxGuardTest*' --tests '*HtmlSandboxGuardTest*' :androidApp:compileDebugKotlin`
Expected: PASS，现有 HtmlCard 守卫不变红。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/assets/mcp_app_shell.html androidApp/src/main/java/com/mamba/picme/features/chat/mcp androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt androidApp/compose-stability.conf androidApp/src/test/java/com/mamba/picme/features/chat/mcp
git commit -m "feat(chat): render sandboxed MCP app cards"
```

### Task 11: WeatherSG 真机闭环与交付门禁

**Files:**
- Modify: `docs/01-PRODUCT/FEATURES.md`
- Modify: `docs/08-UI-SPECS/screens/chat.yaml`
- Modify: `docs/superpowers/README.md`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/WeatherSgSmokeTest.kt`（显式环境变量启用，不进入默认 CI）

- [x] **Step 1: 跑 shared/Android 全量相关测试**

Run: `./gradlew :shared:jvmTest :androidApp:testDebugUnitTest`
Expected: PASS；与基线相比只允许新增 MCP 测试，不得修无关失败。

- [x] **Step 2: 编译安装**

Run: `./gradlew :androidApp:assembleDebug :androidApp:installDebug`
Expected: BUILD SUCCESSFUL 和 Success。

- [x] **Step 3: 真机执行 WeatherSG 场景**

添加 `https://weathersg.sausheong.dev/mcp`，发送“显示新加坡天气地图”。采集 logcat 和截图，逐项确认：

- `tools/list` 发现两个工具，模型调用 `show_singapore_weather_map`。
- HTML 缓存 >875KB，Room part 不内嵌 HTML。
- `ui/initialize`→initialized→tool-input→tool-result 顺序正确。
- 地图可见且能拖动/缩放；高度、全屏、外链和 Chat 手势正常。
- 进程重启后快照恢复，无第二次 tools/call。
- 断网、资源失败、删除服务均保留文本降级。

- [x] **Step 4: 运行质量门禁**

Run: `./gradlew :shared:checkCommonMainPurity :androidApp:detekt :androidApp:assembleDebug`
Expected: PASS，detekt baseline 不新增豁免。
Actual: commonMain 纯度与 Debug 构建 PASS；本任务 detekt 新增告警为 0、baseline 无新增豁免。全量 detekt 仍报告 98 条本任务未触碰的存量告警并返回失败，未通过修改无关代码或扩大 baseline 掩盖。

Run: `python3 scripts/check_doc_sync.py && python3 scripts/check_detekt_baseline.py`
Expected: PASS。

- [x] **Step 5: 文档同步与最终提交**

FEATURES 登记外部 MCP 添加与 WeatherSG 场景；chat.yaml 登记原生来源标识、inline/fullscreen、加载/错误态。若按交付管线删除本 spec/plan，须先把全部长期结论落到 ADR、协议、卡片目录、模块 AGENTS 和 UI spec，并同步摘除索引；M2/M3 未开始时 spec 保留并标 M1 已交付。

```bash
git add docs androidApp shared
git commit -m "feat(chat): support external MCP Apps"
git status --short
```

Expected: 工作区只剩用户明确保留的无关文件；本任务分支不包含 main 上原有未提交改动。

## Self-Review 结论

- Spec 的传输、动态工具、part、缓存、设置、协议、CSP、WebView、恢复、文档与真机验收分别映射到 Task 2–11。
- M2 的 App 主动 tools/call、ui/message、update-model-context、凭据，以及 M3 iOS 不冒充 M1 交付；M1 对不支持方法返回 JSON-RPC 错误。
- 内部工具名统一 `McpToolNaming.internal(serverId, originalName)`；part 字段统一 `toolName/internalToolName/resourceHash/resultSnapshotId/argumentsJson/resultText`；缓存读取统一走 `McpAppArtifactRepository`。
- 官方 SDK 不引入；commonMain 无 OkHttp/Android import，平台传输符合 ADR-013 纯度守卫。
