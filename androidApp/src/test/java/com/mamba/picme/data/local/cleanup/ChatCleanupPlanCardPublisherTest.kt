package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.chat.MessagePart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [ChatCleanupPlanCardPublisher] 单测（Robolectric + Room 内存库，真实 DAO；会话 id 由调用方显式给定——
 * 对话路径插进的是「发起请求的会话」而非「当前会话」）。
 * 覆盖：方案卡写进指定会话（assistant 消息 + parts[0] = CleanupPlan，行 type = data_cleanup_plan）；
 * 会话不存在时不写也不建会话；通知卡带 notice 且 planId 为空串；同一方案出两次卡是两行（id 不重复）；
 * 写入后刷新会话 updatedAt；「方案已更新」卡带 planId 与 ANALYSIS_DONE（D5 分析完成后的回联）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChatCleanupPlanCardPublisherTest {

    private lateinit var db: AppDatabase
    private lateinit var messageDao: ChatMessageDao
    private lateinit var sessionDao: ChatSessionDao

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        messageDao = db.chatMessageDao()
        sessionDao = db.chatSessionDao()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `方案卡写进指定会话`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))

        publisher().publishPlanCard(sessionId = SESSION_ID, planId = PLAN_ID)

        val rows = messageDao.getMessagesBySession(SESSION_ID).first()
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals(SESSION_ID, row.sessionId)
        assertEquals("agent", row.role)
        assertEquals("data_cleanup_plan", row.type)
        assertEquals(MessagePart.CleanupPlan(partId = "p0", planId = PLAN_ID), row.decodeParts()[0])
    }

    @Test
    fun `会话不存在时不写`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))
        publisher().publishPlanCard(sessionId = SESSION_ID, planId = PLAN_ID)
        publisher().publishNotice(sessionId = SESSION_ID, notice = CleanupPlanNotice.NOTHING_TO_CLEAN)
        val before = messageDao.getMessageCount(SESSION_ID)

        // 目标会话已被删除：不凭空建会话、不插消息、不抛；已有行数不变
        publisher().publishPlanCard(sessionId = MISSING_SESSION_ID, planId = PLAN_ID)
        publisher().publishNotice(sessionId = MISSING_SESSION_ID, notice = CleanupPlanNotice.FAILED)

        assertEquals(before, messageDao.getMessageCount(SESSION_ID))
        assertEquals(0, messageDao.getMessageCount(MISSING_SESSION_ID))
        assertNull(sessionDao.getSession(MISSING_SESSION_ID))
    }

    @Test
    fun `通知卡带 notice 且 planId 为空串`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))

        publisher().publishNotice(sessionId = SESSION_ID, notice = CleanupPlanNotice.FAILED)

        val row = messageDao.getRecentMessages(SESSION_ID, 10).single()
        assertEquals("data_cleanup_plan", row.type)
        assertEquals(
            MessagePart.CleanupPlan(partId = "p0", planId = "", notice = CleanupPlanNotice.FAILED),
            row.decodeParts().single(),
        )
    }

    @Test
    fun `方案已更新卡带 planId 与 ANALYSIS_DONE 写进指定会话`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))

        // D5：去重分析完成后回联的「分析完成，方案已更新」卡——卡片照常按 planId 读方案
        publisher().publishUpdated(sessionId = SESSION_ID, planId = PLAN_ID)

        val row = messageDao.getRecentMessages(SESSION_ID, 10).single()
        assertEquals("agent", row.role)
        assertEquals("data_cleanup_plan", row.type)
        assertEquals(
            MessagePart.CleanupPlan(partId = "p0", planId = PLAN_ID, notice = CleanupPlanNotice.ANALYSIS_DONE),
            row.decodeParts().single(),
        )
        // 当前会话已删：与其它卡一样不写也不建会话
        publisher().publishUpdated(sessionId = MISSING_SESSION_ID, planId = PLAN_ID)
        assertNull(sessionDao.getSession(MISSING_SESSION_ID))
        assertEquals(1, messageDao.getMessageCount(SESSION_ID))
    }

    @Test
    fun `同一方案出两次卡是两行`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))

        // 同一毫秒连发两次：id 靠序号兜底不碰撞，不被 insertPartsMessage 的 REPLACE 语义覆盖
        publisher().publishPlanCard(sessionId = SESSION_ID, planId = PLAN_ID)
        publisher().publishPlanCard(sessionId = SESSION_ID, planId = PLAN_ID)

        val rows = messageDao.getRecentMessages(SESSION_ID, 10)
        assertEquals(2, rows.size)
        assertNotEquals(rows[0].id, rows[1].id)
        rows.forEach { row ->
            assertEquals(MessagePart.CleanupPlan(partId = "p0", planId = PLAN_ID), row.decodeParts().single())
        }
    }

    @Test
    fun `写入后会话 updatedAt 被刷新`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理", updatedAt = 1L))
        val before = System.currentTimeMillis()

        publisher().publishPlanCard(sessionId = SESSION_ID, planId = PLAN_ID)

        val updatedAt = sessionDao.getSession(SESSION_ID)!!.updatedAt
        assertTrue("updatedAt=$updatedAt should be >= $before", updatedAt >= before)
    }

    private fun publisher() = ChatCleanupPlanCardPublisher(
        chatMessageDao = messageDao,
        chatSessionDao = sessionDao,
    )

    private companion object {
        const val SESSION_ID = "s1"
        const val MISSING_SESSION_ID = "s-missing"
        const val PLAN_ID = "plan-1"
    }
}
