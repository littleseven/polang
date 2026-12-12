package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.agent.core.model.context.GallerySummary
import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.FakeLocalHandleDao
import com.mamba.picme.data.local.LocalHandleDao
import com.mamba.picme.data.local.LocalHandleEntity
import com.mamba.picme.data.local.LocalHandleStore
import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.ScanPhotoEntry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatGallerySummaryCapabilityTest {

    private val context = AgentContext(scene = AgentScene.CHAT)
    private val capability = ChatGallerySummaryCapability.getInstance()
    private val dao = FakeLocalHandleDao()
    private val store = LocalHandleStore(dao)
    private val delegate = StubDelegate()

    private val summary = GallerySummary(
        totalPhotos = 10, totalVideos = 2, totalMedia = 12, hasFaceCount = 3,
        personClusterCount = 1, namedPersonCount = 1, labeledCount = 8, unlabeledCount = 4,
        semanticEncodedCount = 5, remainingPass1 = 0, remainingPass3 = 4,
        isScanning = false, recommendation = GallerySummary.ScanRecommendation.INCREMENTAL,
    )

    private val library = listOf(
        MediaAsset(id = 11L, uri = "content://m/11", type = MediaType.PHOTO, captureDate = 100L, fileName = "a.jpg"),
        MediaAsset(id = 22L, uri = "content://m/22", type = MediaType.VIDEO, captureDate = 200L, fileName = "b.mp4"),
    )

    @Before
    fun setUp() {
        capability.resetScanHandleSupport()
        delegate.summary = summary
        capability.bindDelegate(delegate)
        capability.attachScanHandles(store) { library }
    }

    @After
    fun tearDown() {
        capability.unbindDelegate()
        capability.resetScanHandleSupport()
    }

    private suspend fun execute(): AgentAction.TextReply =
        capability.execute(AgentCommand.GetGallerySummary(includeDetails = false), context, null).getOrThrow() as AgentAction.TextReply

    private fun expectedPlainText(): String = formatGallerySummaryForReply(summary)

    @Test
    fun `summary and unavailable hint append full-library scan handle when library non-empty`() = runTest {
        val reply = execute()
        assertTrue(reply.message.startsWith(expectedPlainText() + "（数据句柄 handle: scan/"))
        val handleId = Regex("handle: scan/([0-9a-f]{12})").find(reply.message)!!.groupValues[1]
        val entries: List<ScanPhotoEntry> = Json.decodeFromString(store.payloadOf(OpenUiContract.DOMAIN_SCAN, handleId)!!)
        assertEquals(listOf(11L, 22L), entries.map { it.id })
        assertEquals(listOf("PHOTO", "VIDEO"), entries.map { it.mediaType })

        delegate.summary = null
        val unavailable = execute()
        assertTrue(unavailable.message.contains(GALLERY_SUMMARY_UNAVAILABLE_HINT))
        assertTrue(unavailable.message.contains("（数据句柄 handle: scan/"))
    }

    @Test
    fun `lookup failure empty library store error and detached store degrade to plain text`() = runTest {
        capability.attachScanHandles(store) { error("allMedia unavailable") }
        assertEquals(expectedPlainText(), execute().message)

        capability.attachScanHandles(store) { emptyList() }
        assertEquals(expectedPlainText(), execute().message)
        assertTrue(dao.rows.isEmpty())

        delegate.summary = null
        assertFalse(execute().message.contains("数据句柄"))
        delegate.summary = summary

        val throwingStore = LocalHandleStore(object : LocalHandleDao {
            override suspend fun upsert(handle: LocalHandleEntity) = error("disk full")
            override suspend fun byId(handleId: String): LocalHandleEntity? = null
            override suspend fun deleteOlderThan(beforeMs: Long): Int = 0
        })
        capability.attachScanHandles(throwingStore) { library }
        assertEquals(expectedPlainText(), execute().message)

        capability.resetScanHandleSupport()
        assertEquals(expectedPlainText(), execute().message)
    }

    private class StubDelegate : ChatGallerySummaryCapability.Delegate {
        var summary: GallerySummary? = null
        override suspend fun onGetGallerySummary(includeDetails: Boolean): GallerySummary? = summary
    }
}
