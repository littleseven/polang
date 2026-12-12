package com.mamba.picme.agent.core.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.agent.core.model.context.SearchIntent
import com.mamba.picme.agent.core.model.context.TimeRange
import com.mamba.picme.data.IosChatSearchBridge
import com.mamba.picme.data.IosLocalHandleStore
import com.mamba.picme.data.IosMediaItem
import com.mamba.picme.data.IosMediaRepository
import com.mamba.picme.data.IosMediaRepositoryBridge
import com.mamba.picme.data.IosSearchResultItem
import com.mamba.picme.domain.repository.AccessState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class FakeBridge(
    private val items: List<IosMediaItem>,
) : IosMediaRepositoryBridge {
    val favoriteCalls = mutableListOf<Pair<String, Boolean>>()
    var deleted: List<String> = emptyList()
        private set
    var favoriteResult: Boolean = true
    var deleteResult: Boolean = true

    override fun currentAccessState(): AccessState = AccessState.Full
    override fun fetchAllMedia(): List<IosMediaItem> = items
    override fun requestReadWriteAuthorization() = Unit
    override fun addChangeListener(listener: () -> Unit) = Unit
    override fun removeChangeListener() = Unit
    override fun deleteMedia(localIdentifiers: List<String>): Boolean {
        deleted = localIdentifiers
        return deleteResult
    }
    override fun setFavorite(localIdentifier: String, favorite: Boolean): Boolean {
        favoriteCalls += localIdentifier to favorite
        return favoriteResult
    }
}

private val ITEMS = listOf(
    IosMediaItem("L-1", "PHOTO", 1000L, fileName = "cat.jpg"),
    IosMediaItem("L-2", "PHOTO", 2000L, fileName = "dog.png"),
    IosMediaItem("L-3", "VIDEO", 3000L, 8000L, fileName = "IMG_0001.HEIC"),
)

private fun idOf(localIdentifier: String): Long = localIdentifier.hashCode().toLong()

private class FakeSearchBridge(
    var results: List<IosSearchResultItem> = emptyList(),
) : IosChatSearchBridge {
    data class SearchCall(val query: String, val intent: SearchIntent?, val limitToDbIds: List<Long>?)

    val searchCalls = mutableListOf<SearchCall>()

    override fun search(
        query: String,
        intent: SearchIntent?,
        limitToDbIds: List<Long>?,
        completion: (List<IosSearchResultItem>) -> Unit,
    ) {
        searchCalls += SearchCall(query, intent, limitToDbIds)
        completion(results)
    }
}

private fun searchItem(
    dbId: Long,
    localIdentifier: String,
    mediaType: String = "PHOTO",
    fileName: String = "IMG_$dbId.jpg",
    hasFace: Boolean = false,
    labels: String? = null,
    ocrText: String? = null,
    locationName: String? = null,
) = IosSearchResultItem(
    dbId = dbId,
    localIdentifier = localIdentifier,
    mediaType = mediaType,
    captureDateMs = dbId * 1000,
    durationMs = null,
    fileName = fileName,
    hasFace = hasFace,
    labels = labels,
    ocrText = ocrText,
    locationName = locationName,
    city = null,
)

class IosChatGalleryCapabilityTest {

    private val context = AgentContext(scene = AgentScene.CHAT)

    private fun newCapability(bridge: FakeBridge = FakeBridge(ITEMS)) =
        IosChatGalleryCapability(IosMediaRepository(bridge), bridge) to bridge

