package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.inference.remote.ChatStreamEvent
import com.mamba.picme.agent.core.inference.remote.StreamChatResult
import com.mamba.picme.agent.core.inference.remote.koog.AgentHandoffRequestedException
import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudFrame
import com.mamba.picme.domain.chat.streaming.AgUiFrame
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * HYBRID 回合协调器（spec §11.4）：零步移交 / 本地安全点移交 / 本地直接结束三条路径。
 */
class ChatViewModelHybridTurnTest : ChatViewModelTestBase() {

    override val initialToken: String = "token"
    override val cloudAgentApi = HybridFakeApi()
    override val deviceToolExecutor = DeviceToolExecutor(
        gallerySummary = { "相册 42 张" },
        searchMedia = { _, _, _, _, _, _ -> "找到 0 张" },
        refineSearch = { _, _, _ -> "error: no base" },
        runGalleryScript = { _ -> "{}" },
    )

    class HybridFakeApi : CloudAgentApi {
        var openLeaseCalls = 0
        var closeLeaseCalls = 0
        var createSessionCalls = 0
        /** 队首优先消费的 openLease 失败文案（模拟终态会话 409）。 */
        val leaseFailures = ArrayDeque<String>()
        val handoffBodies = mutableListOf<String>()
        var startCalls = 0
        /** 置 true：云端段挂起直到回合被取消（模拟停止按钮）。 */
        var startSuspends = false
        var cancelRoundLatch = java.util.concurrent.CountDownLatch(1)
        var startScript: ((AgUiFrame) -> Unit) -> Result<Unit> = { _ -> Result.success(Unit) }

        override suspend fun openLease(token: String, sessionId: String, turnId: String, owner: String): Result<JSONObject> {
            openLeaseCalls++
            return leaseFailures.removeFirstOrNull()?.let { Result.failure(RuntimeException(it)) }
                ?: Result.success(JSONObject().put("lease", "ok"))
        }

        override suspend fun requestHandoff(
            token: String, sessionId: String, turnId: String, target: String, reason: String, checkpointJson: String,
        ): Result<JSONObject> {
            handoffBodies += checkpointJson
            return Result.success(JSONObject().put("handoff_id", "ho-1").put("checkpoint_hash", "h"))
        }

        override suspend fun startHandoffSegment(
            token: String, sessionId: String, handoffId: String, byokApiKey: String?, replyLanguage: String?, onFrame: (AgUiFrame) -> Unit,
        ): Result<Unit> {
            startCalls++
            if (startSuspends) awaitCancellation()
            return startScript(onFrame)
        }

        override suspend fun closeLease(token: String, sessionId: String, turnId: String, owner: String, epoch: Long): Result<JSONObject> {
            closeLeaseCalls++
            return Result.success(JSONObject())
        }

        override suspend fun cancelRound(token: String): Result<Boolean> {
            cancelRoundLatch.countDown()
            return Result.success(true)
        }
        override val agUiEndpointSupported: Boolean = true
        override fun markAgUiEndpointUnsupported() = Unit
        override suspend fun createSession(token: String, channel: String, model: String, byokBaseUrl: String): Result<JSONObject> {
            createSessionCalls++
            return Result.success(JSONObject().put("session_id", "s_$createSessionCalls"))
        }
        override suspend fun getEvents(token: String, sessionId: String, after: Long, limit: Int) = Result.success(emptyList<JSONObject>())
        override suspend fun getFinalProgram(token: String, sessionId: String) = Result.success(JSONObject())
        override suspend fun finish(token: String, sessionId: String) = Result.success(Unit)
        override suspend fun postMessage(
            token: String,
            sessionId: String,
            content: String,
            byokApiKey: String?,
            replyLanguage: String?,
            onFrame: (CloudFrame) -> Unit,
        ): Result<Unit> {
            onFrame(CloudFrame.Done("running")); return Result.success(Unit)
        }
        override suspend fun postMessageV2(
            token: String,
            sessionId: String,
            content: String,
            byokApiKey: String?,
            replyLanguage: String?,
            onFrame: (AgUiFrame) -> Unit,
        ): Result<Unit> =
            Result.success(Unit)
        override suspend fun postToolResult(
            token: String,
            sessionId: String,
            requestId: String,
            ok: Boolean,
            result: String,
        ): Result<Unit> = Result.success(Unit)
    }

