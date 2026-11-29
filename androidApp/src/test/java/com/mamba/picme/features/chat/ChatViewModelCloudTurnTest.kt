package com.mamba.picme.features.chat

import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudFrame
import com.mamba.picme.domain.chat.streaming.AgUiFrame
import io.mockk.coEvery
import io.mockk.every
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        var v2Script: (Int, (AgUiFrame) -> Unit) -> Result<Unit> = { _, _ -> Result.success(Unit) }

        override val agUiEndpointSupported: Boolean = true
        override fun markAgUiEndpointUnsupported() = Unit

        override suspend fun createSession(token: String, channel: String, model: String, byokBaseUrl: String) =
            Result.success(JSONObject().put("session_id", "s_1"))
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
    fun `cloud turn persists text card text in order with performance only on first row`() = runTest {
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
        assertEquals(listOf("text", "data_genui_program", "text"), rows.map { it.type })
        assertEquals(listOf("cloud_agent", "cloud_agent", "cloud_agent"), rows.map { it.modelUsed })
        assertEquals(100L, JSONObject(rows[0].metadata ?: "{}").optLong("prompt_len"))
        assertNull(rows[1].metadata)
        assertNull(rows[2].metadata)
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
        assertEquals(listOf("text", "data_genui_program", "text"), rows.map { it.type })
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
        assertEquals("新回答", rows.single().content)
        assertFalse(rows.any { it.content.contains("旧回答") })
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
