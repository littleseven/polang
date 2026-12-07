package com.mamba.picme.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QueryParser.parseExactFaceCount]：「双人合照/三人合影」等画面人数约束解析。
 * 人数词必须落在合照/合影/照片语境里才生效（"双人舞""三人行"不是照片检索）。
 */
class QueryParserFaceCountTest {

    @Test
    fun `双人合照 parses to exactly 2 faces`() {
        assertEquals(2, QueryParser.parseExactFaceCount("双人合照"))
    }

    @Test
    fun `aliases for two people all parse`() {
        listOf("两人合影", "二人合照", "2人合照", "2 人的合照", "俩人合影", "两个人的照片").forEach {
            assertEquals(it, 2, QueryParser.parseExactFaceCount(it))
        }
    }

    @Test
    fun `three and four people parse`() {
        assertEquals(3, QueryParser.parseExactFaceCount("三人合影"))
        assertEquals(3, QueryParser.parseExactFaceCount("三个人的照片"))
        assertEquals(4, QueryParser.parseExactFaceCount("4人合照"))
    }

    @Test
    fun `plain group photo query without count stays null`() {
        assertNull(QueryParser.parseExactFaceCount("合照"))
        assertNull(QueryParser.parseExactFaceCount("多人合影"))
        assertNull(QueryParser.parseExactFaceCount("大合照"))
    }

    @Test
    fun `count word outside photo context does not trigger`() {
        assertNull(QueryParser.parseExactFaceCount("双人舞"))
        assertNull(QueryParser.parseExactFaceCount("三人行必有我师"))
        assertNull(QueryParser.parseExactFaceCount("两个人去哪玩"))
    }

    @Test
    fun `empty and blank input stay null`() {
        assertNull(QueryParser.parseExactFaceCount(""))
        assertNull(QueryParser.parseExactFaceCount("  "))
    }

    @Test
    fun `parse carries exactFaceCount into structured filter`() {
        val filter = QueryParser.parse("双人合照")
        assertEquals(2, filter?.exactFaceCount)
        // 人数约束蕴含人脸约束（引擎取交集）
        assertEquals(true, filter?.hasFaces)
    }

    @Test
    fun `parse without count leaves exactFaceCount null`() {
        assertNull(QueryParser.parse("合照")?.exactFaceCount)
        assertNull(QueryParser.parse("去年夏天的照片")?.exactFaceCount)
    }

    @Test
    fun `parse drops the count token from content keywords`() {
        // 人数 token 若留在 keywords 里，与标签/文件名 LIKE 求交恒空（评审实证）
        val filter = QueryParser.parse("双人合照")
        assertEquals(2, filter?.exactFaceCount)
        assertTrue(filter?.keywords?.isEmpty() == true)
    }
}