    private fun textBlock(messageId: String, vararg chunks: String): List<AgUiFrame> = buildList {
        add(AgUiFrame.TextMessageStart(messageId, "assistant"))
        chunks.forEach { add(AgUiFrame.TextMessageContent(messageId, it)) }
        add(AgUiFrame.TextMessageEnd(messageId))
    }

    private val runFinished = AgUiFrame.RunFinished(
        "s_1", "run-abc",
        buildJsonObject { put("prompt_tokens", 100); put("completion_tokens", 50); put("elapsed_ms", 2000); put("openui_lang_version", 2) },
    )

    @Before
    fun stubHybridSettings() {
        every { userSettingsRepository.cloudAgentEnabledFlow } returns flowOf(true)
        every { userSettingsRepository.hybridTurnEnabledFlow } returns flowOf(false)
        every { userSettingsRepository.cloudAgUiEnabledFlow } returns flowOf(true)
        every { userSettingsRepository.cloudAgentByokConsentFlow } returns flowOf(false)
        every { userSettingsRepository.aiAgentRemoteModelConfigsFlow } returns flowOf("")
        every { userSettingsRepository.aiAgentSelectedRemoteModelFlow } returns flowOf("")
        coEvery { chatMessageDao.insertMessage(capture(inserted)) } answers { }
    }

    private val inserted = mutableListOf<ChatMessageEntity>()
    private fun agentRows() = inserted.filter { it.role == "agent" }

    @Test
    fun `explicit prefix hands off at zero steps without calling the local engine`() = runTest {
        cloudAgentApi.startScript = { onFrame ->
            textBlock("m1", "云端答复").forEach(onFrame)
            onFrame(runFinished)
            Result.success(Unit)
        }
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("!hybrid 帮我做相册")
        advanceUntilIdle()

        val engine = orchestrator.remoteChatEngine
        coVerify(exactly = 0) { engine.streamChat(any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(1, cloudAgentApi.openLeaseCalls)
        assertEquals(1, cloudAgentApi.handoffBodies.size)
        assertTrue(cloudAgentApi.handoffBodies.single().contains("帮我做相册"))
        assertEquals(1, cloudAgentApi.startCalls)
        val rows = agentRows()
        assertEquals(listOf("云端答复"), rows.map { it.content })
        assertEquals("cloud_agent", rows.single().modelUsed)
    }

    @Test
    fun `explicit handoff edge after a tool round hands off with the real result in the checkpoint`() = runTest {
        every { userSettingsRepository.hybridTurnEnabledFlow } returns flowOf(true)
        coEvery { orchestrator.remoteChatEngine.hybridAppliesTo(any(), any()) } returns true // 路由判定云端擅长
        cloudAgentApi.startScript = { onFrame ->
            textBlock("m1", "云端答复").forEach(onFrame)
            onFrame(runFinished)
            Result.success(Unit)
        }
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            val onEvent = thirdArg<(ChatStreamEvent) -> Unit>()
            onEvent(ChatStreamEvent.ToolCallStarted("get_gallery_summary", "{}"))
            onEvent(ChatStreamEvent.ToolCallFinished("get_gallery_summary", "共 9468 个媒体（9117 张照片，351 个视频）"))
            Result.failure(AgentHandoffRequestedException())
        }
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("看看我相册里有多少张照片")
        advanceUntilIdle()

        // 先取 engine mock 再 verify：hybridAppliesTo 预判也经 remoteChatEngine getter，链式 verify 会把它算进去
        val engine = orchestrator.remoteChatEngine
        coVerify(exactly = 1) {
            engine.streamChat(
                any(), any(), any(), eq(2),
                match { it?.contains("端侧段") == true },
                eq(true), eq(false), any(),
            )
        }
        val body = cloudAgentApi.handoffBodies.single()
        assertTrue(body.contains("get_gallery_summary"))
        assertTrue("real local result must travel in the checkpoint", body.contains("共 9468 个媒体"))
        assertEquals(1, cloudAgentApi.startCalls)
        assertEquals("云端答复", agentRows().single().content)
    }

    @Test
    fun `hybrid local segment timeout hands off with the collected tool calls instead of hanging`() = runTest {
        // 2026-12-04 真机：设备 IO 饥饿时本地段工具执行挂起——引擎 25s 超时后协调器按移交处理而非卡死
        every { userSettingsRepository.hybridTurnEnabledFlow } returns flowOf(true)
        coEvery { orchestrator.remoteChatEngine.hybridAppliesTo(any(), any()) } returns true
        cloudAgentApi.startScript = { onFrame ->
            textBlock("m1", "云端答复").forEach(onFrame)
            onFrame(runFinished)
            Result.success(Unit)
        }
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            @Suppress("UNCHECKED_CAST")
            val onEvent = thirdArg<(ChatStreamEvent) -> Unit>()
            val onHybridActive = invocation.args[7] as (Boolean) -> Unit
            onHybridActive(true)
            onEvent(ChatStreamEvent.ToolCallStarted("search_media", "{}"))
            Result.failure(RuntimeException("处理超时（25秒），请稍后重试")) // 引擎 processChatReAct 的超时失败形态
        }
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("帮我做一份去年旅行精选相册")
        advanceUntilIdle()

        assertEquals(1, cloudAgentApi.handoffBodies.size)
        assertTrue(cloudAgentApi.handoffBodies.single().contains("search_media"))
        assertEquals(1, cloudAgentApi.startCalls)
        assertEquals("云端答复", agentRows().single().content)
    }

