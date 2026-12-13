package com.mamba.picme.features.chat.capability

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.inference.remote.tool.ChatHistoryRecall
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.RoomConversationStore
import com.mamba.picme.data.local.insertPartsMessage
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import kotlinx.coroutines.test.runTest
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
class ChatHistoryRecallCapabilityTest {

    private lateinit var db: AppDatabase
    private lateinit var capability: ChatHistoryRecallCapability

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        capability = ChatHistoryRecallCapability(
            conversationStore = RoomConversationStore(db, AndroidArtifactStore(db)),
        )
    }

    @After
    fun teardown() = db.close()

    private suspend fun seedText(sessionId: String, role: ModelInputRole, text: String, timestamp: Long) {
        db.chatMessageDao().insertPartsMessage(
            sessionId = sessionId,
            role = role,
            parts = listOf(MessagePart.Text(partId = "p0", markdown = text, state = PartState.DONE)),
            timestamp = timestamp,
            id = "$sessionId-$timestamp",
        )
    }

    @Test
    fun `recall enforces session isolation excludes non-text rows and clamps limit`() = runTest {
        seedText("s1", ModelInputRole.USER, "帮我找海边的照片", 100)
        seedText("s1", ModelInputRole.ASSISTANT, "找到了 12 张海边照片", 200)
        seedText("s1", ModelInputRole.USER, "只要去年的", 300)
        seedText("s2", ModelInputRole.USER, "海边的照片（别的会话）", 150)
        db.chatMessageDao().insertPartsMessage(
            sessionId = "s1",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.HtmlCard(partId = "p0", html = "<div>海边</div>")),
            timestamp = 400,
            id = "s1-card",
        )

        val matched = capability.execute(
            AgentCommand.RecallChatHistory(query = "海边", limit = 20),
            AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1"),
            null,
        ).getOrNull() as AgentAction.TextReply
        assertEquals(
            "[历史召回] 共 2 条（按时间正序）：\nuser: 帮我找海边的照片\nagent: 找到了 12 张海边照片",
            matched.message,
        )

        val clamped = capability.execute(
            AgentCommand.RecallChatHistory(query = "海边", limit = 0),
            AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1"),
            null,
        ).getOrNull() as AgentAction.TextReply
        assertTrue(clamped.message.startsWith("[历史召回] 共 1 条"))
        assertEquals(50, ChatHistoryRecall.clampLimit(999))
    }

    @Test
    fun `blank query takes newest N ascending and unsupported command errors`() = runTest {
        (1..25).forEach { idx -> seedText("s1", ModelInputRole.USER, "消息-$idx", timestamp = idx * 10L) }

        val reply = capability.execute(
            AgentCommand.RecallChatHistory(query = "", limit = 5),
            AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1"),
            null,
        ).getOrNull() as AgentAction.TextReply
        assertTrue(reply.message.startsWith("[历史召回] 共 5 条（按时间正序）："))
        assertTrue(reply.message.contains("消息-21"))
        assertFalse(reply.message.contains("消息-1\n"))
        assertTrue(reply.message.endsWith("消息-25"))

        val err = capability.execute(
            AgentCommand.RecallMemory(query = "x"),
            AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1"),
            null,
        ).getOrNull()
        assertTrue(err is AgentAction.Error)
    }
}
