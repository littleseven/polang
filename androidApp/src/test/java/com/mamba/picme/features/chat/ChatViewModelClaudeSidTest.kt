package com.mamba.picme.features.chat

import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.data.remote.picme.ClaudeChatClient
import com.mamba.picme.data.remote.picme.ClaudeEvent
import com.mamba.picme.domain.tag.ControlledVocab
import com.mamba.picme.domain.usecase.StartTagScanUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelClaudeSidTest : ChatViewModelTestBase() {

    override val initialToken = "pl-test-token"

    private val claudeChatClient: ClaudeChatClient = mockk()
    private val sidStore = InMemoryClaudeSidStore()

    @Before
    override fun setUp() {
        super.setUp()
        coEvery { claudeChatClient.engineerAvailability(any()) } returns Result.success(false)
        coEvery { chatMessageDao.getMessageCount(any()) } returns 0
    }

    override fun newViewModel(): ChatViewModel = ChatViewModel(
        ChatViewModelDependencies(
            context = context,
            chatMessageDao = chatMessageDao,
            chatSessionDao = chatSessionDao,
            userSettingsRepository = userSettingsRepository,
            mediaSearchEngine = mediaSearchEngine,
            mediaRepository = mockk(relaxed = true),
            picMeAuthClient = picMeAuthClient,
            claudeChatClient = claudeChatClient,
            getGallerySummaryUseCase = getGallerySummaryUseCase,
            queryGalleryMediaUseCase = mockk(relaxed = true),
            startTagScanUseCase = StartTagScanUseCase(context),
            personDao = mockk(relaxed = true),
            controlledVocab = ControlledVocab(),
            chatEditStateHolder = ChatEditStateHolder(),
            chatEditProcessor = mockk(relaxed = true),
            chatImageStore = mockk(relaxed = true),
            saveChatEditResultUseCase = mockk(relaxed = true),
            conversationStore = conversationStore,
            messageDecodeDispatcher = Dispatchers.Main,
        ).also { it.claudeSidStore = sidStore }
    )

    private fun stubChat(vararg events: ClaudeEvent) {
        coEvery { claudeChatClient.chat(any(), any(), any(), any()) } coAnswers {
            val onEvent = arg<(ClaudeEvent) -> Unit>(3)
            events.forEach(onEvent)
            Result.success("ok")
        }
    }

    @Test
    fun `enterClaudeMode restores existing session or creates new on empty and stale store`() = runTest {
        stubChat()

        // 1. Existing saved session is restored with sid
        sidStore.save("S1", "aaaa1111bbbb")
        coEvery { chatSessionDao.getSession("S1") } returns ChatSessionEntity(sessionId = "S1", title = "t")
        val vm1 = newViewModel()
        vm1.enterClaudeMode()
        assertEquals("S1", vm1.currentSessionId.value)
        vm1.sendClaudeMessage("hello")
        coVerify(timeout = VERIFY_TIMEOUT_MS) { claudeChatClient.chat("pl-test-token", "hello", "aaaa1111bbbb", any()) }

        // 2. Empty store creates new session without sid
        sidStore.clear()
        val vm2 = newViewModel()
        vm2.enterClaudeMode()
        assertNotEquals("default", vm2.currentSessionId.value)
        vm2.sendClaudeMessage("fresh")
        coVerify(timeout = VERIFY_TIMEOUT_MS) { claudeChatClient.chat(any(), "fresh", isNull(), any()) }

        // 3. Stale session cleared and replaced with new session
        sidStore.save("gone-session", "aaaa1111bbbb")
        val vm3 = newViewModel()
        vm3.enterClaudeMode()
        assertNull(sidStore.load())
        assertNotEquals("default", vm3.currentSessionId.value)
    }

    @Test
    fun `direct message resumes sid adopts rotated gateway sid and ignores hyphenated uuid`() = runTest {
        // 1. Direct message resumes + adopts rotated 12-hex sid
        sidStore.save("default", "aaaa1111bbbb")
        stubChat(ClaudeEvent.Session("deadbeef0012"))
        val vm1 = newViewModel()
        vm1.sendClaudeMessage("first")
        coVerify(timeout = VERIFY_TIMEOUT_MS) { claudeChatClient.chat("pl-test-token", "first", "aaaa1111bbbb", any()) }
        assertEquals("default" to "deadbeef0012", sidStore.load())

        vm1.sendClaudeMessage("second")
        coVerify(timeout = VERIFY_TIMEOUT_MS) { claudeChatClient.chat(any(), "second", "deadbeef0012", any()) }

        // 2. Hyphenated UUID session id is ignored
        sidStore.clear()
        stubChat(ClaudeEvent.Session("550e8400-e29b-41d4-a716-446655440000"))
        val vm2 = newViewModel()
        vm2.sendClaudeMessage("uuid")
        coVerify(timeout = VERIFY_TIMEOUT_MS) { claudeChatClient.chat(any(), "uuid", isNull(), any()) }
        assertNull(sidStore.load())
    }
}
