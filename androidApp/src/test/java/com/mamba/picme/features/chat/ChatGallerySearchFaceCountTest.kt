package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.model.context.SearchIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatGallerySearchFaceCountTest {

    @Test
    fun `face count backstop fills exactFaceCount respects upstream and forwards to StructuredFilter`() {
        val two = ChatGallerySearch.withStringParseBackstop(SearchIntent(query = "双人合照", hasFaces = true), rawText = "双人合照")
        assertEquals(2, two.exactFaceCount)
        assertEquals(true, two.hasFaces)

        assertEquals(3, ChatGallerySearch.withStringParseBackstop(SearchIntent(query = "三人合影", hasFaces = true), rawText = "三人合影").exactFaceCount)
        assertEquals(3, ChatGallerySearch.withStringParseBackstop(SearchIntent(query = "双人合照", exactFaceCount = 3), rawText = "双人合照").exactFaceCount)

        val plain = ChatGallerySearch.withStringParseBackstop(SearchIntent(query = "合照"), rawText = "合照")
        assertNull(plain.exactFaceCount)
        assertEquals(true, plain.hasFaces)

        val filter = ChatGallerySearch.structuredFilterOf(SearchIntent(query = "双人合照", hasFaces = true), rawText = "双人合照")
        assertEquals(2, filter.exactFaceCount)
        assertEquals(true, filter.hasFaces)
    }
}
