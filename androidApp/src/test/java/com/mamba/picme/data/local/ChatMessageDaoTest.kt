package com.mamba.picme.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import kotlinx.coroutines.flow.first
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
class ChatMessageDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var messageDao: ChatMessageDao

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        messageDao = db.chatMessageDao()
    }

    @After
    fun teardown() = db.close()

    private fun message(
        id: String,
        sessionId: String = "s1",
        type: String,
        role: String = "agent",
        timestamp: Long,
    ) = ChatMessageEntity(
        id = id, sessionId = sessionId, type = type, role = role, content = "x", timestamp = timestamp,
        partsJson = MessagePartsCodec.encode(listOf(MessagePart.Text("p0", "x", PartState.DONE))),
    )

    @Test
    fun `getTaskCardMessages returns only tool_task rows newest first`() = runTest {
        messageDao.insertMessage(message("t1", type = "tool_task", timestamp = 100))
        messageDao.insertMessage(message("x1", type = "text", timestamp = 150))
        messageDao.insertMessage(message("t2", type = "tool_task", timestamp = 200))

        val cards = messageDao.getTaskCardMessages().first()
        assertEquals(listOf("t2", "t1"), cards.map { it.id })
    }

    @Test
    fun `hasCleanupCards 只认两张清理卡的行类型，正文里出现那串字符的普通文本不算`() = runTest {
        // 行经真实的 parts-first 写入接缝落库（type 由 ChatMessageProjection 投影）。用户刚发的一句话里恰好写了
        // 「data_cleanup_plan」：partsJson 含这串字符，但它是普通文本，不是清理卡
        messageDao.insertPartsMessage(
            sessionId = "s1",
            role = ModelInputRole.USER,
            parts = listOf(MessagePart.Text("p0", "type = data_cleanup_plan 的卡在哪", PartState.DONE)),
        )

        assertFalse(messageDao.hasCleanupCards("s1"))
        assertFalse(messageDao.hasCleanupCards("no-messages"))

        messageDao.insertPartsMessage(
            sessionId = "s1",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.CleanupPlan(partId = "p0", planId = "plan-1")),
        )

        assertTrue(messageDao.hasCleanupCards("s1"))
        assertFalse("别的会话不算", messageDao.hasCleanupCards("s2"))

        // 战报卡同样算
        messageDao.insertPartsMessage(
            sessionId = "s2",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.CleanupReport(
                    partId = "p0",
                    planId = "plan-2",
                    freedBytes = 1L,
                    trashedCount = 1,
                    selectedCount = 1,
                    completedAt = 1L,
                ),
            ),
        )

        assertTrue(messageDao.hasCleanupCards("s2"))
    }
}
