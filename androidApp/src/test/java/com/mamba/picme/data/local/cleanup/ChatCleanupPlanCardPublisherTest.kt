package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.RoomConversationStore
import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.features.chat.ChatTurnCoordinator
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery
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
        assertEquals(2, rows.size)
        assertEquals(2, rows.map { it.id }.toSet().size)
        assertNotEquals(rows[0].id, rows[1].id)
        assertTrue(rows.all { it.sessionId == SESSION_ID && it.role == "agent" && it.type == "data_artifact" })
        val refs = rows.map { it.decodeParts().single() as MessagePart.ArtifactRef }
        assertTrue(refs.any { it.artifactId == "cleanup_plan-$PLAN_ID" })
        assertTrue(refs.any { it.artifactId == "cleanup_plan-notice" })
        assertTrue(refs.any { it.fallbackSummary == CleanupPlanNotice.ANALYSIS_DONE.name })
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

    private fun publisher() = ChatCleanupPlanCardPublisher(
        delivery = TaskArtifactDelivery(
            deliverDetached = { turn, draft ->
                ChatTurnCoordinator(RoomConversationStore(db, AndroidArtifactStore(db)))
                    .publishDetached(turn, draft)
            },
        ) {
            ReplyLanguage.SIMPLIFIED_CHINESE
        },
        chatSessionDao = sessionDao,
    )

    private companion object {
        const val SESSION_ID = "s1"
        const val MISSING_SESSION_ID = "s-missing"
        const val PLAN_ID = "plan-1"
    }
}
