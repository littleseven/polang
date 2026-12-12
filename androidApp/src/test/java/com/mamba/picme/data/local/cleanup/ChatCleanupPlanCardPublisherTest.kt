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
    fun `publishes plan, notice, updated, and duplicate cards with unique ids and refreshes session updatedAt`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理", updatedAt = 1L))
        val before = System.currentTimeMillis()
        val pub = publisher()

        pub.publishPlanCard(SESSION_ID, PLAN_ID)
        pub.publishPlanCard(SESSION_ID, PLAN_ID)
        pub.publishNotice(SESSION_ID, CleanupPlanNotice.FAILED)
        pub.publishUpdated(SESSION_ID, PLAN_ID)

        val rows = messageDao.getRecentMessages(SESSION_ID, 10)
        assertEquals(4, rows.size)
        assertEquals(4, rows.map { it.id }.toSet().size)
        assertNotEquals(rows[0].id, rows[1].id)
        assertTrue(rows.all { it.sessionId == SESSION_ID && it.role == "agent" && it.type == "data_cleanup_plan" })
        val parts = rows.map { it.decodeParts().single() }
        assertTrue(MessagePart.CleanupPlan("p0", PLAN_ID) in parts)
        assertTrue(MessagePart.CleanupPlan("p0", "", notice = CleanupPlanNotice.FAILED) in parts)
        assertTrue(MessagePart.CleanupPlan("p0", PLAN_ID, notice = CleanupPlanNotice.ANALYSIS_DONE) in parts)
        assertTrue(sessionDao.getSession(SESSION_ID)!!.updatedAt >= before)
    }

    @Test
    fun `ignores publishing to nonexistent session without creating session or rows`() = runTest {
        val pub = publisher()
        pub.publishPlanCard(MISSING_SESSION_ID, PLAN_ID)
        pub.publishNotice(MISSING_SESSION_ID, CleanupPlanNotice.FAILED)
        pub.publishUpdated(MISSING_SESSION_ID, PLAN_ID)

        assertEquals(0, messageDao.getMessageCount(MISSING_SESSION_ID))
        assertNull(sessionDao.getSession(MISSING_SESSION_ID))
    }

    private fun publisher() = ChatCleanupPlanCardPublisher(chatMessageDao = messageDao, chatSessionDao = sessionDao)

    private companion object {
        const val SESSION_ID = "s1"
        const val MISSING_SESSION_ID = "s-missing"
        const val PLAN_ID = "plan-1"
    }
}
