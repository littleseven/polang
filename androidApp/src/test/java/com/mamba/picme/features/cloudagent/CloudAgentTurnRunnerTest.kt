package com.mamba.picme.features.cloudagent

import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import com.mamba.picme.core.agenttools.CloudAgentScriptTools
import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudFrame
import com.mamba.picme.domain.chat.cloud.CloudTurnEvent
import com.mamba.picme.domain.chat.streaming.AgUiFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudAgentTurnRunnerTest {

    /** 假客户端：frames 脚本化，记录 postMessage/postToolResult 调用。 */
    private class FakeApi : CloudAgentApi {
        var sentByokKey: String? = null
        var failMessage: Throwable? = null
        val toolResults = mutableListOf<Triple<String, Boolean, String>>()
        var framesScript: ((CloudFrame) -> Unit) -> Unit = { onFrame -> onFrame(CloudFrame.Done("running")) }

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
            sentByokKey = byokApiKey
            failMessage?.let { return Result.failure(it) }
            framesScript(onFrame)
            return Result.success(Unit)
        }

        // v2 默认模拟老服务端路由缺失（404 无 error 体）→ 本类 v1 用例经回落路径到达 postMessage
        override suspend fun postMessageV2(
            token: String,
            sessionId: String,
            content: String,
            byokApiKey: String?,
            replyLanguage: String?,
            onFrame: (AgUiFrame) -> Unit,
        ): Result<Unit> = Result.failure(RuntimeException("HTTP 404: Not Found"))

        override suspend fun postToolResult(token: String, sessionId: String, requestId: String, ok: Boolean, result: String): Result<Unit> {
            toolResults.add(Triple(requestId, ok, result))
            return Result.success(Unit)
        }
    }

    private fun assistantEvent(text: String) = CloudFrame.Event(
        JSONObject("""{"id":1,"type":"message","source":"agent","role":"assistant","payload":{"type":"message","content":"$text"}}"""),
    )

    /** assistant message 帧（内容含引号/换行时走 JSONObject.put 避免转义事故）。 */
    private fun assistantMessageFrame(content: String) = CloudFrame.Event(
        JSONObject()
            .put("id", 1)
            .put("type", "message")
            .put("source", "agent")
            .put("role", "assistant")
            .put("payload", JSONObject().put("type", "message").put("content", content)),
    )

    private fun newRunner(api: FakeApi, executor: DeviceToolExecutor = DeviceToolExecutor(
        gallerySummary = { "相册 42 张" },
        searchMedia = { _, _, _, _, _, _ -> "找到 0 张" },
        refineSearch = { _, _, _ -> "error: no base" },
        runGalleryScript = { _ -> "{}" },
    )) = CloudAgentTurnRunner(api, executor, CoroutineScope(UnconfinedTestDispatcher()))

    @Test
    fun `assistant text and done frames are forwarded as events`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(assistantEvent("你有 42 张照片"))
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        val result = newRunner(api).runTurn("token", "s_1", "相册多少张", null) { events.add(it) }
        assertTrue(result.isSuccess)
        assertEquals(
            listOf(CloudTurnEvent.AssistantText("你有 42 张照片"), CloudTurnEvent.Done()),
            events,
        )
    }

    @Test
    fun `done frame carries turn usage for performance row`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(CloudFrame.Done("running", promptTokens = 1280, completionTokens = 96, elapsedMs = 8432))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.Done(promptTokens = 1280, completionTokens = 96, elapsedMs = 8432)), events)
    }

    @Test
    fun `user echo event is skipped`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":1,"type":"message","source":"user","role":"user","payload":{"type":"message","content":"hi"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.Done()), events)
    }

    @Test
    fun `tool request executes on device and posts result back`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(CloudFrame.ToolRequest("tr_1", "get_gallery_summary", JSONObject(), 120_000L))
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "相册多少张", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.ToolCall("get_gallery_summary"), CloudTurnEvent.Done()), events)
        assertEquals(listOf(Triple("tr_1", true, "相册 42 张")), api.toolResults)
    }

    @Test
    fun `tool error result is posted with ok false`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(CloudFrame.ToolRequest("tr_2", "refine_media_search", JSONObject(), 120_000L))
            onFrame(CloudFrame.Done("running"))
        }
        newRunner(api).runTurn("token", "s_1", "再看一眼", null) {}
        assertEquals(listOf(Triple("tr_2", false, "error: no base")), api.toolResults)
    }

    @Test
    fun `a tool that never returns is reported as device_tool_timeout before the server gives up`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(CloudFrame.ToolRequest("tr_hang", "get_gallery_summary", JSONObject(), 120_000L))
            onFrame(CloudFrame.Done("running"))
        }
        val hanging = DeviceToolExecutor(
            gallerySummary = { awaitCancellation() },
            searchMedia = { _, _, _, _, _, _ -> "找到 0 张" },
            refineSearch = { _, _, _ -> "error: no base" },
            runGalleryScript = { _ -> "{}" },
        )
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        CloudAgentTurnRunner(api, hanging, scope).runTurn("token", "s_1", "相册多少张", null) {}
        advanceUntilIdle()
        assertEquals(
            listOf(Triple("tr_hang", false, CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT)),
            api.toolResults,
        )
    }

    @Test
    fun `html card event is forwarded with html and summary`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":2,"type":"html_card","source":"environment","role":"tool","payload":{"type":"html_card","html":"<p>hello</p>","summary":"一张问候卡"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "画张卡片", null) { events.add(it) }
        assertEquals(
            listOf(CloudTurnEvent.HtmlCard("<p>hello</p>", "一张问候卡"), CloudTurnEvent.Done()),
            events,
        )
    }

    @Test
    fun `html card with blank html is dropped`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":3,"type":"html_card","source":"environment","role":"tool","payload":{"type":"html_card","html":"","summary":"空卡"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "画张卡片", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.Done()), events)
    }

    @Test
    fun `error frame is forwarded as error event`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame -> onFrame(CloudFrame.Error("quota exhausted")) }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.Error("quota exhausted")), events)
    }

    @Test
    fun `blank byok key is not sent`() = runTest {
        val api = FakeApi()
        newRunner(api).runTurn("token", "s_1", "hi", "  ") {}
        assertNull(api.sentByokKey)
    }

    @Test
    fun `non-blank byok key is passed through`() = runTest {
        val api = FakeApi()
        newRunner(api).runTurn("token", "s_1", "hi", "sk-xyz") {}
        assertEquals("sk-xyz", api.sentByokKey)
    }

    @Test
    fun `postMessage failure propagates as failure result`() = runTest {
        val api = FakeApi()
        api.failMessage = RuntimeException("HTTP 500: boom")
        val result = newRunner(api).runTurn("token", "s_1", "hi", null) {}
        assertTrue(result.isFailure)
        assertEquals("HTTP 500: boom", result.exceptionOrNull()?.message)
    }

    @Test
    fun `render_ui action frame emits StepStarted without card`() = runTest {
        // A2UI 退役（2026-11-05）：render_ui 历史 action 帧只上步骤时间线，不再产卡事件
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject(
                        """{"id":2,"type":"action","source":"agent","role":"assistant","payload":{"tool":"render_ui","argsJson":"{\"surfaceId\":\"sf-1\",\"messagesJson\":\"[{}]\",\"fallbackSummary\":\"327 张\"}"}}"""
                    ),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "画个图", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.StepStarted(2L, "render_ui"), CloudTurnEvent.Done()), events)
    }

    @Test
    fun `action frame of other tool emits StepStarted without card`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":3,"type":"action","source":"agent","role":"assistant","payload":{"tool":"search_media","argsJson":"{}"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.StepStarted(3L, "search_media"), CloudTurnEvent.Done()), events)
    }

    @Test
    fun `render_ui_openui action frame emits openui card event`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject(
                        """{"id":4,"type":"action","source":"agent","role":"assistant",""" +
                            """"payload":{"tool":"render_ui_openui","argsJson":"{\"program\":\"root = Card([])\",\"fallbackSummary\":\"327 张\"}"}}"""
                    ),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "画个图", null) { events.add(it) }
        val card = events.filterIsInstance<CloudTurnEvent.OpenUiCard>().single()
        assertEquals("root = Card([])", card.program)
        assertEquals("327 张", card.fallbackSummary)
    }

    @Test
    fun `openui delta frame emits card delta event`() = runTest {
        // openui P2 流式预览：openui_delta 帧 → OpenUiCardDelta 上屏事件（不落库）
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(CloudFrame.OpenUiDelta("root = Card(["))
            onFrame(CloudFrame.OpenUiDelta("root = Card([header])"))
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "画个图", null) { events.add(it) }
        assertEquals(
            listOf(
                CloudTurnEvent.OpenUiCardDelta("root = Card(["),
                CloudTurnEvent.OpenUiCardDelta("root = Card([header])"),
                CloudTurnEvent.Done(),
            ),
            events,
        )
    }

    @Test
    fun `render_ui_openui action frame with malformed argsJson emits StepStarted but no card`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":5,"type":"action","source":"agent","role":"assistant","payload":{"tool":"render_ui_openui","argsJson":"not-json"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.StepStarted(5L, "render_ui_openui"), CloudTurnEvent.Done()), events)
    }

    @Test
    fun `action event emits StepStarted and observation emits StepFinished`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":11,"type":"action","source":"agent","role":"assistant","payload":{"type":"action","tool":"search_media","argsJson":"{}"}}"""),
                ),
            )
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":12,"type":"observation","source":"environment","role":"tool","payload":{"type":"observation","actionEventId":11,"content":"找到 3 张"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "搜照片", null) { events.add(it) }
        assertEquals(
            listOf(
                CloudTurnEvent.StepStarted(11L, "search_media"),
                CloudTurnEvent.StepFinished(11L, true),
                CloudTurnEvent.Done(),
            ),
            events,
        )
    }

    @Test
    fun `observation with error content emits StepFinished ok=false`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":21,"type":"observation","source":"environment","role":"tool","payload":{"type":"observation","actionEventId":20,"content":"error: timeout"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.StepFinished(20L, false), CloudTurnEvent.Done()), events)
    }

    @Test
    fun `orphan observation with actionEventId 0 is skipped`() = runTest {
        // 服务端渲染门控例行产生的孤儿 observation（actionEventId=0）不上屏
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject("""{"id":31,"type":"observation","source":"environment","role":"tool","payload":{"type":"observation","actionEventId":0,"content":"渲染门控"}}"""),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "hi", null) { events.add(it) }
        assertEquals(listOf(CloudTurnEvent.Done()), events)
    }

    @Test
    fun `render_ui_openui action emits both StepStarted and OpenUiCard`() = runTest {
        // 发卡工具同样先发 StepStarted（在卡事件之前），OpenUiCard 行为不回归
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.Event(
                    JSONObject(
                        """{"id":2,"type":"action","source":"agent","role":"assistant",""" +
                            """"payload":{"tool":"render_ui_openui","argsJson":"{\"program\":\"root = Card([])\",\"fallbackSummary\":\"327 张\"}"}}"""
                    ),
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "画个图", null) { events.add(it) }
        assertEquals(
            listOf(
                CloudTurnEvent.StepStarted(2L, "render_ui_openui"),
                CloudTurnEvent.OpenUiCard("root = Card([])", "327 张"),
                CloudTurnEvent.Done(),
            ),
            events,
        )
    }

    @Test
    fun `openui mode parses assistant message as OpenUiCard`() = runTest {
        val api = FakeApi()
        val program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        api.framesScript = { onFrame ->
            onFrame(assistantMessageFrame(program))
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "text", null) { events.add(it) }
        val card = events.filterIsInstance<CloudTurnEvent.OpenUiCard>().single()
        assertEquals(program, card.program)
        assertEquals("统计", card.fallbackSummary)
        assertTrue(events.filterIsInstance<CloudTurnEvent.AssistantText>().isEmpty())
    }

    @Test
    fun `openui mode falls back to AssistantText for non-program message`() = runTest {
        val api = FakeApi()
        api.framesScript = { onFrame ->
            onFrame(assistantMessageFrame("兜底文本"))
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        newRunner(api).runTurn("token", "s_1", "text", null) { events.add(it) }
        assertEquals("兜底文本", events.filterIsInstance<CloudTurnEvent.AssistantText>().single().text)
    }

    @Test
    fun `script html artifact emits HtmlCard and uploads summary only`() = runTest {
        // 产物拦截（注册制）：run_gallery_script 的图卡信封 → HtmlCard 本地事件，
        // 上行 postToolResult 只带 summary+stats（HTML 不出端、不进 LLM 上下文）
        val api = FakeApi()
        val executor = DeviceToolExecutor(
            gallerySummary = { "相册 42 张" },
            searchMedia = { _, _, _, _, _, _ -> "找到 0 张" },
            refineSearch = { _, _, _ -> "error: no base" },
            runGalleryScript = { _ ->
                CloudAgentScriptTools.wrapHtmlArtifact(
                    listOf("<div id=\"c\"></div>" to "共12个区间；峰值 2022-03=1531"),
                    stats = "{\"total\":8146.0}",
                )
            },
        )
        api.framesScript = { onFrame ->
            onFrame(
                CloudFrame.ToolRequest(
                    "tr_9",
                    "run_gallery_script",
                    JSONObject().put("code", "return Chart.echarts({x:[],series:[]})"),
                    120_000L,
                ),
            )
            onFrame(CloudFrame.Done("running"))
        }
        val events = mutableListOf<CloudTurnEvent>()
        CloudAgentTurnRunner(api, executor, CoroutineScope(UnconfinedTestDispatcher()))
            .runTurn("token", "s_1", "画月度趋势", null) { events.add(it) }
        assertTrue(events.contains(CloudTurnEvent.ToolCall("run_gallery_script")))
        assertTrue(events.contains(CloudTurnEvent.HtmlCard("<div id=\"c\"></div>", "共12个区间；峰值 2022-03=1531")))
        val posted = api.toolResults.single()
        assertEquals("tr_9", posted.first)
        assertTrue(posted.second)
        assertTrue(!posted.third.contains("<div"))
        assertTrue(posted.third.contains("共12个区间"))
        // stats（原 return 剥除 html 后的统计）随信封上行，供 LLM 写分析
        assertTrue(posted.third.contains("\"stats\""))
        assertTrue(posted.third.contains("8146"))
    }
}
