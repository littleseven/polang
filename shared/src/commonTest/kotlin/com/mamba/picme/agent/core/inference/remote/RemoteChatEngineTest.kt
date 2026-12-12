package com.mamba.picme.agent.core.inference.remote

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolBase
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.prompt.message.Message
import ai.koog.serialization.typeToken
import com.mamba.picme.agent.core.facade.AgentConfigurator
import com.mamba.picme.agent.core.inference.local.ImageInferenceEngine
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import com.mamba.picme.agent.core.intent.ChatRoutingPolicy
import com.mamba.picme.agent.core.model.config.AssistantPersona
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.agent.core.platform.storage.ChatMemoryStore
import com.mamba.picme.agent.core.platform.thread.DispatcherProvider
import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject

class RemoteChatEngineTest {

    private val fakeMemoryStore = object : ChatMemoryStore {
        override suspend fun load(sessionId: String): List<Message> = emptyList()
        override suspend fun save(sessionId: String, messages: List<Message>) {}
        override suspend fun clear(sessionId: String) {}
        override suspend fun loadSummary(sessionId: String): SessionCompaction? = null
        override suspend fun saveSummary(sessionId: String, summary: SessionCompaction) {}
        override suspend fun clearSummary(sessionId: String) {}
    }

    private val fakeImageEngine = object : ImageInferenceEngine {
        override val isLoaded: Boolean = false
        override fun isModelAvailable(modelId: String): Boolean = false
        override suspend fun loadModel(modelId: String, useOpencl: Boolean): Result<Unit> =
            Result.failure(UnsupportedOperationException("no local model in test"))
        override fun unload() {}
        override suspend fun imageInference(imageBytes: ByteArray, systemPrompt: String, userPrompt: String, maxTokens: Int): String = ""
        override suspend fun imageInferenceWithTimeout(
            imageBytes: ByteArray,
            systemPrompt: String,
            userPrompt: String,
            maxTokens: Int,
            timeoutMs: Int,
        ): String = ""
    }

    private fun newEngine(
        provider: (() -> Boolean)? = null,
        externalTools: () -> List<ToolBase<*, *>> = { emptyList() },
        externalVersion: () -> Int = { 0 },
        externalSnapshot: (() -> Pair<Int, List<ToolBase<*, *>>>)? = null,
        promptBuilder: (List<ToolDescriptor>) -> String = RemoteChatEngine::buildChatSystemPrompt,
    ): RemoteChatEngine {
        val configurator = AgentConfigurator(
            dispatcherProvider = DispatcherProvider(),
            chatMemoryStore = fakeMemoryStore,
            imageEngineProvider = { fakeImageEngine },
            remoteImToolRegistryProvider = { ToolRegistry {} },
        ).apply {
            provider?.let { setOpenUiTurnNativeProvider(it) }
            updateRemoteRuntimeConfig(
                RemoteModelConfig(modelId = "test-model", baseUrl = "https://example.com/", apiKey = "test-key"),
            )
        }
        return RemoteChatEngine(
            configurator = configurator,
            chatToolDescriptors = emptyList(),
            chatToolRegistry = ToolRegistry {},
            chatPromptBuilder = promptBuilder,
            chatTools = emptyList(),
            externalChatToolsProvider = externalTools,
            externalToolSetVersionProvider = externalVersion,
            externalChatToolSnapshotProvider = externalSnapshot,
        )
    }