    @Test
    fun summaryCountsMediaAndRegistersFullHandleWhenStoreInjected() = runTest {
        val bridge = FakeBridge(ITEMS)
        val store = IosLocalHandleStore()
        val cap = IosChatGalleryCapability(IosMediaRepository(bridge), bridge, handleStore = store)

        val message = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.GetGallerySummary(), context, null).getOrThrow()).message
        assertTrue(message.contains("3 个媒体") && message.contains("2 张照片") && message.contains("1 个视频"), message)
        val handle = assertNotNull(Regex("handle: scan/([0-9a-f]{12})").find(message)?.groupValues?.get(1), message)
        val payload = store.payloadOf("scan", handle)
        assertTrue(payload?.contains("\"id\":${idOf("L-1")}") == true && payload.contains("\"id\":${idOf("L-3")}"))
    }

    @Test
    fun fallbackSearchAndRefineHandleFileNameTimeRangeAndEmptyResults() = runTest {
        val (cap, _) = newCapability()

        assertEquals(
            "找到 1 张「CAT」的照片，媒体 id：${idOf("L-1")}",
            assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.SearchMedia(query = "CAT"), context, null).getOrThrow()).message,
        )
        assertEquals(
            "找到 0 张「zzz」的照片",
            assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.SearchMedia(query = "zzz"), context, null).getOrThrow()).message,
        )
        assertEquals(
            "找到 1 张「」的照片，媒体 id：${idOf("L-2")}",
            assertIs<AgentAction.TextReply>(
                cap.execute(AgentCommand.SearchMedia(query = "", intent = SearchIntent(query = "", timeRange = TimeRange(1500L, 2500L))), context, null).getOrThrow(),
            ).message,
        )

        // 无上一轮时 refine 退化为全局
        val (freshCap, _) = newCapability()
        assertEquals(
            "找到 1 张「dog」的照片，媒体 id：${idOf("L-2")}",
            assertIs<AgentAction.TextReply>(freshCap.execute(AgentCommand.RefineMediaSearch(constraint = "dog"), context, null).getOrThrow()).message,
        )

        // 种子后 refine 窄化，空命中保留上一轮集合
        freshCap.execute(AgentCommand.SearchMedia(query = ""), context, null).getOrThrow()
        assertEquals(
            "在上一轮结果内找到 0 张「不存在」的照片",
            assertIs<AgentAction.TextReply>(freshCap.execute(AgentCommand.RefineMediaSearch(constraint = "不存在"), context, null).getOrThrow()).message,
        )
        assertEquals(
            "在上一轮结果内找到 1 张「cat」的照片，媒体 id：${idOf("L-1")}",
            assertIs<AgentAction.TextReply>(freshCap.execute(AgentCommand.RefineMediaSearch(constraint = "cat"), context, null).getOrThrow()).message,
        )
    }

    @Test
    fun writeUiAndErrorCommandsDispatchOrReturnExpectedErrors() = runTest {
        val (cap, bridge) = newCapability()
        assertEquals(
            listOf("get_gallery_summary", "search_media", "refine_media_search", "view_media", "select_media", "favorite_media", "delete_media", "share_media"),
            cap.supportedCommands(),
        )

        // favorite 命中与未命中
        assertEquals("已收藏", assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.FavoriteMedia(mediaId = idOf("L-1").toString(), favorite = true), context, null).getOrThrow()).message)
        assertEquals(listOf("L-1" to true), bridge.favoriteCalls)
        assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.FavoriteMedia(mediaId = "999999", favorite = true), context, null).getOrThrow())
        assertEquals(1, bridge.favoriteCalls.size)

        // delete 清 lastSearchAssets
        cap.execute(AgentCommand.SearchMedia(query = ""), context, null).getOrThrow()
        val delReply = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.DeleteMedia(mediaIds = listOf(idOf("L-1").toString())), context, null).getOrThrow())
        assertTrue(delReply.message.contains("1 个媒体"))
        assertEquals(listOf("L-1"), bridge.deleted)
        assertEquals(
            "找到 1 张「dog」的照片，媒体 id：${idOf("L-2")}",
            assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.RefineMediaSearch(constraint = "dog"), context, null).getOrThrow()).message,
        )

        // UI 直通命令
        val view = AgentCommand.ViewMedia(mediaId = idOf("L-1").toString())
        val select = AgentCommand.SelectMedia(mediaId = idOf("L-2").toString(), selected = true)
        val share = AgentCommand.ShareMedia(mediaIds = listOf(idOf("L-3").toString()))
        assertEquals(view, assertIs<AgentAction.Success>(cap.execute(view, context, null).getOrThrow()).command)
        assertEquals(select, assertIs<AgentAction.Success>(cap.execute(select, context, null).getOrThrow()).command)
        assertEquals(share, assertIs<AgentAction.Success>(cap.execute(share, context, null).getOrThrow()).command)

        // 参数错误与不支持命令
        assertEquals(AgentErrorCode.INVALID_PARAMS, assertIs<AgentAction.Error>(cap.execute(AgentCommand.DeleteMedia(), context, null).getOrThrow()).errorCode)
        assertEquals(AgentErrorCode.INVALID_PARAMS, assertIs<AgentAction.Error>(cap.execute(AgentCommand.ViewMedia(), context, null).getOrThrow()).errorCode)
        assertEquals(AgentErrorCode.METHOD_NOT_FOUND, assertIs<AgentAction.Error>(cap.execute(AgentCommand.StartTagScan(action = "query"), context, null).getOrThrow()).errorCode)
    }
}

class IosChatGalleryCapabilityEngineTest {

    private val context = AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1")

    private fun newCapability(search: FakeSearchBridge, handleStore: IosLocalHandleStore? = null): IosChatGalleryCapability {
        val mediaBridge = FakeBridge(emptyList())
        return IosChatGalleryCapability(IosMediaRepository(mediaBridge), mediaBridge, search, handleStore = handleStore)
    }

