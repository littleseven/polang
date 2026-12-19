package com.mamba.picme.features.chat.browser

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.R
import com.mamba.picme.agent.core.capability.BrowserSessionCapability
import com.mamba.picme.agent.core.capability.BrowserTransport
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.RoomConversationStore
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.domain.browser.BrowserActionRequest
import com.mamba.picme.domain.browser.BrowserActionResult
import com.mamba.picme.domain.browser.BrowserFrameResult
import com.mamba.picme.domain.browser.BrowserStatus
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ToolPartState
import com.mamba.picme.domain.chat.streaming.TurnPartsReducer
import com.mamba.picme.features.chat.ChatTurnCoordinator
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BrowserLiveSessionControllerTest {

    private class FakeBrowserTransport(var closeResult: BrowserActionResult) : BrowserTransport {
        val calls = Collections.synchronizedList(mutableListOf<String>())
        override suspend fun open(url: String, wantFrame: Boolean): BrowserActionResult {
            calls += "open:$url"
            return BrowserActionResult(status = BrowserStatus.OK, sessionId = "unused")
        }
        override suspend fun action(request: BrowserActionRequest): BrowserActionResult {
            calls += "action:${request.sessionId}:${request.action}"
            return BrowserActionResult(status = BrowserStatus.OK, sessionId = request.sessionId)
        }
        override suspend fun frame(sessionId: String): BrowserFrameResult {
            calls += "frame:$sessionId"
            return BrowserFrameResult(status = BrowserStatus.OK, sessionId = sessionId)
        }
        override suspend fun close(sessionId: String): BrowserActionResult {
            calls += "close:$sessionId"
            return closeResult
        }
    }

    private companion object {
        const val SESSION_ID = "chat-1"
        const val JUST_BEFORE_GRACE_MS = 89_999L
        const val WELL_PAST_GRACE_MS = 180_000L
        const val PUMP_TIMEOUT_MS = 5_000L
        const val PUMP_INTERVAL_MS = 25L
        const val REAL_WAIT_MS = 200L
    }

    private lateinit var db: AppDatabase
    private lateinit var context: Context
    private val toolOutputs = Collections.synchronizedList(mutableListOf<String>())
    private val toolErrors = Collections.synchronizedList(mutableListOf<Pair<String, String>>())

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking { db.chatMessageDao().getMessageCount("warmup") }
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun TestScope.newController(
        transport: FakeBrowserTransport,
        currentSessionId: MutableStateFlow<String> = MutableStateFlow(SESSION_ID),
    ): BrowserLiveSessionController =
        BrowserLiveSessionController(
            scope = backgroundScope,
            browserFrameStream = null,
            capabilityProvider = { BrowserSessionCapability(transport) },
            delivery = TaskArtifactDelivery(
                deliverDetached = { turn, draft ->
                    ChatTurnCoordinator(RoomConversationStore(db, AndroidArtifactStore(db)))
                        .publishDetached(turn, draft)
                },
            ) {
                ReplyLanguage.SIMPLIFIED_CHINESE
            },
            currentSessionId = currentSessionId,
            stringContext = { context },
            isTurnInFlight = { false },
            stopGeneration = { },
            feedToolOutput = { toolName, _ -> toolOutputs += toolName },
            feedToolError = { toolName, errorText -> toolErrors += toolName to errorText },
        )

    private fun startLiveSession(controller: BrowserLiveSessionController, sessionId: String = "s1") {
        controller.onBrowserSessionStarted(sessionId, "https://example.com", "Example", "frame-open")
    }

    private fun accumulateThreeLocalActions(controller: BrowserLiveSessionController, sessionId: String = "s1") {
        startLiveSession(controller, sessionId)
        controller.onBrowserSessionAction(sessionId, "click", null, null, "https://example.com/a", "A", "f1")
        controller.onBrowserSessionAction(sessionId, "type", null, "hi", "https://example.com/b", "B", "f2")
    }

    private suspend fun TestScope.pumpUntil(timeoutMs: Long = PUMP_TIMEOUT_MS, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "pumpUntil 条件在 ${timeoutMs}ms 内未满足" }
            testScheduler.runCurrent()
            withContext(Dispatchers.Default) { delay(PUMP_INTERVAL_MS) }
        }
        testScheduler.runCurrent()
    }

    private suspend fun persistedBrowserCards(): List<MessagePart.BrowserLive> {
        val store = AndroidArtifactStore(db)
        return db.chatMessageDao().getRecentMessages(SESSION_ID, limit = 10)
            .flatMap { it.decodeParts() }
            .filterIsInstance<MessagePart.ArtifactRef>()
            .mapNotNull { ref ->
                val content = store.revision(ref.artifactId, ref.revisionId)?.content as? ArtifactContent.Text
                content?.let { MessagePartsCodec.decode("[${it.value}]")?.singleOrNull() as? MessagePart.BrowserLive }
            }
    }

    @Test
    fun `settle close fires at grace deadline and persists frozen card`() = runTest {
        val transport = FakeBrowserTransport(
            closeResult = BrowserActionResult(status = BrowserStatus.OK, actionCount = 0, lastGoodFrame = "final-frame"),
        )
        val controller = newController(transport)
        startLiveSession(controller)

        controller.settleBrowserSessionsAtTurnEnd()
        testScheduler.runCurrent()
        assertEquals(listOf(TurnPartsReducer.TOOL_BROWSER_OPEN), toolOutputs)

        testScheduler.advanceTimeBy(JUST_BEFORE_GRACE_MS)
        testScheduler.runCurrent()
        assertTrue(transport.calls.none { it.startsWith("close") })
        assertTrue(controller.liveSessions.value.containsKey("s1"))

        testScheduler.advanceTimeBy(1)
        pumpUntil { transport.calls.any { it.startsWith("close") } }
        pumpUntil { db.chatMessageDao().getMessageCount(SESSION_ID) == 1 }
        assertFalse(controller.liveSessions.value.containsKey("s1"))

        val part = persistedBrowserCards().single()
        assertEquals(ToolPartState.OUTPUT_AVAILABLE, part.state)
        assertEquals("final-frame", part.frameJpegBase64)
        assertEquals(1, part.actionCount)
    }

    @Test
    fun `watching exempts from settle close while flush closes immediately`() = runTest {
        val watchTransport = FakeBrowserTransport(closeResult = BrowserActionResult(status = BrowserStatus.OK))
        val watchController = newController(watchTransport)
        startLiveSession(watchController, "s-watch")
        watchController.settleBrowserSessionsAtTurnEnd()
        testScheduler.runCurrent()
        watchController.watchBrowserSession("s-watch")

        val flushTransport = FakeBrowserTransport(
            closeResult = BrowserActionResult(status = BrowserStatus.OK, actionCount = 0, lastGoodFrame = "flush-frame"),
        )
        val flushController = newController(flushTransport)
        startLiveSession(flushController, "s-flush")
        flushController.settleBrowserSessionsAtTurnEnd()
        testScheduler.runCurrent()
        flushController.flushBrowserSettleCloses()

        pumpUntil { flushTransport.calls.any { it.startsWith("close") } }
        pumpUntil { db.chatMessageDao().getMessageCount(SESSION_ID) == 1 }
        assertEquals(0L, testScheduler.currentTime)
        assertFalse(flushController.liveSessions.value.containsKey("s-flush"))
        assertEquals("flush-frame", persistedBrowserCards().single().frameJpegBase64)

        testScheduler.advanceTimeBy(WELL_PAST_GRACE_MS)
        testScheduler.runCurrent()
        withContext(Dispatchers.Default) { delay(REAL_WAIT_MS) }
        testScheduler.runCurrent()
        assertTrue(watchTransport.calls.none { it.startsWith("close") })
        assertTrue(watchController.liveSessions.value.containsKey("s-watch"))
    }

    @Test
    fun `frozen actionCount takes max of local tally and bridge count plus open`() = runTest {
        val transport = FakeBrowserTransport(closeResult = BrowserActionResult(status = BrowserStatus.OK))
        val controller = newController(transport)
        accumulateThreeLocalActions(controller, "s1")
        controller.onBrowserSessionClosed(sessionId = "s1", finalFrameJpegBase64 = "final-frame", actionCount = 1)
        pumpUntil { db.chatMessageDao().getMessageCount(SESSION_ID) == 1 }

        accumulateThreeLocalActions(controller, "s2")
        controller.onBrowserSessionClosed(sessionId = "s2", finalFrameJpegBase64 = "final-frame", actionCount = 5)
        pumpUntil { db.chatMessageDao().getMessageCount(SESSION_ID) == 2 }

        val cards = persistedBrowserCards().associateBy { it.actionCount }
        assertTrue(cards.containsKey(3))
        assertEquals(context.getString(R.string.browser_live_done_summary, 3), cards.getValue(3).resultSummary)
        assertTrue(cards.containsKey(6))
        assertEquals(context.getString(R.string.browser_live_done_summary, 6), cards.getValue(6).resultSummary)
    }

    @Test
    fun `stop after chat switch persists card to originating session`() = runTest {
        val chatSessionId = MutableStateFlow(SESSION_ID)
        val controller = newController(
            FakeBrowserTransport(closeResult = BrowserActionResult(status = BrowserStatus.OK)),
            chatSessionId,
        )
        startLiveSession(controller)
        chatSessionId.value = "chat-2"

        controller.stopBrowserSession("s1")

        pumpUntil { db.chatMessageDao().getMessageCount(SESSION_ID) == 1 }
        assertEquals(0, db.chatMessageDao().getMessageCount("chat-2"))
    }

    @Test
    fun `failed session marks error feeds tool error and is skipped by settle`() = runTest {
        val transport = FakeBrowserTransport(closeResult = BrowserActionResult(status = BrowserStatus.OK))
        val controller = newController(transport)
        startLiveSession(controller)

        controller.onBrowserSessionFailed(sessionId = "s1", reason = "bridge lost")
        runCurrent()
        val live = controller.liveSessions.value["s1"]
        assertEquals(ToolPartState.OUTPUT_ERROR, live?.state)
        assertEquals("bridge lost", live?.errorReason)
        assertEquals(listOf(TurnPartsReducer.TOOL_BROWSER_OPEN to "bridge lost"), toolErrors)

        controller.settleBrowserSessionsAtTurnEnd()
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(WELL_PAST_GRACE_MS)
        testScheduler.runCurrent()
        withContext(Dispatchers.Default) { delay(REAL_WAIT_MS) }
        testScheduler.runCurrent()
        assertTrue(transport.calls.none { it.startsWith("close") })
        assertEquals(0, db.chatMessageDao().getMessageCount(SESSION_ID))
    }
}
