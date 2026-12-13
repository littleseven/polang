package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.inference.remote.StreamChatResult
import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudFrame
import com.mamba.picme.domain.chat.streaming.AgUiFrame
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelCloudTurnTest : ChatViewModelTestBase() {

    override val initialToken: String = "token"
    override val cloudAgentApi = FakeCloudAgentApi()
    override val deviceToolExecutor = DeviceToolExecutor(
        gallerySummary = { "相册 42 张" },
        searchMedia = { _, _, _, _, _, _ -> "找到 0 张" },
        refineSearch = { _, _, _ -> "error: no base" },
        runGalleryScript = { _ -> "{}" },
    )

    class FakeCloudAgentApi : CloudAgentApi {
        var v2CallCount = 0
        var cancelRoundCalls = 0
        var createSessionCalls = 0
        /** 非空时 postMessageV2 先挂起等闸门（供停止/在跑态确定性测试；取消即中断）。 */
        var v2Gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        /** 取消通知探针（停止路径走独立 IO 协程，runTest 虚拟时钟等不到——用真实 latch 等待）。 */
        val cancelSignal = java.util.concurrent.CountDownLatch(1)
        var v2Script: (Int, (AgUiFrame) -> Unit) -> Result<Unit> = { _, _ -> Result.success(Unit) }

        override suspend fun cancelRound(token: String): Result<Boolean> {
            cancelRoundCalls++
            cancelSignal.countDown()
            return Result.success(true)
        }

        override val agUiEndpointSupported: Boolean = true
        override fun markAgUiEndpointUnsupported() = Unit

        override suspend fun createSession(token: String, channel: String, model: String, byokBaseUrl: String): Result<JSONObject> {
            createSessionCalls++
            return Result.success(JSONObject().put("session_id", "s_$createSessionCalls"))
        }
        override suspend fun getEvents(token: String, sessionId: String, after: Long, limit: Int) =
            Result.success(emptyList<JSONObject>())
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
            onFrame(CloudFrame.Done("running"))
            return Result.success(Unit)
        }

        override suspend fun postMessageV2(
            token: String,
            sessionId: String,
            content: String,
            byokApiKey: String?,
            replyLanguage: String?,
            onFrame: (AgUiFrame) -> Unit,
        ): Result<Unit> {
            v2CallCount++
            v2Gate?.await()
            return v2Script(v2CallCount, onFrame)
        }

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

    private fun runFinished() = AgUiFrame.RunFinished(
        "s_1",
        "run-abc",
        buildJsonObject {
            put("prompt_tokens", 100)
            put("completion_tokens", 50)
            put("elapsed_ms", 2000)
            put("openui_lang_version", 2)
        },
    )

    private fun programBlock(): List<AgUiFrame> =
        textBlock("stream-1", "// summary: 统计\nroot = Card([", "Text(\"hi\")])")

    @Before
    fun stubCloudSettings() {
        every { userSettingsRepository.cloudAgentEnabledFlow } returns flowOf(true)
        every { userSettingsRepository.cloudAgUiEnabledFlow } returns flowOf(true)
        every { userSettingsRepository.cloudAgentByokConsentFlow } returns flowOf(false)
        every { userSettingsRepository.aiAgentRemoteModelConfigsFlow } returns flowOf("")
        every { userSettingsRepository.aiAgentSelectedRemoteModelFlow } returns flowOf("")
    }

    private fun captureInserts(): MutableList<ChatMessageEntity> {
        val inserted = mutableListOf<ChatMessageEntity>()
        coEvery { chatMessageDao.insertMessage(capture(inserted)) } answers { }
        return inserted
    }

    private fun assistantRows(inserted: List<ChatMessageEntity>) = inserted.filter { it.role == "agent" }

    @Test
    fun `cloud turn persists text card text in order with performance only on last row`() = runTest {
        stubCloudSettings()
        cloudAgentApi.v2Script = { _, onFrame ->
            textBlock("m1", "导语").forEach(onFrame)
            programBlock().forEach(onFrame)
            textBlock("m2", "尾随").forEach(onFrame)
            onFrame(runFinished())
            Result.success(Unit)
        }
        val inserted = captureInserts()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()

        val rows = assistantRows(inserted)
        assertEquals(emptyList<String>(), rows.filter { it.modelUsed == "error" }.map { it.content })
        assertEquals(1, rows.size)
        assertEquals(listOf("data_artifact"), rows.map { it.type })
        assertEquals(listOf("cloud_agent"), rows.map { it.modelUsed })
        val parts = rows.single().decodeParts()
        assertEquals(listOf("导语", "尾随"), parts.filterIsInstance<MessagePart.Text>().map { it.markdown })
        assertEquals(1, parts.filterIsInstance<MessagePart.ArtifactRef>().size)
        assertEquals(100L, JSONObject(rows[0].metadata ?: "{}").optLong("prompt_len"))
        assertEquals(1, cloudAgentApi.v2CallCount)
    }

    @Test
    fun `cloud error keeps card queue but drops trailing text`() = runTest {
        stubCloudSettings()
        cloudAgentApi.v2Script = { _, onFrame ->
            textBlock("m1", "导语").forEach(onFrame)
            programBlock().forEach(onFrame)
            textBlock("m2", "不应落库").forEach(onFrame)
            onFrame(AgUiFrame.RunError("server failure", code = "internal_error"))
            Result.success(Unit)
        }
        val inserted = captureInserts()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()

        val rows = assistantRows(inserted)
        assertEquals(listOf("data_artifact", "text"), rows.map { it.type })
        assertEquals("server failure", rows.last().content)
        assertFalse(rows.any { it.content.contains("不应落库") })
    }

    @Test
    fun `invalid session retry resets previous answer and does not duplicate rows`() = runTest {
        stubCloudSettings()
        cloudAgentApi.v2Script = { call, onFrame ->
            if (call == 1) {
                textBlock("m1", "旧回答").forEach(onFrame)
                Result.failure(RuntimeException("HTTP 404: {\"error\":\"session_not_found\"}"))
            } else {
                textBlock("m2", "新回答").forEach(onFrame)
                onFrame(runFinished())
                Result.success(Unit)
            }
        }
        val inserted = captureInserts()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()

        val rows = assistantRows(inserted)
        assertEquals(2, cloudAgentApi.v2CallCount)
        assertEquals(1, rows.size)
        assertEquals("新回答", rows.single().decodeParts().filterIsInstance<MessagePart.Text>().single().markdown)
        assertFalse(rows.any { it.content.contains("旧回答") })
    }

    @Test
    fun `terminal session 409 drops the dead cloud session and retries once on a fresh one`() = runTest {
        stubCloudSettings()
        cloudAgentApi.v2Script = { call, onFrame ->
            if (call == 1) {
                // 上一回合云端段熔断/异常已把会话置终态 error，同会话再发直接 409 session_terminal
                Result.failure(RuntimeException("""HTTP 409: {"error":"session_terminal","status":"error"}"""))
            } else {
                textBlock("m1", "新回答").forEach(onFrame)
                onFrame(runFinished())
                Result.success(Unit)
            }
        }
        val inserted = captureInserts()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()

        assertEquals("dead session must be replaced, not reused", 2, cloudAgentApi.createSessionCalls)
        assertEquals("exactly one recreate retry", 2, cloudAgentApi.v2CallCount)
        assertEquals("terminal is not a round-in-flight, no cancel round-trip", 0, cloudAgentApi.cancelRoundCalls)
        val rows = assistantRows(inserted)
        assertEquals(1, rows.size)
        assertEquals("新回答", rows.single().decodeParts().filterIsInstance<MessagePart.Text>().single().markdown)
        assertFalse(rows.any { it.content.contains("session_terminal") })
    }

    @Test
    fun `round in flight cancels the stale round and retries once on the same session`() = runTest {
        stubCloudSettings()
        cloudAgentApi.v2Script = { call, onFrame ->
            if (call == 1) {
                // 服务端仍持有上一轮租约（端侧停止只断本地流/进程重启丢映射等形态）
                Result.failure(RuntimeException("""HTTP 409: {"error":"round_in_flight","message":"previous round still running","retry_after":"15"}"""))
            } else {
                textBlock("m1", "新回答").forEach(onFrame)
                onFrame(runFinished())
                Result.success(Unit)
            }
        }
        val inserted = captureInserts()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()

        assertEquals("stale round must be explicitly cancelled", 1, cloudAgentApi.cancelRoundCalls)
        assertEquals("exactly one preemptive retry", 2, cloudAgentApi.v2CallCount)
        val rows = assistantRows(inserted)
        assertEquals(1, rows.size)
        assertEquals("新回答", rows.single().decodeParts().filterIsInstance<MessagePart.Text>().single().markdown)
        assertEquals("cloud_agent", rows.single().modelUsed)
    }

    @Test
    fun `round in flight retry still busy falls back to the wait hint without endless retry`() = runTest {
        stubCloudSettings()
        every { context.getString(com.mamba.picme.R.string.cloud_agent_round_in_flight) } returns "上一轮还在跑"
        cloudAgentApi.v2Script = { _, _ ->
            Result.failure(RuntimeException("""HTTP 409: {"error":"round_in_flight"}"""))
        }
        val inserted = captureInserts()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()

        assertEquals("only one preempt attempt, no retry loop", 1, cloudAgentApi.cancelRoundCalls)
        assertEquals(2, cloudAgentApi.v2CallCount)
        val rows = assistantRows(inserted)
        assertEquals(listOf("上一轮还在跑" to "error"), rows.map { it.content to it.modelUsed })
    }

    @Test
    fun `stopGeneration notifies the server to cancel the in-flight cloud round`() = runTest {
        stubCloudSettings()
        // 首轮挂起（等不到 Done），用户点停止
        cloudAgentApi.v2Gate = kotlinx.coroutines.CompletableDeferred()
        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("整理照片")
        advanceUntilIdle()
        assertEquals(1, cloudAgentApi.v2CallCount)

        vm.stopGeneration()
        advanceUntilIdle()

        // 本地断流不等于服务端停轮：必须显式通知（独立 IO 协程，真实 latch 等待）
        assertTrue(
            "stop must notify the server to release the per-user round lease",
            cloudAgentApi.cancelSignal.await(5, java.util.concurrent.TimeUnit.SECONDS),
        )
        assertEquals(1, cloudAgentApi.cancelRoundCalls)
    }

    /** 本地回合替身：远程引擎直接回一句话（同 ChatViewModelLocalTurnOpenUiTest.stubStreamRound），只为让本地循环走完。 */
    private fun stubLocalRound() {
        coEvery { chatSessionDao.getSession("default") } returns
            ChatSessionEntity(sessionId = "default", title = "New Chat")
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any()) } coAnswers {
            Result.success(StreamChatResult(fullResponse = "好的，这就继续。"))
        }
    }

    @Test
    fun `清理对话里的「执行吧」留在本地，不上云`() = runTest {
        stubCloudSettings()
        stubLocalRound()
        // 会话里已经有 AI 清理方案卡 / 战报卡：接续指令是对它说的，而云端没有 execute_cleanup_plan——留在本地循环
        coEvery { chatMessageDao.hasCleanupCards(any()) } returns true
        val vm = newViewModel()
        advanceUntilIdle()

        vm.sendMessage("执行吧")
        advanceUntilIdle()

        assertEquals("接续指令不送云端", 0, cloudAgentApi.v2CallCount)
        coVerify(exactly = 1) { orchestrator.remoteChatEngine.streamChat(any(), any(), any()) } // 走的是本地循环
    }

    @Test
    fun `没有清理卡的会话里「执行吧」照常上云`() = runTest {
        stubCloudSettings()
        // 没有清理卡时「执行吧」可能在说别的事：不拦，照常走云端 Agent
        coEvery { chatMessageDao.hasCleanupCards(any()) } returns false
        val vm = newViewModel()
        advanceUntilIdle()

        vm.sendMessage("执行吧")
        advanceUntilIdle()

        assertEquals(1, cloudAgentApi.v2CallCount)
    }

    @Test
    fun `云端开关关着时不查会话里的清理卡`() = runTest {
        // 「有没有清理卡」只为「云端回合要不要让给本地」这一个判断服务：开关关着时没有云端回合可让，
        // 哪怕消息像接续指令也不多这一次数据库读
        every { userSettingsRepository.cloudAgentEnabledFlow } returns flowOf(false)
        stubLocalRound()
        val vm = newViewModel()
        advanceUntilIdle()

        vm.sendMessage("执行吧")
        advanceUntilIdle()

        coVerify(exactly = 0) { chatMessageDao.hasCleanupCards(any()) }
        assertEquals(0, cloudAgentApi.v2CallCount)
        coVerify(exactly = 1) { orchestrator.remoteChatEngine.streamChat(any(), any(), any()) } // 照常走本地循环
    }

    @Test
    fun `cloud step replaces thinking placeholder with empty answer`() = runTest {
        stubCloudSettings()
        every { context.getString(any()) } returns "思考中…"
        val vm = newViewModel()
        advanceUntilIdle()
        var contentAtStep: String? = null
        var thinkingAtStep: Boolean? = null
        var stepCountAtStep = 0
        cloudAgentApi.v2Script = { _, onFrame ->
            onFrame(AgUiFrame.ToolCallStart("act-1", "search_media"))
            contentAtStep = vm.streamingMessage.value?.content
            thinkingAtStep = vm.streamingMessage.value?.isThinking
            stepCountAtStep = vm.streamingMessage.value?.agentSteps?.size ?: 0
            onFrame(runFinished())
            Result.success(Unit)
        }

        vm.sendMessage("找照片")
        advanceUntilIdle()

        assertEquals("", contentAtStep)
        assertEquals(false, thinkingAtStep)
        assertEquals(1, stepCountAtStep)
    }

}
