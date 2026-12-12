package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.agent.core.runtime.state.SceneManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatMediaWriteCapabilityTest {

    private val context = AgentContext(scene = AgentScene.CHAT)
    private val capability = ChatMediaWriteCapability.getInstance()

    @After
    fun tearDown() {
        capability.unbindDelegate()
    }

    private class RecordingDelegate : ChatMediaWriteCapability.Delegate {
        val deleted = mutableListOf<List<String>>()
        val favorited = mutableListOf<Pair<String, Boolean>>()
        val selected = mutableListOf<Pair<String, Boolean>>()
        val shared = mutableListOf<List<String>>()

        override suspend fun onDeleteMedia(mediaIds: List<String>): String {
            deleted.add(mediaIds)
            return "已删除 ${mediaIds.size} 项"
        }

        override suspend fun onFavoriteMedia(mediaId: String, favorite: Boolean): String {
            favorited.add(mediaId to favorite)
            return "ok"
        }

        override suspend fun onSelectMedia(mediaId: String, selected: Boolean): String {
            this.selected.add(mediaId to selected)
            return "ok"
        }

        override suspend fun onShareMedia(mediaIds: List<String>): String {
            shared.add(mediaIds)
            return "ok"
        }
    }

    @Test
    fun `declares CHAT write commands and delegates delete favorite and select`() = runBlocking {
        assertEquals(listOf(SceneManager.Scene.CHAT), capability.activeScenes())
        assertEquals(listOf("delete_media", "favorite_media", "select_media", "share_media"), capability.supportedCommands())

        val delegate = RecordingDelegate()
        capability.bindDelegate(delegate)

        val deleteResult = capability.execute(AgentCommand.DeleteMedia(mediaIds = listOf("1", "2")), context, null).getOrNull()
        assertEquals("已删除 2 项", (deleteResult as AgentAction.TextReply).message)
        assertEquals(listOf(listOf("1", "2")), delegate.deleted)

        capability.execute(AgentCommand.FavoriteMedia(mediaId = "9", favorite = false), context, null)
        capability.execute(AgentCommand.SelectMedia(mediaId = "8", selected = true), context, null)
        assertEquals(listOf("9" to false), delegate.favorited)
        assertEquals(listOf("8" to true), delegate.selected)
    }

    @Test
    fun `empty ids unbound delegate and unsupported command return expected errors`() = runBlocking {
        capability.unbindDelegate()
        val unavailable = capability.execute(AgentCommand.DeleteMedia(mediaIds = listOf("1")), context, null).getOrNull()
        assertEquals(AgentErrorCode.CAPABILITY_UNAVAILABLE, (unavailable as AgentAction.Error).errorCode)

        capability.bindDelegate(RecordingDelegate())
        val invalid = capability.execute(AgentCommand.DeleteMedia(mediaIds = emptyList()), context, null).getOrNull()
        assertEquals(AgentErrorCode.INVALID_PARAMS, (invalid as AgentAction.Error).errorCode)

        val unsupported = capability.execute(AgentCommand.TextReply(message = "hi"), context, null).getOrNull()
        assertTrue(unsupported is AgentAction.Error)
        assertEquals(AgentErrorCode.METHOD_NOT_FOUND, (unsupported as AgentAction.Error).errorCode)
    }
}
