package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.prompt.message.Message
import com.mamba.picme.agent.core.inference.remote.react.RemoteReActAgentConfig
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.agent.core.platform.storage.ChatMemoryStore
import com.mamba.picme.domain.chat.openui.OpenUiProgramGuard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * U2-2：KoogChatAgent OpenUI turn-native 开关契约——config 两字段、prompt 组装、策略配置选择。
 */
class KoogChatAgentOpenUiTurnNativeTest {

    private val fakeMemoryStore = object : ChatMemoryStore {
        override suspend fun load(sessionId: String): List<Message> = emptyList()
        override suspend fun save(sessionId: String, messages: List<Message>) {}
        override suspend fun clear(sessionId: String) {}
        override suspend fun loadSummary(sessionId: String): SessionCompaction? = null
        override suspend fun saveSummary(sessionId: String, summary: SessionCompaction) {}
        override suspend fun clearSummary(sessionId: String) {}
    }

    private val skillSection = "可用技能（SKILL）清单标记段"

    private fun agent(
        openUiTurnNative: Boolean,
        replyLanguage: ReplyLanguage = ReplyLanguage.SIMPLIFIED_CHINESE,
        skillSection: String? = null,
    ): KoogChatAgent = KoogChatAgent(
        config = RemoteReActAgentConfig.Builder()
            .apiKey("test-key")
            .baseUrl("https://example.com/")
            .modelName("test-model")
            .systemPrompt("BASE")
            .openUiTurnNative(openUiTurnNative)
            .replyLanguage(replyLanguage)
            .skillPromptProvider(skillSection?.let { section -> { section } })
            .build(),
        toolRegistry = ToolRegistry {},
        memoryStore = fakeMemoryStore,
    )

    @Test
    fun `config defaults and builder setters carry openUiTurnNative and replyLanguage`() {
        val defaultConfig = RemoteReActAgentConfig.Builder()
            .apiKey("test-key")
            .baseUrl("https://example.com/")
            .build()
        assertFalse(defaultConfig.openUiTurnNative)
        assertEquals(ReplyLanguage.SIMPLIFIED_CHINESE, defaultConfig.replyLanguage)

        val customConfig = RemoteReActAgentConfig.Builder()
            .apiKey("test-key")
            .baseUrl("https://example.com/")
            .openUiTurnNative(true)
            .replyLanguage(ReplyLanguage.FRENCH)
            .build()
        assertTrue(customConfig.openUiTurnNative)
        assertEquals(ReplyLanguage.FRENCH, customConfig.replyLanguage)
    }

    @Test
    fun `composeSystemPrompt handles flag off flag on language and per-turn openUiContract`() {
        val offAgent = agent(openUiTurnNative = false, skillSection = skillSection)
        assertEquals(
            composeChatSystemPrompt("BASE", "快照", "摘要", skillSection),
            offAgent.composeSystemPrompt("快照", "摘要", null, skillSection),
        )
        assertFalse(offAgent.composeSystemPrompt(null, null, null, null).contains("模式覆盖"))

        val onAgent = agent(openUiTurnNative = true, skillSection = skillSection)
        val prompt = onAgent.composeSystemPrompt("快照", "摘要", null, skillSection)
        val skillIdx = prompt.indexOf(skillSection)
        val contractIdx = prompt.indexOf("OpenUI Lang 1.0 程序")
        val languageIdx = prompt.indexOf("App 界面语言为简体中文。")
        assertTrue(skillIdx in 0 until contractIdx && languageIdx > contractIdx)
        assertTrue(prompt.contains("你是 PoLang 相册 AI 助手。"))
        assertFalse(prompt.contains("server_time"))
        assertFalse(prompt.contains("模式覆盖（优先级高于上文"))

        val withoutContract = onAgent.composeSystemPrompt("快照", "摘要", null, skillSection, openUiContract = false)
        assertEquals(composeChatSystemPrompt("BASE", "快照", "摘要", skillSection), withoutContract)
        assertFalse(withoutContract.contains("OpenUI Lang 1.0 程序"))

        val enPrompt = agent(openUiTurnNative = true, replyLanguage = ReplyLanguage.ENGLISH)
            .composeSystemPrompt(null, null, null, null)
        assertTrue(enPrompt.contains("The app's UI language is English"))
        assertFalse(enPrompt.contains("App 界面语言为简体中文"))
    }

    @Test
    fun `chatReActStrategyConfig selects streaming corrector and per-agent guard reset`() {
        val loopGuard = ToolLoopGuard()
        assertEquals(
            PoLangReActStrategyConfig(
                toolLoopGuard = loopGuard,
                parallelReadOnlyTools = ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS,
            ),
            chatReActStrategyConfig(openUiTurnNative = false, openUiGuard = OpenUiProgramGuard(), toolLoopGuard = loopGuard),
        )

        val guard = OpenUiProgramGuard()
        val onConfig = chatReActStrategyConfig(openUiTurnNative = true, openUiGuard = guard, toolLoopGuard = loopGuard)
        assertTrue(onConfig.streaming)
        assertNotNull(onConfig.finalOutputCorrector)
        assertNotNull(onConfig.onStreamingFallback)
        assertSame(loopGuard, onConfig.toolLoopGuard)

        val corrector = onConfig.finalOutputCorrector!!
        assertNotNull(corrector.correctionGateError("裸文本不是程序"))
        corrector.markCorrected()
        assertNull(corrector.correctionGateError("仍是裸文本"))
        guard.reset()
        assertNotNull(corrector.correctionGateError("复位后应恢复门控"))

        val noContract = chatReActStrategyConfig(
            openUiTurnNative = true, openUiGuard = guard, toolLoopGuard = loopGuard, openUiContract = false,
        )
        assertTrue(noContract.streaming)
        assertNull(noContract.finalOutputCorrector)
        assertNotNull(noContract.onStreamingFallback)
        assertSame(loopGuard, noContract.toolLoopGuard)
        assertEquals(ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS, onConfig.parallelReadOnlyTools)
        assertEquals(ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS, noContract.parallelReadOnlyTools)
    }
}
