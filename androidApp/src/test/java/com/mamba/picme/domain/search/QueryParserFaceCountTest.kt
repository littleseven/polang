package com.mamba.picme.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QueryParser.parseExactFaceCount]：「双人合照/三人合影」等画面人数约束解析。
 */
class QueryParserFaceCountTest {

    @Test
    fun `parseExactFaceCount parses photo-context counts and ignores non-photo or blank inputs`() {
        val matched = listOf(
            "双人合照" to 2,
            "两人合影" to 2,
            "二人合照" to 2,
            "2人合照" to 2,
            "2 人的合照" to 2,
            "俩人合影" to 2,
            "两个人的照片" to 2,
            "三人合影" to 3,
            "三个人的照片" to 3,
            "4人合照" to 4,
        )
        for ((query, expected) in matched) {
            assertEquals("query=$query", expected, QueryParser.parseExactFaceCount(query))
        }

        val unmatched = listOf("合照", "多人合影", "大合照", "双人舞", "三人行必有我师", "两个人去哪玩", "", "  ")
        for (query in unmatched) {
            assertNull("query='$query'", QueryParser.parseExactFaceCount(query))
        }
    }

    @Test
    fun `parse propagates exactFaceCount and hasFaces while stripping count token from keywords`() {
        val filter = QueryParser.parse("双人合照")
        assertEquals(2, filter?.exactFaceCount)
        assertEquals(true, filter?.hasFaces)
        assertTrue(filter?.keywords?.isEmpty() == true)

        assertNull(QueryParser.parse("合照")?.exactFaceCount)
        assertNull(QueryParser.parse("去年夏天的照片")?.exactFaceCount)
    }
}
