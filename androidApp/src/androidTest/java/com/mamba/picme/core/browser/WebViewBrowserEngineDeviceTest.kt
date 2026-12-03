package com.mamba.picme.core.browser

import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mamba.picme.MainActivity
import com.mamba.picme.domain.browser.BrowserStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * 真机冒烟：内置 WebView 引擎的 open/extract/click/takeover 动作/推帧/busy/close 全链路（不经 LLM）。
 * 需要设备联网（example.com）。
 */
@RunWith(AndroidJUnit4::class)
class WebViewBrowserEngineDeviceTest {

    @get:Rule
    val rule = ActivityScenarioRule(MainActivity::class.java)

    @Test
    fun openExtractClickTakeoverFramesBusyClose() = runBlocking {
        val activity = AtomicReference<android.app.Activity>()
        rule.scenario.onActivity { activity.set(it) }
        val engine = WebViewBrowserEngine(
            activityProvider = { activity.get() },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            frameIntervalMs = 150L,
        )

        val opened = engine.open("https://example.com/", wantFrame = true)
        assertEquals(opened.reason, BrowserStatus.OK, opened.status)
        val sid = opened.sessionId!!
        assertTrue("first frame jpeg", opened.frameJpegBase64!!.length > 1000)
        assertTrue(opened.pageTitle!!.contains("Example"))

        val extracted = engine.act(sid, JSONObject().put("action", "extract"))
        assertEquals(BrowserStatus.OK, extracted.status)
        assertTrue("extract text (locale-dependent copy, must be non-blank)", extracted.textExtract!!.isNotBlank())
        assertTrue("extract elements", !extracted.elements.isNullOrEmpty())

        val frames = async { engine.frameEvents.first() }
        engine.connect(sid)
        val frame = withTimeoutOrNull(10_000) { frames.await() }
        assertNotNull("watched session must stream frames", frame)
        assertEquals(sid, frame!!.sessionId)
        assertEquals(1280, frame.width)
        assertEquals(720, frame.height)
        engine.disconnect(sid)
        assertTrue(engine.connectedSessions.value.isEmpty())

        assertTrue(extracted.elements!!.isNotEmpty())
        val clicked = engine.act(sid, JSONObject().put("action", "click").put("index", 0))
        assertEquals(clicked.reason, BrowserStatus.OK, clicked.status)
        assertTrue("click[0] navigates to iana", clicked.currentUrl!!.contains("iana"))

        assertEquals(BrowserStatus.OK, engine.act(sid, JSONObject().put("action", "clickAt").put("x", 5).put("y", 5)).status)
        assertEquals(BrowserStatus.OK, engine.act(sid, JSONObject().put("action", "scroll").put("dx", 0).put("dy", -300)).status)
        assertEquals(BrowserStatus.OK, engine.act(sid, JSONObject().put("action", "typeText").put("text", "hi")).status)
        assertEquals(BrowserStatus.OK, engine.act(sid, JSONObject().put("action", "key").put("key", "Enter")).status)
        val badKey = engine.act(sid, JSONObject().put("action", "key").put("key", "F5"))
        assertEquals(BrowserStatus.ACTION_FAILED, badKey.status)
        assertEquals("invalid_key", badKey.errorCode)
        val unknown = engine.act(sid, JSONObject().put("action", "evaluate").put("expression", "1"))
        assertEquals("unknown_action", unknown.errorCode)

        val busy = engine.open("https://example.org/", wantFrame = false)
        assertEquals(BrowserStatus.SESSION_BUSY, busy.status)
        assertEquals(sid, busy.sessionId)

        val polled = engine.frame(sid)
        assertEquals(BrowserStatus.OK, polled.status)
        assertTrue(polled.frameJpegBase64!!.length > 1000)

        val closed = engine.close(sid)
        assertTrue(closed.closed == true)
        assertTrue("actionCount=${closed.actionCount}", closed.actionCount!! >= 6) // extract/click/clickAt/scroll/typeText/key（失败动作不计数）
        assertTrue(closed.lastGoodFrame!!.length > 1000)
        assertEquals(BrowserStatus.SESSION_EXPIRED, engine.act(sid, JSONObject().put("action", "screenshot")).status)

        // 单会话释放后可重开
        val reopened = engine.open("about:blank", wantFrame = false)
        assertEquals(BrowserStatus.OK, reopened.status)
        assertEquals(BrowserStatus.OK, engine.close(reopened.sessionId!!).status)
    }
}
