package com.mamba.picme.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.chat.ToolPartState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * parts-first 写接缝 DAO 级 Robolectric 往返测试（D1a）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChatMessagePartsProjectionTest {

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

    @Test
    fun `insertPartsMessage and insertPartsMessages round-trip parts and merge extra metadata`() = runTest {
        val parts = listOf(MessagePart.Reasoning("p0", "先想"), MessagePart.Text("p1", "后答"))
        val textId = messageDao.insertPartsMessage(
            sessionId = "s1", role = ModelInputRole.ASSISTANT, parts = parts, modelUsed = "remote_deepseek",
        )
        val textRow = messageDao.getMessageById(textId)!!
        assertEquals(parts, textRow.decodeParts())
        assertEquals("text", textRow.type)
        assertEquals("agent", textRow.role)
        assertEquals("后答", textRow.content)

        val task = EngineerTaskState(taskId = "t1", sourceText = "修一下", startedAtMs = 1L, updatedAtMs = 2L)
        messageDao.insertPartsMessage(
            sessionId = "s1", role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.TaskCard("p0", "t1", ToolPartState.OUTPUT_AVAILABLE, task)),
            id = "t1", timestamp = 1L, extraMetadataJson = """{"prompt_len":10}""",
        )
        val taskRow = messageDao.getMessageById("t1")!!
        assertTrue(taskRow.metadata!!.contains("\"engineer_task\"") && taskRow.metadata.contains("\"prompt_len\":10"))
        assertEquals(listOf("t1"), messageDao.getTaskCardMessages().first().map { it.id })

        val batch = listOf(
            PartsMessageRow(
                id = "b1",
                sessionId = "s1",
                role = ModelInputRole.USER,
                parts = listOf(
                    MessagePart.Image("p0", "file://a"),
                    MessagePart.Text("p1", "配文"),
                ),
                timestamp = 1L,
            ),
            PartsMessageRow(
                id = "b2",
                sessionId = "s1",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.OptimizeCandidates("p0", candidateGroup())),
                modelUsed = "remote_deepseek",
                timestamp = 2L,
                extraMetadataJson = """{"prompt_len":5}""",
            ),
        )
        messageDao.insertPartsMessages(batch)
        assertEquals("image", messageDao.getMessageById("b1")!!.type)
        val gachaMeta = JSONObject(messageDao.getMessageById("b2")!!.metadata!!)
        assertEquals("content://media/1", gachaMeta.getString("sourceImageUri"))
        assertEquals(5, gachaMeta.getInt("prompt_len"))
    }

    @Test
    fun `replacePartsMessage preserves row metadata, updates projection, and clears stale keys on type swap`() = runTest {
        val group = candidateGroup()
        val id = messageDao.insertPartsMessage(
            sessionId = "s1", role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.OptimizeCandidates("p0", group)),
            id = "g1", modelUsed = "remote_deepseek", timestamp = 42L, extraMetadataJson = """{"prompt_len":7}""",
        )

        val nextGroup = group.copy(drawIndex = 2, recommendedIndex = 0)
        messageDao.replacePartsMessage(messageDao.getMessageById(id)!!, listOf(MessagePart.OptimizeCandidates("p0", nextGroup)))
        val replaced = messageDao.getMessageById(id)!!
        assertEquals(listOf(MessagePart.OptimizeCandidates("p0", nextGroup)), replaced.decodeParts())
        assertEquals("remote_deepseek", replaced.modelUsed)
        assertEquals(42L, replaced.timestamp)
        assertTrue(replaced.metadata!!.contains("\"drawIndex\":2") && replaced.metadata.contains("\"prompt_len\":7"))

        messageDao.replacePartsMessage(replaced, listOf(MessagePart.Image("p0", "file:///full.jpg")))
        val swapped = messageDao.getMessageById(id)!!
        assertEquals("image", swapped.type)
        assertEquals("file:///full.jpg", swapped.content)
        val swappedMetadata = JSONObject(swapped.metadata!!)
        assertEquals("file:///full.jpg", swappedMetadata.getString("imageUri"))
        assertEquals(7, swappedMetadata.getInt("prompt_len"))
        assertTrue(!swappedMetadata.has("sourceImageUri") && !swappedMetadata.has("candidates"))
    }

    private fun candidateGroup(): OptimizeCandidateGroup = OptimizeCandidateGroup(
        sourceImageUri = "content://media/1", scene = "GENERAL", recommendedIndex = 1,
        candidates = listOf(OptimizeCandidateGroup.Candidate("base", "file:///a.jpg", 6.0f, false)),
        usedFingerprints = listOf("fp1"), drawIndex = 1,
    )
}
