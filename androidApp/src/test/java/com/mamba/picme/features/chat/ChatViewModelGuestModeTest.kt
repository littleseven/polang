package com.mamba.picme.features.chat

import com.mamba.picme.R
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelGuestModeTest : ChatViewModelTestBase() {

    @Before
    override fun setUp() {
        super.setUp()
        every { context.getString(R.string.chat_guest_quota_used_up) } returns "QUOTA_USED_UP"
    }

    @Test
    fun `isGuestMode derives from token presence and blank message is no-op`() = runTest {
        listOf("" to true, "pl-abc123token" to false).forEach { (token, expectedGuest) ->
            tokenFlow.value = token
            val vm = newViewModel()
            advanceUntilIdle()
            assertEquals("token='$token'", expectedGuest, vm.isGuestMode.value)
        }

        val vm = newViewModel()
        advanceUntilIdle()
        vm.sendMessage("   ")
        advanceUntilIdle()
        assertFalse(vm.isProcessing.value)
        coVerify(exactly = 0) { chatMessageDao.insertMessage(any()) }
    }

    @Test
    fun `403 quota exceeded opens registration sheet only for guest`() = runTest {
        tokenFlow.value = ""
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any()) } returns Result.failure(
            RuntimeException("""{"error":"quota_exceeded","tier":"guest","message":"guest quota used up"}""")
        )
        val guestVm = newViewModel()
        advanceUntilIdle()
        guestVm.sendMessage("帮我找张照片")
        advanceUntilIdle()
        assertTrue(guestVm.showRegistrationSheet.value)
        coVerify { chatMessageDao.insertMessage(match { it.content == "QUOTA_USED_UP" }) }

        tokenFlow.value = "pl-abc123token"
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any()) } returns Result.failure(
            RuntimeException("""{"error":"quota_exceeded","tier":"account","message":"free quota used up"}""")
        )
        val accountVm = newViewModel()
        advanceUntilIdle()
        accountVm.sendMessage("帮我找张照片")
        advanceUntilIdle()
        assertFalse(accountVm.showRegistrationSheet.value)
    }
}
