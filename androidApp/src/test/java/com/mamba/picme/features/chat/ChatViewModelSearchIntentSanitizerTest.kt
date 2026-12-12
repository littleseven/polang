package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.agent.core.model.context.SearchIntent
import com.mamba.picme.agent.core.model.context.TimeRange
import com.mamba.picme.domain.model.StructuredFilter
import com.mamba.picme.domain.search.QueryParser
import com.mamba.picme.domain.search.SearchResult
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelSearchIntentSanitizerTest : ChatViewModelTestBase() {

    @Before
    override fun setUp() {
        super.setUp()
        coEvery { mediaSearchEngine.search(filter = any(), limitToIds = any(), enableSemanticSearch = any()) } returns
            SearchResult(emptyList(), "")
        coEvery { mediaSearchEngine.search(query = any(), llmSearch = any(), enableSemanticSearch = any(), limitToIds = any()) } returns
            SearchResult(emptyList(), "")
    }

    @Test
    fun `search and refine strip time-only keywords while preserving non-time keywords`() = runTest {
        val summerRange = TimeRange(startMs = 1_718_198_400_000, endMs = 1_725_145_599_999)
        val marchRange = TimeRange(startMs = 1_709_251_200_000, endMs = 1_717_106_399_999)
        val viewModel = newViewModel()

        val cases = listOf(
            Triple("去年夏天的照片", SearchIntent("去年夏天的照片", timeRange = summerRange, keywords = listOf("夏天")), emptyList()),
            Triple("去年夏天小孩的照片", SearchIntent("去年夏天小孩的照片", timeRange = summerRange, keywords = listOf("夏天", "小孩")), listOf("小孩")),
            Triple("去年3月的照片", SearchIntent("去年3月的照片", timeRange = marchRange, keywords = listOf("3月", "三月", "照片")), listOf("照片")),
            Triple("夏天的回忆", SearchIntent("夏天的回忆", timeRange = null, keywords = listOf("夏天")), emptyList()),
        )
        cases.forEach { (query, intent, expectedKeywords) ->
            viewModel.onSearchMedia(query, intent)
            advanceUntilIdle()
            val filters = mutableListOf<StructuredFilter>()
            coVerify(atLeast = 1) { mediaSearchEngine.search(filter = capture(filters), limitToIds = any(), enableSemanticSearch = any()) }
            assertEquals("query=$query", expectedKeywords, filters.last().keywords)
            if (intent.timeRange != null) {
                assertEquals(intent.timeRange?.startMs, filters.last().timeRange?.startMs)
            } else {
                assertEquals(QueryParser.parseTimeRange(query)?.startMs, filters.last().timeRange?.startMs)
            }
        }

        viewModel.onRefineMediaSearch("只要夏天的", SearchIntent("只要夏天的", timeRange = summerRange, keywords = listOf("夏天")))
        advanceUntilIdle()
        val refineFilters = mutableListOf<StructuredFilter>()
        coVerify(atLeast = 1) { mediaSearchEngine.search(filter = capture(refineFilters), limitToIds = any(), enableSemanticSearch = any()) }
        assertTrue(refineFilters.last().keywords.isEmpty())
    }

    @Test
    fun `search and refine backfill hasFaces only when query or constraint mentions faces`() = runTest {
        val photo = MediaAsset(1L, "content://media/1", MediaType.PHOTO, 0L, "a.jpg", hasFace = true)
        coEvery { mediaSearchEngine.search(filter = any(), limitToIds = any(), enableSemanticSearch = any()) } returns SearchResult(listOf(photo), "")
        val range = TimeRange(startMs = 1_718_198_400_000, endMs = 1_725_145_599_999)
        val viewModel = newViewModel()

        viewModel.onSearchMedia("去年夏天有人脸的照片", SearchIntent("去年夏天有人脸的照片", timeRange = range))
        advanceUntilIdle()
        viewModel.onSearchMedia("去年夏天海边的照片", SearchIntent("去年夏天海边的照片", timeRange = range))
        advanceUntilIdle()
        viewModel.onRefineMediaSearch("只要有人脸的", SearchIntent(query = ""))
        advanceUntilIdle()

        val filters = mutableListOf<StructuredFilter>()
        coVerify(atLeast = 3) { mediaSearchEngine.search(filter = capture(filters), limitToIds = any(), enableSemanticSearch = any()) }
        assertEquals(true, filters[filters.size - 3].hasFaces)
        assertNull(filters[filters.size - 2].hasFaces)
        assertEquals(true, filters.last().hasFaces)
    }

    @Test
    fun `search backfills timeRange from query preserves explicit timeRange and leaves null when absent`() = runTest {
        val viewModel = newViewModel()
        val explicit = TimeRange(startMs = 1_718_198_400_000, endMs = 1_725_145_599_999)

        viewModel.onSearchMedia("去年夏天有人脸的照片", SearchIntent("去年夏天有人脸的照片", hasFaces = true))
        advanceUntilIdle()
        viewModel.onSearchMedia("去年夏天有人脸的照片", SearchIntent("去年夏天有人脸的照片", timeRange = explicit, hasFaces = true))
        advanceUntilIdle()
        viewModel.onSearchMedia("有人脸的照片", SearchIntent("有人脸的照片", hasFaces = true))
        advanceUntilIdle()

        val filters = mutableListOf<StructuredFilter>()
        coVerify(atLeast = 3) { mediaSearchEngine.search(filter = capture(filters), limitToIds = any(), enableSemanticSearch = any()) }

        val backfilled = filters[filters.size - 3]
        val expected = QueryParser.parseTimeRange("去年夏天有人脸的照片")
        assertNotNull(backfilled.timeRange)
        assertEquals(expected?.startMs, backfilled.timeRange?.startMs)
        assertEquals(expected?.endMs, backfilled.timeRange?.endMs)
        assertEquals(true, backfilled.hasFaces)

        val kept = filters[filters.size - 2]
        assertEquals(explicit.startMs, kept.timeRange?.startMs)
        assertEquals(explicit.endMs, kept.timeRange?.endMs)

        assertNull(filters.last().timeRange)
    }
}
