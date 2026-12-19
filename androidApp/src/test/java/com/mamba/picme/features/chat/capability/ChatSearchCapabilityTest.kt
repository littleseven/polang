package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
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

class ChatSearchCapabilityTest {

    private val context = AgentContext(scene = AgentScene.CHAT)
    private val capability = ChatSearchCapability.getInstance()
    private val dao = FakeLocalHandleDao()
    private val store = LocalHandleStore(dao)
    private val delegate = StubDelegate()

    private val library = listOf(asset(11), asset(22, MediaType.VIDEO), asset(33, MediaType.VIDEO), asset(44))

    @Before
    fun setUp() {
        capability.resetScanHandleSupport()
        capability.bindDelegate(delegate)
        capability.attachScanHandles(store) { ids ->
            val byId = library.associateBy { it.id }
            ids.mapNotNull { byId[it] }
        }
    }

    @After
    fun tearDown() {
        capability.unbindDelegate()
        capability.resetScanHandleSupport()
    }

    private fun asset(id: Long, type: MediaType = MediaType.PHOTO) =
        MediaAsset(id = id, uri = "content://m/$id", type = type, captureDate = id * 100, fileName = "f$id.jpg")

    private suspend fun search(outcome: SearchOutcome, mediaType: String? = null): AgentAction =
        capability.execute(AgentCommand.SearchMedia(query = outcome.query, intent = null, mediaType = mediaType ?: "photo"), context, null).getOrThrow()

    private suspend fun refine(outcome: SearchOutcome): AgentAction =
        capability.execute(AgentCommand.RefineMediaSearch(constraint = outcome.query, intent = null), context, null).getOrThrow()

    private fun handleIdOf(message: String): String =
        Regex("handle: scan/([0-9a-f]{12})").find(message)!!.groupValues[1]

    private suspend fun entriesOf(message: String): List<ScanPhotoEntry> =
        Json.decodeFromString(store.payloadOf(OpenUiContract.DOMAIN_SCAN, handleIdOf(message))!!)

    @Test
    fun `search hit appends scan handle omits uri and filters by mediaType`() = runTest {
        delegate.searchOutcome = SearchOutcome("海边", listOf(11L, 44L), 2, isRefinement = false)
        val reply = search(delegate.searchOutcome) as AgentAction.TextReply
        val handleId = handleIdOf(reply.message)
        assertEquals("找到 2 张「海边」的照片，媒体 id：11,44（数据句柄 handle: scan/$handleId）", reply.message)
        assertFalse("D2 结构保证：payload 不得含 uri", dao.rows.getValue(handleId).payloadJson.contains("\"uri\""))
        val entries = entriesOf(reply.message)
        assertEquals(listOf(11L, 44L), entries.map { it.id })
        assertEquals(listOf(1100L, 4400L), entries.map { it.captureDate })

        delegate.searchOutcome = SearchOutcome("旅行", listOf(11L, 22L, 33L), 3, isRefinement = false)
        assertEquals(listOf(22L, 33L), entriesOf((search(delegate.searchOutcome, mediaType = "video") as AgentAction.TextReply).message).map { it.id })
        assertEquals(listOf(11L), entriesOf((search(delegate.searchOutcome, mediaType = "photo") as AgentAction.TextReply).message).map { it.id })
        assertEquals(
            listOf("PHOTO", "VIDEO", "VIDEO"),
            entriesOf(
                (search(delegate.searchOutcome, mediaType = "all") as AgentAction.TextReply).message
            ).map { entry -> entry.mediaType },
        )
    }

    @Test
    fun `refine inherits producing search mediaType and appends handle suffix`() = runTest {
        delegate.searchOutcome = SearchOutcome("旅行", listOf(22L, 33L), 2, isRefinement = false)
        search(delegate.searchOutcome, mediaType = "video")
        delegate.refineOutcome = SearchOutcome("夜景", listOf(11L, 22L, 33L), 3, isRefinement = true)
        assertEquals(listOf(22L, 33L), entriesOf((refine(delegate.refineOutcome) as AgentAction.TextReply).message).map { it.id })

        delegate.searchOutcome = SearchOutcome("海边", listOf(11L), 1, isRefinement = false)
        search(delegate.searchOutcome)
        delegate.refineOutcome = SearchOutcome("夜景", listOf(11L, 22L, 44L), 3, isRefinement = true)
        val photoRefine = refine(delegate.refineOutcome) as AgentAction.TextReply
        assertTrue(photoRefine.message.startsWith("在上一轮结果内找到 3 张「夜景」的照片，媒体 id：11,22,44（数据句柄 handle: scan/"))
        assertEquals(listOf(11L, 44L), entriesOf(photoRefine.message).map { it.id })
    }

    @Test
    fun `zero hit error store failure and detached store degrade cleanly without handle`() = runTest {
        delegate.searchOutcome = SearchOutcome("zzz", emptyList(), 0, isRefinement = false)
        assertEquals("找到 0 张「zzz」的照片", (search(delegate.searchOutcome) as AgentAction.TextReply).message)
        assertTrue(dao.rows.isEmpty())

        delegate.refineOutcome = SearchOutcome("夜景", emptyList(), 0, isRefinement = true, errorMessage = "没有上一轮搜索结果可细化")
        assertTrue(refine(delegate.refineOutcome) is AgentAction.Error)
        assertTrue(dao.rows.isEmpty())

        val failingDao = object : LocalHandleDao {
            override suspend fun upsert(handle: LocalHandleEntity) = error("disk full")
            override suspend fun byId(handleId: String): LocalHandleEntity? = null
            override suspend fun deleteOlderThan(beforeMs: Long): Int = 0
        }
        capability.attachScanHandles(LocalHandleStore(failingDao)) { ids -> library.filter { it.id in ids.toSet() } }
        delegate.searchOutcome = SearchOutcome("海边", listOf(11L, 44L), 2, isRefinement = false)
        assertEquals("找到 2 张「海边」的照片，媒体 id：11,44", (search(delegate.searchOutcome) as AgentAction.TextReply).message)

        capability.resetScanHandleSupport()
        assertEquals("找到 2 张「海边」的照片，媒体 id：11,44", (search(delegate.searchOutcome) as AgentAction.TextReply).message)
    }

    private class StubDelegate : ChatSearchCapability.Delegate {
        var searchOutcome = SearchOutcome("海边", emptyList(), 0, isRefinement = false)
        var refineOutcome = SearchOutcome("夜景", emptyList(), 0, isRefinement = true)
        override suspend fun onSearchMedia(
            query: String,
            intent: com.mamba.picme.agent.core.model.context.SearchIntent?,
        ): SearchOutcome = searchOutcome
        override suspend fun onRefineMediaSearch(
            constraint: String,
            intent: com.mamba.picme.agent.core.model.context.SearchIntent?,
        ): SearchOutcome = refineOutcome
    }
}
