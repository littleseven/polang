package com.mamba.picme.agent.core.js

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class JsBridgeTest {
    private fun bridge(scope: TestScope): JsBridge = JsBridge(scope)

    private fun mathAdd() = syncHandler("math.add") { args ->
        val arr = (args as JsValue.Arr).items
        JsValue.Num((arr[0] as JsValue.Num).value + (arr[1] as JsValue.Num).value)
    }

    @Test
    fun `sync handlers register dispatch and wrap errors`() = runTest {
        val b = bridge(this)
        b.register(mathAdd())
        b.register(syncHandler("boom") { error("fail") })
        b.register(asyncHandler("asyncOnly") { JsValue.Null })

        assertEquals(listOf("math.add", "boom", "asyncOnly"), b.names())
        assertEquals(JsValue.Num(3.0), b.dispatchSync("math.add", JsValue.Arr(listOf(JsValue.Num(1.0), JsValue.Num(2.0)))))

        assertEquals(JsBridgeException.HANDLER_NOT_FOUND, assertFailsWith<JsBridgeException> { b.dispatchSync("nope", JsValue.Null) }.errorCode)
        assertEquals(JsBridgeException.HANDLER_ERROR, assertFailsWith<JsBridgeException> { b.dispatchSync("boom", JsValue.Null) }.errorCode)
        assertEquals(JsBridgeException.HANDLER_NOT_ASYNC_CALLABLE, assertFailsWith<JsBridgeException> { b.dispatchSync("asyncOnly", JsValue.Null) }.errorCode)
    }

    @Test
    fun `async handlers deliver result or error callback`() = runTest {
        val b = bridge(this)
        b.register(asyncHandler("device.info") { JsValue.Obj(mapOf("app" to JsValue.Str("picme"))) })
        b.register(asyncHandler("boom") { error("kaboom") })

        var captured: JsValue? = null
        b.dispatchAsync("device.info", JsValue.Null, JsCallback { _, result -> captured = result })
        var err: JsValue? = null
        b.dispatchAsync("boom", JsValue.Null, JsCallback { error, _ -> err = error })
        advanceUntilIdle()

        assertEquals(JsValue.Obj(mapOf("app" to JsValue.Str("picme"))), captured)
        assertTrue(err is JsValue.Str && (err as JsValue.Str).value.contains("kaboom"))
    }
}
