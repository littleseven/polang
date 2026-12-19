package com.mamba.picme.data.artifact

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.domain.backup.BackupChatRestoreMapper
import com.mamba.picme.domain.backup.model.BackupChatMessage
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.data.local.insertPartsMessage
import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LegacyArtifactMigrationTest {
    private lateinit var db: AppDatabase
    private lateinit var store: AndroidArtifactStore

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = AndroidArtifactStore(db)
    }

    @After fun tearDown() = db.close()

    @Test fun everyLegacyCardMigratesOnceWithoutReplayingTools() = runTest {
        val parts = allParts()
        db.chatMessageDao().insertPartsMessage(
            "s1", ModelInputRole.ASSISTANT, parts, id = "m1",
        )

        LegacyArtifactMigration(db, store).migrateBatch()
        LegacyArtifactMigration(db, store).migrateBatch()

        val migrated = db.chatMessageDao().getMessageById("m1")!!.decodeParts()
        assertEquals(10, migrated.filterIsInstance<MessagePart.ArtifactRef>().size)
        assertTrue(migrated.any { it is MessagePart.TaskCard })
        assertTrue(migrated.any { it is MessagePart.Text })
        assertTrue(migrated.any { it is MessagePart.SourceUrl })
        assertEquals(10, db.artifactDao().countArtifacts())
        assertEquals(10, db.artifactDao().countRevisions())
        migrated.filterIsInstance<MessagePart.ArtifactRef>().forEach {
            assertNotNull(store.revision(it.artifactId, it.revisionId))
        }
    }

    @Test fun failedRowKeepsOriginalPartsAndRetriesWithoutDuplicatingArtifact() = runTest {
        db.chatMessageDao().insertPartsMessage(
            "s1", ModelInputRole.ASSISTANT,
            listOf(MessagePart.HtmlCard("p0", "<p>old</p>")), id = "m1",
        )
        LegacyArtifactMigration(db, store, beforeReplace = { error("interrupt") }).migrateBatch()

        assertTrue(db.chatMessageDao().getMessageById("m1")!!.decodeParts().single() is MessagePart.HtmlCard)
        assertEquals(1, db.artifactDao().countArtifacts())

        LegacyArtifactMigration(db, store).migrateBatch()

        assertTrue(db.chatMessageDao().getMessageById("m1")!!.decodeParts().single() is MessagePart.ArtifactRef)
        assertEquals(1, db.artifactDao().countArtifacts())
        assertEquals(1, db.artifactDao().countRevisions())
    }

    @Test fun userInputAndUnknownFuturePartStayUntouched() = runTest {
        val unknown = """[{"type":"data_future_x","partId":"p0","fallbackSummary":"future"}]"""
        db.chatMessageDao().insertMessage(
            ChatMessageEntity(
                "user",
                "s1",
                "image",
                "user",
                "content://user",
                1,
                partsJson = MessagePartsCodec.encode(
                    listOf(MessagePart.Image("p0", "content://user"))
                ),
            ),
        )
        db.chatMessageDao().insertMessage(
            ChatMessageEntity("future", "s1", "text", "agent", "", 2, partsJson = unknown),
        )

        LegacyArtifactMigration(db, store).migrateBatch()

        assertEquals(unknown, db.chatMessageDao().getMessageById("future")!!.partsJson)
        assertTrue(db.chatMessageDao().getMessageById("user")!!.decodeParts().single() is MessagePart.Image)
        assertEquals(0, db.artifactDao().countArtifacts())
    }

    @Test fun backupRestoredLegacyCardJoinsTheSameMigration() = runTest {
        val backup = BackupChatMessage(
            id = "backup-1", sessionId = "s1", type = "tool_chart", content = "<svg/>",
            timestamp = 1, partsJson = MessagePartsCodec.encode(listOf(MessagePart.Chart("p0", "<svg/>"))),
        )
        val restored = BackupChatRestoreMapper.mapRow(backup, v6OrLater = true)!!
        db.chatMessageDao().insertPartsMessage(
            restored.sessionId, restored.role, restored.parts, restored.modelUsed, restored.timestamp, restored.id,
        )

        LegacyArtifactMigration(db, store).migrateBatch()

        val part = db.chatMessageDao().getMessageById("backup-1")!!.decodeParts().single()
        assertTrue(part is MessagePart.ArtifactRef)
        val ref = part as MessagePart.ArtifactRef
        assertNotNull(store.revision(ref.artifactId, ref.revisionId))
    }

    private fun allParts(): List<MessagePart> = listOf(
        MessagePart.Chart("p0", "<svg/>"),
        MessagePart.HtmlCard("p1", "<p>html</p>"),
        MessagePart.OpenUiCard("p2", "root = Card([])", "summary"),
        MessagePart.InteractiveApp(
            "p3", "call-1", "weathersg", "map", "mcp_weathersg__map", "ui://map",
            "hash", "{}", resultText = "sunny", resultSnapshotId = "snapshot-1",
        ),
        MessagePart.EditResult("p4", "file://edit", "edited"),
        MessagePart.OptimizeCandidates(
            "p5",
            OptimizeCandidateGroup("file://source", "scene", 0, emptyList(), emptyList(), 1),
        ),
        MessagePart.CleanupPlan("p6", "plan-1"),
        MessagePart.CleanupReport("p7", "plan-1", 10, 1, 2, completedAt = 1),
        MessagePart.BrowserLive("p8", "browser-1"),
        MessagePart.Image("p9", "file://agent", saved = true),
        MessagePart.TaskCard(
            "p10", "task-1", com.mamba.picme.domain.chat.ToolPartState.INPUT_AVAILABLE,
            EngineerTaskState("task-1", "task", startedAtMs = 1, updatedAtMs = 1),
        ),
        MessagePart.Text("p11", "text"),
        MessagePart.Reasoning("p12", "reasoning"),
        MessagePart.SourceUrl("p13", "source", "https://example.com"),
    )
}
