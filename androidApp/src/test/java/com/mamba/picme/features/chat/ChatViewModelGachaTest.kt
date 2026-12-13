package com.mamba.picme.features.chat

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.OptimizeCandidateGroup

import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.decodeParts
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelGachaTest : ChatViewModelTestBase() {

    private val gachaController = mockk<ChatOptimizeGachaController>(relaxUnitFun = true)

    override fun newViewModel(): ChatViewModel = super.newViewModelWithGacha(gachaController)

    private fun group() = OptimizeCandidateGroup(
        sourceImageUri = "content://media/1",
        scene = "GENERAL",
        recommendedIndex = 1,
        candidates = listOf(
            OptimizeCandidateGroup.Candidate("base", "file:///a.jpg", 6.0f, false),
            OptimizeCandidateGroup.Candidate("warm", "file:///b.jpg", 6.5f, false)
        ),
        usedFingerprints = listOf("fp1"),
        drawIndex = 1
    )

    /** gacha 行实体（parts-first：OptimizeCandidates part 落 partsJson，metadata 为投影 group JSON）。 */
    private fun gachaEntity(id: String = "msg1", group: OptimizeCandidateGroup = group()) = ChatMessageEntity(
        id = id, sessionId = "default",
        type = OptimizeCandidateGroup.MESSAGE_TYPE, role = "agent",
        content = "expl", metadata = group.toJson(), timestamp = 1L,
        partsJson = MessagePartsCodec.encode(listOf(MessagePart.OptimizeCandidates("p0", group))),
    )

    @Test
    fun `loadMessages restores gacha selection for pending candidates message`() = runTest {
        every { gachaController.hasPending("msg1") } returns true
        every { chatMessageDao.getMessagesBySession(any()) } returns flowOf(listOf(gachaEntity()))

        val vm = newViewModel()
        advanceUntilIdle()

        assertEquals(1, vm.gachaSelections.value["msg1"])
    }

    @Test
    fun `insertOptimizeCandidatesMessage persists optimize_candidates and seeds selection`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.insertOptimizeCandidatesMessage("default", "msg1", group(), "remote_deepseek")
        advanceUntilIdle()

        val slot = slot<ChatMessageEntity>()
        coVerify { chatMessageDao.insertMessage(capture(slot)) }
        assertEquals("data_artifact", slot.captured.type)
        val ref = slot.captured.decodeParts().filterIsInstance<MessagePart.ArtifactRef>().single()
        val restored = conversationStore.readArtifact(slot.captured.id)
        assertEquals(group(), com.mamba.picme.domain.artifact.ArtifactPayloadCodec.optimizeCandidates(
            (restored?.content as com.mamba.picme.domain.artifact.ArtifactContent.Text).value))
        assertEquals(1, vm.gachaSelections.value[slot.captured.id])
        assertEquals(ref.artifactId, restored?.artifactId)
    }

    @Test
    fun `onOptimizeGachaConfirm rewrites message to agent image`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()
        val inserted = mutableListOf<ChatMessageEntity>()
        coEvery { chatMessageDao.insertMessage(capture(inserted)) } answers { }
        vm.insertOptimizeCandidatesMessage("default", "msg1", group(), "remote_deepseek")
        advanceUntilIdle()
        val messageId = inserted.last().id
        coEvery { gachaController.confirm(messageId, 1) } returns
            ChatOptimizeGachaController.ConfirmResult("file:///full.jpg", mockk())

        vm.onOptimizeGachaConfirm(messageId, 1) { }
        advanceUntilIdle()

        val restored = conversationStore.readArtifact(messageId)
        assertEquals(com.mamba.picme.domain.artifact.ArtifactKind.MEDIA, restored?.kind)
        assertEquals("file:///full.jpg", (restored?.content as? com.mamba.picme.domain.artifact.ArtifactContent.Reference)?.ref)
        assertEquals(messageId, inserted.last().id)
        assertEquals("data_artifact", inserted.last().type)
    }

    @Test
    fun `onOptimizeGachaConfirm failure keeps message and reports error`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()
        coEvery { gachaController.confirm("msg1", 1) } returns null

        var failed = false
        vm.onOptimizeGachaConfirm("msg1", 1) { ok -> failed = !ok }
        advanceUntilIdle()

        assertTrue(failed)
        coVerify(exactly = 0) { chatMessageDao.insertMessage(any()) }
    }

    @Test
    fun `onOptimizeGachaReroll rewrites message parts and resets selection`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()
        val inserted = mutableListOf<ChatMessageEntity>()
        coEvery { chatMessageDao.insertMessage(capture(inserted)) } answers { }
        vm.insertOptimizeCandidatesMessage("default", "msg1", group(), "remote_deepseek")
        advanceUntilIdle()
        val messageId = inserted.last().id
        val newGroup = group().copy(drawIndex = 2, recommendedIndex = 0)
        coEvery { gachaController.reroll(messageId) } returns
            ChatOptimizeGachaController.RerollOutcome.Rerolled(newGroup)

        vm.onOptimizeGachaReroll(messageId) { }
        advanceUntilIdle()

        val restored = conversationStore.readArtifact(messageId)
        assertEquals(newGroup, com.mamba.picme.domain.artifact.ArtifactPayloadCodec.optimizeCandidates(
            (restored?.content as com.mamba.picme.domain.artifact.ArtifactContent.Text).value))
        assertEquals(0, vm.gachaSelections.value[messageId])
    }

    @Test
    fun `onOptimizeGachaReroll ignores concurrent tap while rerolling`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()
        val gate = kotlinx.coroutines.CompletableDeferred<ChatOptimizeGachaController.RerollOutcome>()
        coEvery { gachaController.reroll("msg1") } coAnswers { gate.await() }

        var results = 0
        vm.onOptimizeGachaReroll("msg1") { results++ }
        vm.onOptimizeGachaReroll("msg1") { results++ } // 应被防抖忽略
        gate.complete(
            ChatOptimizeGachaController.RerollOutcome.Rerolled(group().copy(drawIndex = 2))
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { gachaController.reroll("msg1") }
        assertEquals(1, results)
        assertTrue(vm.gachaRerolling.value.isEmpty())
    }

    @Test
    fun `clearChat discards pending gacha groups`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.clearChat()
        advanceUntilIdle()

        coVerify { gachaController.discardPending("default", any()) }
    }

    @Test
    fun `clearChat clears gacha selections`() = runTest {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.insertOptimizeCandidatesMessage("default", "msg1", group(), "remote_deepseek")
        advanceUntilIdle()
        assertEquals(1, vm.gachaSelections.value.values.single())

        vm.clearChat()
        advanceUntilIdle()

        assertTrue(vm.gachaSelections.value.isEmpty())
    }
}
