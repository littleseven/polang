package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.data.local.RoomConversationStore
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.publishIfCompleted
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.repository.UserSettingsRepository
import com.mamba.picme.features.chat.ChatTurnCoordinator
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [ChatCleanupReportPublisher] 单测（Robolectric + Room 内存库，真实 DAO；当前会话 id 由 mock 仓储给定）。
 * 覆盖：发布到当前会话（agent 消息 + parts[0] 为 CleanupReport，byCategory 按 executedUris 所在分组计数）；
 * 同类目多组的已回收数相加；当前会话不存在时静默跳过；发布后刷新会话 updatedAt；
 * publishIfCompleted 只在 COMPLETED 时回联。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChatCleanupReportPublisherTest {

    private lateinit var db: AppDatabase
    private lateinit var messageDao: ChatMessageDao
    private lateinit var sessionDao: ChatSessionDao
    private lateinit var settingsRepository: UserSettingsRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        messageDao = db.chatMessageDao()
        sessionDao = db.chatSessionDao()
        settingsRepository = mockk()
        every { settingsRepository.chatCurrentSessionIdFlow } returns flowOf(SESSION_ID)
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `发布到当前会话并按类目计数`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))
        // 完全重复组 a(keeper)/b + 聊天转存组 e/f；已回收 b、e
        val plan = plan(
            executed = listOf("b", "e"),
            groups = listOf(dupGroup("a", "b"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
        )

        publisher().publish(plan)

        val row = messageDao.getRecentMessages(SESSION_ID, 10).single()
        assertEquals(SESSION_ID, row.sessionId)
        assertEquals("agent", row.role)
        assertEquals("artifact", row.modelUsed)
        assertEquals("data_artifact", row.type)
        val part = reportFor(row)
        assertEquals("plan-1", part.planId)
        assertEquals("p0", part.partId)
        assertEquals(70L, part.freedBytes)
        assertEquals(2, part.trashedCount)
        assertEquals(3, part.selectedCount)
        assertEquals(COMPLETED_AT, part.completedAt)
        assertEquals(mapOf("EXACT_DUP" to 1, "APP_NOISE" to 1), part.byCategory)
    }

    @Test
    fun `同类目多个分组的已回收数相加`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))
        // 两个完全重复组（每组各回收 1 张）+ 聊天转存组（回收 1 张）→ EXACT_DUP=2、APP_NOISE=1
        val plan = plan(
            executed = listOf("b", "d", "e"),
            groups = listOf(dupGroup("a", "b"), dupGroup("c", "d"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
        )

        publisher().publish(plan)

        val report = reportFor(messageDao.getRecentMessages(SESSION_ID, 10).single())
        assertEquals(mapOf("EXACT_DUP" to 2, "APP_NOISE" to 1), report.byCategory)
        assertEquals(110L, report.freedBytes)
        assertEquals(3, report.trashedCount)
    }

    @Test
    fun `当前会话不存在时静默跳过`() = runTest {
        // 当前会话已被删除（chat_sessions 无行）：不建会话、不插消息、不抛
        publisher().publish(plan(executed = listOf("b", "e")))

        assertNull(sessionDao.getSession(SESSION_ID))
        assertEquals(0, messageDao.getMessageCount(SESSION_ID))
    }

    @Test
    fun `发布后会话 updatedAt 被刷新`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理", updatedAt = 1L))
        val before = System.currentTimeMillis()

        publisher().publish(plan(executed = listOf("b", "e")))

        val updatedAt = sessionDao.getSession(SESSION_ID)!!.updatedAt
        assertTrue("updatedAt=$updatedAt should be >= $before", updatedAt >= before)
    }

    @Test
    fun `publishIfCompleted 只在 COMPLETED 时回联`() = runTest {
        sessionDao.insertSession(ChatSessionEntity(sessionId = SESSION_ID, title = "整理"))

        publisher().publishIfCompleted(plan(status = CleanupPlanStatus.CANCELLED, executed = listOf("b")))
        assertEquals(0, messageDao.getMessageCount(SESSION_ID))

        publisher().publishIfCompleted(plan(status = CleanupPlanStatus.COMPLETED, executed = listOf("b")))
        assertEquals(1, messageDao.getMessageCount(SESSION_ID))
    }

    private fun publisher() = ChatCleanupReportPublisher(
        delivery = TaskArtifactDelivery(
            deliverDetached = { turn, draft ->
                ChatTurnCoordinator(RoomConversationStore(db, AndroidArtifactStore(db)))
                    .publishDetached(turn, draft)
            },
        ) {
            ReplyLanguage.SIMPLIFIED_CHINESE
        },
        chatSessionDao = sessionDao,
        settingsRepository = settingsRepository,
    )

    private suspend fun reportFor(row: com.mamba.picme.data.local.ChatMessageEntity): MessagePart.CleanupReport {
        val ref = row.decodeParts().single() as MessagePart.ArtifactRef
        val content = AndroidArtifactStore(db).revision(ref.artifactId, ref.revisionId)!!.content as ArtifactContent.Text
        return MessagePartsCodec.decode("[${content.value}]")!!.single() as MessagePart.CleanupReport
    }

    /** 重复组：[keeper] 保留，[other] 为可回收成员（preselected）。 */
    private fun dupGroup(keeper: String, other: String) = CleanupPlanGroup(
        category = CleanupSuggestionKind.EXACT_DUP,
        sourceApp = null,
        members = listOf(member(keeper, keeper = true), member(other)),
        preselectedUris = setOf(other),
    )

    /** 非重复组：两成员都进默认勾选。 */
    private fun plainGroup(kind: CleanupSuggestionKind, first: String, second: String) = CleanupPlanGroup(
        category = kind,
        sourceApp = null,
        members = listOf(member(first), member(second)),
        preselectedUris = setOf(first, second),
    )

    private fun member(uri: String, keeper: Boolean = false) = CleanupPlanMember(
        uri = uri,
        sizeBytes = SIZE_BY_URI.getValue(uri),
        captureDate = 0L,
        keeper = keeper,
    )

    private fun plan(
        executed: List<String>,
        status: CleanupPlanStatus = CleanupPlanStatus.COMPLETED,
        groups: List<CleanupPlanGroup> = listOf(dupGroup("a", "b"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
    ) = CleanupPlan(
        id = "plan-1",
        createdAt = CREATED_AT,
        groups = groups,
        selectedUris = groups.flatMapTo(mutableSetOf()) { group -> group.preselectedUris },
        executedUris = executed,
        status = status,
        completedAt = if (status == CleanupPlanStatus.COMPLETED) COMPLETED_AT else null,
    )

    private companion object {
        const val SESSION_ID = "s1"
        const val CREATED_AT = 100L
        const val COMPLETED_AT = 99L

        /** a=10 b=20 c=30 d=40 e=50 f=60（字节）。 */
        val SIZE_BY_URI = mapOf("a" to 10L, "b" to 20L, "c" to 30L, "d" to 40L, "e" to 50L, "f" to 60L)
    }
}
