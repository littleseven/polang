package com.mamba.picme.features.cloudagent

import com.mamba.picme.BuildConfig
import com.mamba.picme.R
import com.mamba.picme.agent.core.remote.config.RemoteModelConfigs
import com.mamba.picme.agent.core.remote.config.RemoteModelSelectionKeys
import com.mamba.picme.agent.core.remote.config.RemoteModelSelectionResolver
import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudFrame
import com.mamba.picme.domain.chat.AgentStepStatus
import com.mamba.picme.domain.model.AppLanguage
import com.mamba.picme.domain.repository.UserSettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CloudAgentChatViewModelTest {

    private val tokenFlow = MutableStateFlow("pl-token")
    private val configsFlow = MutableStateFlow("")
    private val selectedFlow = MutableStateFlow("")
    private val consentFlow = MutableStateFlow(false)
    private val repository: UserSettingsRepository = mockk {
        every { serverAuthTokenFlow } answers { tokenFlow }
        every { aiAgentRemoteModelConfigsFlow } answers { configsFlow }
        every { aiAgentSelectedRemoteModelFlow } answers { selectedFlow }
        coEvery { resolveAgentModel(any()) } answers {
            RemoteModelSelectionResolver.resolve(
                firstArg(),
                RemoteModelSelectionKeys(defaultKey = selectedFlow.value),
                RemoteModelConfigs.fromJson(configsFlow.value),
            )
        }
        every { cloudAgentByokConsentFlow } answers { consentFlow }
        // send() 现读界面语言上报 X-App-Language（2026-11-22 OpenUI 多语言批次）
        every { appLanguageFlow } answers { MutableStateFlow(AppLanguage.SYSTEM) }
        // AG-UI 回滚闸（2026-11-28 M2）：默认 true=优先 v2（FakeApi v2 默认路由缺失 → 回落 v1）
        every { cloudAgUiEnabledFlow } answers { MutableStateFlow(true) }
    }

    /** 假客户端：记录调用，frames 脚本化。 */
    private class FakeApi : CloudAgentApi {
        var createdChannel: String? = null
        var createdModel: String? = null
        var createdBaseUrl: String? = null
        var sentByokKey: String? = null
        var postCount = 0
        /** 显式取消调用计数 + 探针（停止路径走独立 IO 协程，用真实 latch 等待）。 */
        var cancelRoundCalls = 0
        val cancelSignal = java.util.concurrent.CountDownLatch(1)
        /** 非空时 postMessage 先挂起等闸门，供 inFlight 确定性测试。 */
        var gate: CompletableDeferred<Unit>? = null
        val toolResults = mutableListOf<Triple<String, Boolean, String>>()
        val finishedSessions = mutableListOf<String>()
        /** 非空时 finish 完成即 complete，供 onCleared 独立协程确定性等待。 */
        var finishSignal: CompletableDeferred<String>? = null
        var framesScript: suspend (CloudAgentChatViewModelTest.FakeApi, (CloudFrame) -> Unit) -> Unit =
            { _, onFrame -> onFrame(CloudFrame.Done("running")) }

        override suspend fun createSession(token: String, channel: String, model: String, byokBaseUrl: String): Result<JSONObject> {
            createdChannel = channel; createdModel = model; createdBaseUrl = byokBaseUrl
            return Result.success(JSONObject().put("session_id", "s_1"))
        }
        override suspend fun getEvents(token: String, sessionId: String, after: Long, limit: Int) = Result.success(emptyList<JSONObject>())
        override suspend fun getFinalProgram(token: String, sessionId: String) = Result.success(JSONObject())
        override suspend fun finish(token: String, sessionId: String): Result<Unit> {
            finishedSessions.add(sessionId)
            finishSignal?.complete(sessionId)
            return Result.success(Unit)
        }
        override suspend fun postMessage(
            token: String,
            sessionId: String,
            content: String,
            byokApiKey: String?,
            replyLanguage: String?,
            onFrame: (CloudFrame) -> Unit,
        ): Result<Unit> {
            postCount++
            sentByokKey = byokApiKey
            gate?.await()
            framesScript(this, onFrame)
            return Result.success(Unit)
        }
        override suspend fun postMessageV2(
            token: String,
            sessionId: String,
            content: String,
            byokApiKey: String?,
            replyLanguage: String?,
            onFrame: (com.mamba.picme.domain.chat.streaming.AgUiFrame) -> Unit,
        ): Result<Unit> = Result.failure(RuntimeException("HTTP 404: Not Found")) // 默认模拟老服务端无 v2 路由 → 回落 v1

        override suspend fun postToolResult(token: String, sessionId: String, requestId: String, ok: Boolean, result: String): Result<Unit> {
            toolResults.add(Triple(requestId, ok, result))
            return Result.success(Unit)
        }

        override suspend fun cancelRound(token: String): Result<Boolean> {
            cancelRoundCalls++
            cancelSignal.countDown()
            return Result.success(true)
        }
    }

    @Before
    fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @After
    fun tearDown() { Dispatchers.resetMain() }

    private fun newVm(api: FakeApi): CloudAgentChatViewModel =
        CloudAgentChatViewModel(
            api,
            DeviceToolExecutor(
                gallerySummary = { "相册 42 张" },
                searchMedia = { _, _, _, _, _, _ -> "找到 0 张" },
                refineSearch = { _, _, _ -> "error: no base" },
                runGalleryScript = { _ -> "{}" },
            ),
            repository,
            roundInFlightHint = { "上一轮还在跑，请稍候" },
            stepLabel = { resId -> "label:$resId" },
        )

    @Test
    fun `prepare without user config enters gateway chat`() = runTest {
        val api = FakeApi()
        val vm = newVm(api)
        vm.prepare()
        val s = vm.state.value
        assertTrue(s is CloudAgentChatViewModel.UiState.Chat)
        assertEquals("gateway", (s as CloudAgentChatViewModel.UiState.Chat).channel)
        assertEquals("gateway", api.createdChannel)
    }

    @Test
    fun `prepare byok without consent stops at NeedByokConsent and sends nothing`() = runTest {
        configsFlow.value = """[{"modelId":"kimi-k2.6","providerId":"kimi-official","protocol":"OPENAI","apiKey":"sk-xyz","baseUrl":"https://api.moonshot.cn/v1/","gatewayToken":""}]"""
        selectedFlow.value = "kimi-official:kimi-k2.6"
        val api = FakeApi()
        val vm = newVm(api)
        vm.prepare()
        assertTrue(vm.state.value is CloudAgentChatViewModel.UiState.NeedByokConsent)
        assertEquals(null, api.createdChannel) // 未授权不建会话
    }

    @Test
    fun `prepare byok with consent enters byok chat`() = runTest {
        configsFlow.value = """[{"modelId":"kimi-k2.6","providerId":"kimi-official","protocol":"OPENAI","apiKey":"sk-xyz","baseUrl":"https://api.moonshot.cn/v1/","gatewayToken":""}]"""
        selectedFlow.value = "kimi-official:kimi-k2.6"
        consentFlow.value = true
        val api = FakeApi()
        val vm = newVm(api)
        vm.prepare()
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals("byok", s.channel)
        assertEquals("byok", api.createdChannel)
        assertEquals("kimi-k2.6", api.createdModel)
        assertEquals("https://api.moonshot.cn/v1/", api.createdBaseUrl)
    }

    @Test
    fun `NeedByokConsent useGatewayInstead enters gateway chat`() = runTest {
        configsFlow.value = """[{"modelId":"kimi-k2.6","providerId":"kimi-official","protocol":"OPENAI","apiKey":"sk-xyz","baseUrl":"https://api.moonshot.cn/v1/","gatewayToken":""}]"""
        selectedFlow.value = "kimi-official:kimi-k2.6"
        val api = FakeApi()
        val vm = newVm(api)
        vm.prepare()
        vm.useGatewayInstead()
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals("gateway", s.channel)
    }

    @Test
    fun `send consumes frames and executes tool request then posts result`() = runTest {
        val api = FakeApi()
        api.framesScript = { _, onFrame ->
            onFrame(CloudFrame.ToolRequest("tr_1", "get_gallery_summary", JSONObject(), 120_000L))
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":3,"type":"message","source":"agent","role":"assistant","payload":{"type":"message","content":"你有 42 张照片"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val vm = newVm(api)
        vm.prepare()
        vm.send("相册多少张")
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(false, s.inFlight)
        // user + tool 活动行 + assistant
        assertEquals(3, s.messages.size)
        assertEquals(CloudAgentChatViewModel.Role.USER, s.messages[0].role)
        assertEquals(CloudAgentChatViewModel.Role.TOOL, s.messages[1].role)
        assertEquals("你有 42 张照片", s.messages[2].text)
        assertEquals(listOf(Triple("tr_1", true, "相册 42 张")), api.toolResults)
    }

    @Test
    fun `html card frame appends html card message with payload`() = runTest {
        val api = FakeApi()
        api.framesScript = { _, onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":2,"type":"html_card","source":"environment","role":"tool","payload":{"type":"html_card","html":"<p>hello</p>","summary":"一张问候卡"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val vm = newVm(api)
        vm.prepare()
        vm.send("画张卡片")
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        val card = s.messages.last()
        assertEquals(CloudAgentChatViewModel.Role.HTML_CARD, card.role)
        assertEquals(CloudAgentChatViewModel.HtmlCardUi("<p>hello</p>", "一张问候卡"), card.htmlCard)
        assertEquals(false, s.inFlight)
    }

    @Test
    fun `injectOpenUiPreview appends openui card message and ignores blank program`() = runTest {
        val api = FakeApi()
        val vm = newVm(api)
        vm.prepare()
        vm.injectOpenUiPreview("abc12345 · kimi-k2.6", "root = Card([Text(\"hi\")])")
        vm.injectOpenUiPreview("blank", "")
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(1, s.messages.size)
        val card = s.messages.last()
        assertEquals(CloudAgentChatViewModel.Role.OPENUI_CARD, card.role)
        assertEquals(
            CloudAgentChatViewModel.OpenUiCardUi("root = Card([Text(\"hi\")])", "abc12345 · kimi-k2.6"),
            card.openUiCard,
        )
        assertEquals("abc12345 · kimi-k2.6", card.text)
    }

    @Test
    fun `error frame appends error message`() = runTest {
        val api = FakeApi()
        api.framesScript = { _, onFrame -> onFrame(CloudFrame.Error("quota exhausted")) }
        val vm = newVm(api)
        vm.prepare()
        vm.send("hi")
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(CloudAgentChatViewModel.Role.ERROR, s.messages.last().role)
        assertEquals("quota exhausted", s.messages.last().text)
    }

    @Test
    fun `409 round_in_flight failure appends wait hint not raw http error`() = runTest {
        val api = FakeApi()
        api.framesScript = { _, _ ->
            // 模拟 CloudAgentClient 非 2xx 抛出的原始异常（含服务端 JSON 体）
            throw RuntimeException("""HTTP 409: {"error":"round_in_flight","message":"previous round still running","retry_after":"15"}""")
        }
        val vm = newVm(api)
        vm.prepare()
        vm.send("hi")
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(CloudAgentChatViewModel.Role.ERROR, s.messages.last().role)
        // 上屏的是等待提示，不是原始 HTTP 错误串
        assertEquals("上一轮还在跑，请稍候", s.messages.last().text)
        assertEquals(false, s.messages.last().text.contains("HTTP 409"))
        assertEquals(false, s.inFlight)
    }

    @Test
    fun `409 round_in_flight cancels the stale round and retries once`() = runTest {
        val api = FakeApi()
        api.framesScript = { fake, onFrame ->
            if (fake.postCount == 1) {
                throw RuntimeException("""HTTP 409: {"error":"round_in_flight","message":"previous round still running","retry_after":"15"}""")
            }
            onFrame(CloudFrame.Done("running"))
        }
        val vm = newVm(api)
        vm.prepare()
        vm.send("hi")

        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals("stale round must be explicitly cancelled before retry", 1, api.cancelRoundCalls)
        assertEquals("exactly one preemptive retry", 2, api.postCount)
        // 重发成功：不再残留 409 提示气泡
        assertEquals(false, s.messages.any { it.role == CloudAgentChatViewModel.Role.ERROR })
        assertEquals(false, s.inFlight)
    }

    @Test
    fun `stop notifies the server to cancel the in-flight round`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = FakeApi()
        api.gate = gate // postMessage 挂起，模拟在跑长轮
        val vm = newVm(api)
        vm.prepare()
        vm.send("hi")
        assertEquals(true, (vm.state.value as CloudAgentChatViewModel.UiState.Chat).inFlight)

        vm.stop()

        // 本地断流不等于服务端停轮：必须显式通知（独立 IO 协程，真实 latch 等待）
        assertTrue(
            "stop must notify the server to release the per-user round lease",
            api.cancelSignal.await(5, java.util.concurrent.TimeUnit.SECONDS),
        )
        assertEquals(1, api.cancelRoundCalls)
        gate.complete(Unit)
    }

    @Test
    fun `stop after completed send keeps inFlight false and next send works`() = runTest {
        val api = FakeApi() // 默认脚本：立即 Done
        val vm = newVm(api)
        vm.prepare()
        vm.send("first")
        vm.stop()
        val s1 = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(false, s1.inFlight)
        vm.send("second")
        val s2 = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(2, s2.messages.count { m -> m.role == CloudAgentChatViewModel.Role.USER })
        assertEquals(2, api.postCount)
        assertEquals(false, s2.inFlight)
    }

    @Test
    fun `second send while inFlight is ignored`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = FakeApi()
        api.gate = gate // postMessage 挂起，inFlight 确定性保持 true
        val vm = newVm(api)
        vm.prepare()
        vm.send("first")
        val s1 = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(true, s1.inFlight)
        assertEquals(1, s1.messages.count { m -> m.role == CloudAgentChatViewModel.Role.USER })
        vm.send("second") // inFlight 中应被忽略
        assertEquals(1, api.postCount)
        val s2 = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(1, s2.messages.count { m -> m.role == CloudAgentChatViewModel.Role.USER })
        gate.complete(Unit) // 放行后默认脚本发 Done，收伞
        val s3 = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(false, s3.inFlight)
    }

    @Test
    fun `not logged in fails prepare on release`() = runTest {
        // release 维持登录闸；debug 构建放宽为免登录（服务端访客身份兜底），按构建类型分断言
        org.junit.Assume.assumeFalse(BuildConfig.DEBUG)
        tokenFlow.value = ""
        val vm = newVm(FakeApi())
        vm.prepare()
        assertTrue(vm.state.value is CloudAgentChatViewModel.UiState.Failed)
    }

    @Test
    fun `not logged in enters guest chat on debug`() = runTest {
        org.junit.Assume.assumeTrue(BuildConfig.DEBUG)
        tokenFlow.value = ""
        val api = FakeApi()
        val vm = newVm(api)
        vm.prepare()
        val s = vm.state.value
        assertTrue(s is CloudAgentChatViewModel.UiState.Chat)
        assertEquals("gateway", (s as CloudAgentChatViewModel.UiState.Chat).channel)
    }

    @Test
    fun `action and observation frames drive transient steps state`() = runTest {
        val holdAfterStart = CompletableDeferred<Unit>()
        val holdAfterFinish = CompletableDeferred<Unit>()
        val api = FakeApi()
        api.framesScript = { _, onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":11,"type":"action","source":"agent","role":"assistant","payload":{"type":"action","tool":"search_media","argsJson":"{}"}}"""),
                ),
            )
            // server_time 契约不上时间线（agentStepLabelRes 返回 null 静默跳过）
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":12,"type":"action","source":"agent","role":"assistant","payload":{"type":"action","tool":"server_time","argsJson":"{}"}}"""),
                ),
            )
            holdAfterStart.await()
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":13,"type":"observation","source":"environment","role":"tool","payload":{"type":"observation","actionEventId":11,"content":"找到 3 张"}}"""),
                ),
            )
            holdAfterFinish.await()
            onFrame(CloudFrame.Done("running"))
        }
        val vm = newVm(api)
        vm.prepare()
        vm.send("找照片")
        // action 帧已到达：一步 RUNNING（label 经注入 resolver 解析；server_time 被跳过）
        val running = vm.steps.value
        assertEquals(1, running.size)
        assertEquals(AgentStepStatus.RUNNING, running[0].status)
        assertEquals("label:" + R.string.cloud_agent_step_search_media, running[0].label)
        holdAfterStart.complete(Unit)
        // observation 帧收尾：RUNNING → SUCCESS
        val finished = vm.steps.value
        assertEquals(1, finished.size)
        assertEquals(AgentStepStatus.SUCCESS, finished[0].status)
        holdAfterFinish.complete(Unit)
        // 回合结束：瞬态步骤清空、inFlight 收伞
        val s = vm.state.value as CloudAgentChatViewModel.UiState.Chat
        assertEquals(false, s.inFlight)
        assertTrue(vm.steps.value.isEmpty())
    }

    @Test
    fun `onCleared finishes cloud session best effort`() = runTest {
        val api = FakeApi()
        val signal = CompletableDeferred<String>()
        api.finishSignal = signal
        val vm = newVm(api)
        vm.prepare()
        assertTrue(vm.state.value is CloudAgentChatViewModel.UiState.Chat)
        vm.finishSessionBestEffort() // onCleared 是 protected，直调 internal 出口
        // finish 走独立 IO 协程（viewModelScope 已取消）：等真实完成信号
        assertEquals("s_1", withTimeout(2_000) { signal.await() })
    }

    @Test
    fun `onCleared without chat state does not finish`() = runTest {
        val api = FakeApi()
        val vm = newVm(api)
        // 未 prepare：仍处于 Preparing，无会话可终结
        vm.finishSessionBestEffort()
        assertTrue(api.finishedSessions.isEmpty())
    }
}
