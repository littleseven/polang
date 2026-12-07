package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.model.context.SearchIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [ChatGallerySearch] 的画面人数约束：规则兜底 + 透传。
 * 真机事故：路由/工具只填 hasFace=true 时「双人合照」泛化为全部含人脸照片（110 张），
 * 人数约束必须由规则兜底补回并透传到 StructuredFilter。
 */
class ChatGallerySearchFaceCountTest {

    @Test
    fun `backstop fills exactFaceCount from raw text when intent lacks it`() {
        val result = ChatGallerySearch.withStringParseBackstop(
            SearchIntent(query = "双人合照", hasFaces = true),
            rawText = "双人合照",
        )
        assertEquals(2, result.exactFaceCount)
        assertEquals(true, result.hasFaces)
    }

    @Test
    fun `backstop fills exactFaceCount even when hasFace was the only slot filled`() {
        val result = ChatGallerySearch.withStringParseBackstop(
            SearchIntent(query = "三人合影", hasFaces = true),
            rawText = "三人合影",
        )
        assertEquals(3, result.exactFaceCount)
    }

    @Test
    fun `backstop respects upstream exactFaceCount`() {
        val result = ChatGallerySearch.withStringParseBackstop(
            SearchIntent(query = "双人合照", exactFaceCount = 3),
            rawText = "双人合照",
        )
        assertEquals(3, result.exactFaceCount)
    }

    @Test
    fun `plain group photo query keeps exactFaceCount null`() {
        val result = ChatGallerySearch.withStringParseBackstop(
            SearchIntent(query = "合照"),
            rawText = "合照",
        )
        assertNull(result.exactFaceCount)
        assertEquals(true, result.hasFaces)
    }

    @Test
    fun `structuredFilterOf carries exactFaceCount into StructuredFilter`() {
        val filter = ChatGallerySearch.structuredFilterOf(
            SearchIntent(query = "双人合照", hasFaces = true),
            rawText = "双人合照",
        )
        assertEquals(2, filter.exactFaceCount)
        assertEquals(true, filter.hasFaces)
    }
}