    private val twoPhotos = listOf(
        searchItem(101L, "S-1", fileName = "beach.jpg", labels = """{"tags":["海边","沙滩"]}"""),
        searchItem(102L, "S-2", fileName = "night.jpg", hasFace = true, labels = """{"tags":["夜景"]}"""),
    )

    @Test
    fun engineSearchFiltersPhotosCapsIdsAndRegistersHandles() = runTest {
        val search = FakeSearchBridge(twoPhotos + searchItem(103L, "S-3", mediaType = "VIDEO"))
        val store = IosLocalHandleStore()
        val cap = newCapability(search, handleStore = store)

        val reply = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.SearchMedia(query = "海边"), context, null).getOrThrow()).message
        assertTrue(reply.startsWith("找到 2 张「海边」的照片，媒体 id：${idOf("S-1")},${idOf("S-2")}"), reply)
        assertEquals(FakeSearchBridge.SearchCall("海边", null, null), search.searchCalls.single())
        val handle = assertNotNull(Regex("handle: scan/([0-9a-f]{12})").find(reply)?.groupValues?.get(1), reply)
        assertTrue(store.payloadOf("scan", handle)?.contains(idOf("S-2").toString()) == true)

        val many = (1L..30L).map { searchItem(it, "S-$it") }
        val manyReply = assertIs<AgentAction.TextReply>(
            newCapability(FakeSearchBridge(many)).execute(AgentCommand.SearchMedia(query = "全部"), context, null).getOrThrow(),
        ).message
        val expectedIds = (1L..24L).joinToString(",") { idOf("S-$it").toString() }
        assertEquals("找到 30 张「全部」的照片，前 24 个媒体 id：$expectedIds（共 30 个，更多 id 用 run_gallery_script 的 gallery.query 获取）", manyReply)
    }

    @Test
    fun engineRefineNarrowsKeepsPriorOnEmptyRegistersHandleAndGuardsWithoutPrior() = runTest {
        // 无基数护栏
        val emptySearch = FakeSearchBridge(twoPhotos)
        val guardErr = assertIs<AgentAction.Error>(
            newCapability(emptySearch).execute(AgentCommand.RefineMediaSearch(constraint = "海边"), context, null).getOrThrow(),
        )
        assertEquals(AgentErrorCode.INVALID_PARAMS, guardErr.errorCode)
        assertTrue(guardErr.message.contains("没有上一轮搜索结果可细化") && emptySearch.searchCalls.isEmpty())

        // 有基数：intent 交集 + 空命中保留基数 + 字符串清洗 + 句柄注册
        val search = FakeSearchBridge(twoPhotos)
        val store = IosLocalHandleStore()
        val cap = newCapability(search, handleStore = store)
        cap.execute(AgentCommand.SearchMedia(query = "照片"), context, null).getOrThrow()

        search.results = emptyList()
        assertEquals(
            "在上一轮结果内找到 0 张「不存在」的照片",
            assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.RefineMediaSearch(constraint = "不存在"), context, null).getOrThrow()).message,
        )

        search.results = twoPhotos
        val cleanReply = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.RefineMediaSearch(constraint = "只要夜景"), context, null).getOrThrow()).message
        assertTrue(cleanReply.startsWith("在上一轮结果内找到 1 张「只要夜景」的照片，媒体 id：${idOf("S-2")}"), cleanReply)
        assertEquals("夜景", search.searchCalls.last().query)
        assertEquals(listOf(101L, 102L), search.searchCalls.last().limitToDbIds)
        val refineHandle = assertNotNull(Regex("handle: scan/([0-9a-f]{12})").find(cleanReply)?.groupValues?.get(1), cleanReply)
        val payload = store.payloadOf("scan", refineHandle)
        assertTrue(payload?.contains(idOf("S-2").toString()) == true && payload.contains(idOf("S-1").toString()) != true)

        val intent = SearchIntent(query = "", timeRange = TimeRange(0L, 9999L))
        search.results = listOf(twoPhotos[1])
        val intentReply = assertIs<AgentAction.TextReply>(
            cap.execute(AgentCommand.RefineMediaSearch(constraint = "4月", intent = intent), context, null).getOrThrow(),
        ).message
        assertTrue(intentReply.startsWith("在上一轮结果内找到 1 张「4月」的照片，媒体 id：${idOf("S-2")}"), intentReply)
        assertEquals(FakeSearchBridge.SearchCall("4月", intent, listOf(102L)), search.searchCalls.last())
    }
}