    @Test
    fun `pre-judgment says local so the turn never opens a lease or hands off`() = runTest {
        // 预判未进协同（简单浏览）→ 走正常本地流程：不开租约、不移交；引擎超时按普通错误上屏
        every { userSettingsRepository.hybridTurnEnabledFlow } returns flowOf(true)
        coEvery { orchestrator.remoteChatEngine.hybridAppliesTo(any(), any()) } returns false
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            Result.failure(RuntimeException("处理超时（25秒），请稍后重试"))
        }
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("找去年夏天的照片")
        advanceUntilIdle()

        assertEquals(0, cloudAgentApi.openLeaseCalls)
        assertEquals(0, cloudAgentApi.handoffBodies.size)
        assertEquals("error", agentRows().single().modelUsed)
    }

    @Test
    fun `terminal cloud session is recreated before the lease is opened`() = runTest {
        // 场景（2026-12-03 真机）：上一回合云端段熔断把会话置终态 → 下一条协同消息 openLease 409 session_terminal
        cloudAgentApi.startScript = { onFrame ->
            textBlock("m1", "云端答复").forEach(onFrame)
            onFrame(runFinished)
            Result.success(Unit)
        }
        cloudAgentApi.leaseFailures.addLast("""HTTP 409: {"error":"session_terminal","status":"error"}""")
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("!hybrid 继续")
        advanceUntilIdle()

        assertEquals("dead session replaced by a fresh one", 2, cloudAgentApi.createSessionCalls)
        assertEquals("lease retried once on the fresh session", 2, cloudAgentApi.openLeaseCalls)
        assertEquals(1, cloudAgentApi.handoffBodies.size)
        assertEquals("云端答复", agentRows().single().content)
    }

    @Test
    fun `local direct answer completes the turn locally without handoff`() = runTest {
        every { userSettingsRepository.hybridTurnEnabledFlow } returns flowOf(true)
        coEvery { orchestrator.remoteChatEngine.hybridAppliesTo(any(), any()) } returns true
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            val onEvent = thirdArg<(ChatStreamEvent) -> Unit>()
            onEvent(ChatStreamEvent.TextSnapshot("本地答复"))
            val onHybridActive = invocation.args[7] as (Boolean) -> Unit
            onHybridActive(false) // 预判：简单请求不进协同
            Result.success(StreamChatResult(fullResponse = "本地答复"))
        }
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("你好")
        advanceUntilIdle()

        assertEquals(1, cloudAgentApi.openLeaseCalls)
        assertEquals(0, cloudAgentApi.handoffBodies.size)
        assertEquals(0, cloudAgentApi.startCalls)
        assertEquals(1, cloudAgentApi.closeLeaseCalls)
        assertEquals("本地答复", agentRows().single().content)
    }

    @Test
    fun `stopping during the cloud segment tells the server to cancel the round`() = runTest {
        val api = cloudAgentApi
        api.startSuspends = true
        advanceUntilIdle()
        val vm = newViewModel()
        vm.sendMessage("!hybrid 帮我做相册")
        advanceUntilIdle()
        assertEquals(1, api.startCalls)

        vm.stopGeneration()
        advanceUntilIdle()

        assertTrue("server was not told to cancel the running round", api.cancelRoundLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }
}
