package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.data.local.RoomConversationStore
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.routine.CleanupCadence
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.domain.routine.CleanupReminderRecord
import com.mamba.picme.domain.routine.CleanupRoutineRepository
import com.mamba.picme.domain.routine.CleanupRoutineSnapshot
import com.mamba.picme.domain.routine.CleanupRoutineSummary
import com.mamba.picme.domain.routine.CleanupSchedule
import com.mamba.picme.features.chat.ChatTurnCoordinator
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChatCleanupReminderPublisherTest {
    private lateinit var db: AppDatabase
    private lateinit var messageDao: ChatMessageDao
    private lateinit var sessionDao: ChatSessionDao
    private lateinit var routineRepository: FakeRoutineRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        messageDao = db.chatMessageDao()
        sessionDao = db.chatSessionDao()
        routineRepository = FakeRoutineRepository()
        runBlocking { routineRepository.savePending(summary()) }
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `same cycle publishes once and a new cycle publishes a new reminder`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))
        val publisher = publisher()

        publisher.deliverPending(SESSION_ID)
        publisher.deliverPending(SESSION_ID)

        assertEquals(1, messageDao.getMessageCount(SESSION_ID))
        assertEquals("2026-W51", routineRepository.snapshot().pending?.deliveredCycleId)
        val ref = messageDao.getRecentMessages(SESSION_ID, 10).single().decodeParts().single() as MessagePart.ArtifactRef
        val content = AndroidArtifactStore(db).revision(ref.artifactId, ref.revisionId)!!.content as ArtifactContent.Text
        val part = MessagePartsCodec.decode("[${content.value}]")!!.single() as MessagePart.CleanupReminder
        assertEquals("2026-W51", part.cycleId)
        assertEquals(12, part.candidateCount)

        routineRepository.savePending(summary("2026-W52"))
        publisher.deliverPending(SESSION_ID)
        assertEquals(2, messageDao.getMessageCount(SESSION_ID))
    }

    @Test
    fun `missing session keeps pending and does not mark delivered`() = runTest {
        publisher().deliverPending(SESSION_ID)

        assertEquals(0, messageDao.getMessageCount(SESSION_ID))
        assertNull(routineRepository.snapshot().pending?.deliveredCycleId)
    }

    private fun publisher() = ChatCleanupReminderPublisher(
        delivery = TaskArtifactDelivery(
            deliverDetached = { turn, draft ->
                ChatTurnCoordinator(RoomConversationStore(db, AndroidArtifactStore(db))).publishDetached(turn, draft)
            },
        ) {
            ReplyLanguage.SIMPLIFIED_CHINESE
        },
        chatSessionDao = sessionDao,
        routineRepository = routineRepository,
    )

    private fun summary(cycleId: String = "2026-W51") = CleanupRoutineSummary(
        cycleId = cycleId,
        candidateCount = 12,
        reclaimBytes = 1024L,
        newCandidateCount = 12,
        deltaBytes = 1024L,
        topSources = listOf(AppSource.WECHAT),
        analyzedAt = 123L,
    )

    private class FakeRoutineRepository : CleanupRoutineRepository {
        private var state = CleanupRoutineSnapshot(CleanupSchedule(cadence = CleanupCadence.WEEKLY))
        override val schedule: Flow<CleanupSchedule> = MutableStateFlow(state.schedule)
        override suspend fun snapshot(): CleanupRoutineSnapshot = state
        override suspend fun updateSchedule(schedule: CleanupSchedule) {
            state = state.copy(schedule = schedule)
        }
        override suspend fun savePending(summary: CleanupRoutineSummary) {
            state = state.copy(pending = CleanupReminderRecord(summary))
        }
        override suspend fun markReminder(cycleId: String, state: CleanupReminderActionState) {
            val pending = this.state.pending ?: return
            if (pending.summary.cycleId == cycleId) this.state = this.state.copy(pending = pending.copy(state = state))
        }
        override suspend fun markDelivered(cycleId: String) {
            val pending = state.pending ?: return
            state = state.copy(lastShownSummary = pending.summary, pending = pending.copy(deliveredCycleId = cycleId))
        }
        override fun reminderState(cycleId: String): Flow<CleanupReminderActionState?> =
            MutableStateFlow(state.pending?.takeIf { it.summary.cycleId == cycleId }?.state)
    }

    private companion object {
        const val SESSION_ID = "s1"
    }
}
