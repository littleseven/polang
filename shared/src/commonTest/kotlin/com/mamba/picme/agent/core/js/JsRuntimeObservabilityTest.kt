package com.mamba.picme.agent.core.js

import kotlinx.coroutines.test.TestScope
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * JsRuntime 运行感知埋点测试：eval/evalAsync/callFunction 事件上报、错误分类与 recorder 隔离。
 */
class JsRuntimeObservabilityTest {

    private class FakeEngine(
        private val behavior: (String) -> JsValue = { JsValue.Null },
    ) : JsEngine {
        override fun eval(script: String): JsValue = behavior(script)
        override fun callFunction(name: String, vararg args: JsValue): JsValue = JsValue.Num(1.0)
        override fun installBridge(bridge: JsBridge) = Unit
    }

    private class FakeRecorder : JsRunRecorder {
        val events = mutableListOf<JsRunEvent>()
        override fun record(event: JsRunEvent) {
            events.add(event)
        }
    }

    private lateinit var recorder: FakeRecorder

    @BeforeTest
    fun setUp() {
        recorder = FakeRecorder()
        JsRuntime.recorder = recorder
        JsRuntime.captureContent = true
    }

    @AfterTest
    fun tearDown() {
        JsRuntime.recorder = null
        JsRuntime.captureContent = false
    }

    private fun runtime(engine: JsEngine, source: String = "chat") =
        JsRuntime(engine = engine, scope = TestScope(), source = source)

    @Test
    fun `eval evalAsync and callFunction record events traceId and respect captureContent`() {
        val rt = runtime(FakeEngine { JsValue.Str("done") })
        assertEquals(JsValue.Str("done"), rt.eval("return 1;", traceId = "trace-js"))
        val e0 = recorder.events[0]
        assertEquals("eval", e0.kind)
        assertEquals("chat", e0.source)
        assertEquals("trace-js", e0.traceId)
        assertEquals("return 1;", e0.script)
        assertEquals(9, e0.scriptLength)
        assertTrue(e0.success && e0.latencyMs >= 0 && e0.createdAt > 0)
        assertNull(e0.errorCode)
        assertNotNull(e0.resultPreview)

        runtime(FakeEngine { JsValue.Null }, source = "debug_page").evalAsync("return 1;", 1000, traceId = "trace-js-async")
        assertEquals("evalAsync", recorder.events[1].kind)
        assertEquals("debug_page", recorder.events[1].source)
        assertEquals("trace-js-async", recorder.events[1].traceId)

        rt.callFunction("Chart.bar", JsValue.Str("{}"))
        assertEquals("callFunction", recorder.events[2].kind)

        JsRuntime.captureContent = false
        rt.eval("return 1;")
        val e3 = recorder.events[3]
        assertNull(e3.traceId)
        assertNull(e3.script)
        assertNull(e3.resultPreview)
        assertEquals(9, e3.scriptLength)

        JsRuntime.recorder = null
        assertEquals(JsValue.Str("done"), rt.eval("return 1;"))
    }

    @Test
    fun `exceptions record error codes and rethrow while recorder failures are swallowed`() {
        val bridgeRt = runtime(FakeEngine { throw JsBridgeException(JsBridgeException.SCRIPT_ERROR, "boom: at line 1") })
        try {
            bridgeRt.eval("bad js")
            fail("should rethrow")
        } catch (e: JsBridgeException) {
            assertEquals(JsBridgeException.SCRIPT_ERROR, e.errorCode)
        }
        assertTrue(!recorder.events[0].success)
        assertEquals(JsBridgeException.SCRIPT_ERROR, recorder.events[0].errorCode)
        assertTrue(recorder.events[0].errorMessage!!.contains("boom"))
        assertNull(recorder.events[0].resultPreview)

        val genericRt = runtime(FakeEngine { throw IllegalStateException("native crash") })
        try {
            genericRt.eval("x")
            fail("should rethrow")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertEquals("UNKNOWN", recorder.events[1].errorCode)

        JsRuntime.recorder = object : JsRunRecorder {
            override fun record(event: JsRunEvent) = throw RuntimeException("db down")
        }
        assertEquals(JsValue.Str("ok"), runtime(FakeEngine { JsValue.Str("ok") }).eval("return 1;"))
    }
}