    @Test
    fun `wrapFinalOutput handles off passthrough on wrapping escaping language and valid programs`() {
        val plain = "你好呀，我是小浪\n\n含引号\"与反斜杠\\的纯文本"
        assertEquals(plain, RemoteChatEngine.wrapFinalOutput(plain, enabled = false, language = ReplyLanguage.SIMPLIFIED_CHINESE))

        val program = "// summary: 测试\nroot = Markdown(\"你好\")"
        assertEquals(program, RemoteChatEngine.wrapFinalOutput(program, enabled = false, language = ReplyLanguage.SIMPLIFIED_CHINESE))
        assertEquals(program, RemoteChatEngine.wrapFinalOutput(program, enabled = true, language = ReplyLanguage.SIMPLIFIED_CHINESE))

        val wrappedZh = RemoteChatEngine.wrapFinalOutput("你好呀，我是小浪", enabled = true, language = ReplyLanguage.SIMPLIFIED_CHINESE)
        assertTrue(wrappedZh.startsWith("// summary: 文本回复\n"))
        assertTrue(wrappedZh.contains("root = Markdown(\"你好呀，我是小浪\")"))

        val escaped = RemoteChatEngine.wrapFinalOutput("第一行\"引号\"\n第二行\\反斜杠", enabled = true, language = ReplyLanguage.SIMPLIFIED_CHINESE)
        assertTrue(escaped.contains("root = Markdown(\"第一行\\\"引号\\\"\\n第二行\\\\反斜杠\")"))

        val wrappedEn = RemoteChatEngine.wrapFinalOutput("hello", enabled = true, language = ReplyLanguage.ENGLISH)
        assertTrue(wrappedEn.startsWith("// summary: Text reply\n"))
    }

    @Test
    fun `effectiveOpenUiContract defaults to setting when no turn and ANDs with turn flag`() {
        assertTrue(RemoteChatEngine.effectiveOpenUiContract(settingOn = true, turn = null))
        assertFalse(RemoteChatEngine.effectiveOpenUiContract(settingOn = false, turn = null))
        assertFalse(
            RemoteChatEngine.effectiveOpenUiContract(
                settingOn = true,
                turn = ChatRoutingPolicy.RouteDecision.FullAgentLoop("intent:BROWSE_WEB", openUiContract = false),
            ),
        )
        assertTrue(
            RemoteChatEngine.effectiveOpenUiContract(
                settingOn = true,
                turn = ChatRoutingPolicy.RouteDecision.FullAgentLoop("intent:VIEW_PHOTOS", openUiContract = true),
            ),
        )
    }

    @Test
    fun `getChatAgent caches when switch unchanged and rebuilds on toggle`() {
        val defaultEngine = newEngine(provider = null)
        val cached = defaultEngine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)
        assertNotNull(cached)
        assertSame(cached, defaultEngine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE))

        var enabled = false
        val engine = newEngine(provider = { enabled })
        val off1 = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)
        assertSame(off1, engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE))

        enabled = true
        val on1 = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)
        assertNotSame(off1, on1)

        enabled = false
        val off2 = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)
        assertNotSame(on1, off2)
    }

    @Test
    fun `external catalog version rebuilds agent with dynamic tool in prompt`() {
        var version = 0
        val prompts = mutableListOf<List<ToolDescriptor>>()
        val externalTool = object : Tool<JsonObject, String>(
            argsType = typeToken<JsonObject>(),
            resultType = typeToken<String>(),
            descriptor = ToolDescriptor("mcp_weather__show_map", "show map"),
        ) {
            override suspend fun execute(args: JsonObject): String = "sunny"
        }
        val engine = newEngine(
            externalTools = { if (version == 0) emptyList() else listOf(externalTool) },
            externalVersion = { version },
            promptBuilder = { descriptors ->
                prompts += descriptors
                RemoteChatEngine.buildChatSystemPrompt(descriptors)
            },
        )
        val before = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)

        version = 1
        val after = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)

        assertNotSame(before, after)
        assertTrue(prompts.last().any { it.name == "mcp_weather__show_map" })
        assertSame(after, engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE))
    }

    @Test
    fun `atomic external snapshot supplies version and tools together`() {
        var version = 0
        var snapshotCalls = 0
        val externalTool = object : Tool<JsonObject, String>(
            argsType = typeToken<JsonObject>(),
            resultType = typeToken<String>(),
            descriptor = ToolDescriptor("mcp_weather__show_map", "show map"),
        ) {
            override suspend fun execute(args: JsonObject): String = "sunny"
        }
        val engine = newEngine(
            externalSnapshot = {
                snapshotCalls += 1
                version to if (version == 0) emptyList() else listOf(externalTool)
            },
        )
        val before = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)

        version = 1
        val after = engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE)

        assertNotSame(before, after)
        assertSame(after, engine.getChatAgent(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE))
        assertEquals(3, snapshotCalls)
    }
}
