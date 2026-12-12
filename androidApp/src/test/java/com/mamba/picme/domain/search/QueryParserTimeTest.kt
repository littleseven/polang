package com.mamba.picme.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class QueryParserTimeTest {

    private data class RangeExpectation(
        val query: String,
        val startYear: Int,
        val startMonth: Int,
        val endYear: Int? = null,
        val endMonth: Int? = null,
        val endDay: Int? = null
    )

    @Test
    fun `parseTimeRange resolves absolute and relative year-month expressions`() {
        QueryParser.currentYear = 2025
        QueryParser.currentMonth = 6

        val cases = listOf(
            RangeExpectation("去年3月", 2024, 2, 2024, 2, 31),
            RangeExpectation("今年5月", 2025, 4),
            RangeExpectation("2024年3月", 2024, 2),
            RangeExpectation("去年", 2024, 0, 2024, 11),
            RangeExpectation("上个月", 2025, 4),
            RangeExpectation("五月", 2025, 4, 2025, 4, 31),
            RangeExpectation("去年五月", 2024, 4),
            RangeExpectation("近一年", 2024, 5),
            RangeExpectation("近3个月", 2025, 2),
            RangeExpectation("近三个月", 2025, 2)
        )

        val cal = Calendar.getInstance()
        for (c in cases) {
            val range = QueryParser.parseTimeRange(c.query)
            assertNotNull("query=${c.query}", range)
            cal.timeInMillis = range!!.startMs
            assertEquals("query=${c.query} startYear", c.startYear, cal.get(Calendar.YEAR))
            assertEquals("query=${c.query} startMonth", c.startMonth, cal.get(Calendar.MONTH))
            if (c.endYear != null) {
                cal.timeInMillis = range.endMs
                assertEquals("query=${c.query} endYear", c.endYear, cal.get(Calendar.YEAR))
                assertEquals("query=${c.query} endMonth", c.endMonth, cal.get(Calendar.MONTH))
                if (c.endDay != null) {
                    assertEquals("query=${c.query} endDay", c.endDay, cal.get(Calendar.DAY_OF_MONTH))
                }
            }
        }
    }

    @Test
    fun `parseTimeRange resolves past half year variants and this week`() {
        QueryParser.currentYear = 2025
        QueryParser.currentMonth = 6

        val halfYear = QueryParser.parseTimeRange("近半年")
        assertNotNull(halfYear)
        val cal = Calendar.getInstance()
        cal.timeInMillis = halfYear!!.startMs
        assertEquals(2024, cal.get(Calendar.YEAR))
        assertEquals(11, cal.get(Calendar.MONTH))
        cal.timeInMillis = halfYear.endMs
        assertEquals(2025, cal.get(Calendar.YEAR))
        assertEquals(5, cal.get(Calendar.MONTH))
        assertEquals(23, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(59, cal.get(Calendar.MINUTE))

        assertNotNull(QueryParser.parseTimeRange("最近半年"))
        assertNotNull(QueryParser.parseTimeRange("半年内"))

        val thisWeek = QueryParser.parseTimeRange("本周")
        assertNotNull(thisWeek)
        cal.timeInMillis = thisWeek!!.startMs
        assertEquals(Calendar.MONDAY, cal.get(Calendar.DAY_OF_WEEK))
    }

    @Test
    fun `parseTimeRange resolves summer and cross-year winter seasons`() {
        QueryParser.currentYear = 2026
        QueryParser.currentMonth = 7

        val cases = listOf(
            RangeExpectation("去年夏天", 2025, 5, 2025, 7, 31),
            RangeExpectation("今年夏天", 2026, 5, 2026, 7),
            RangeExpectation("前年夏天", 2024, 5, 2024, 7),
            RangeExpectation("去年冬天", 2025, 11, 2026, 1, 28)
        )
        val cal = Calendar.getInstance()
        for (c in cases) {
            val range = QueryParser.parseTimeRange(c.query)
            assertNotNull("query=${c.query}", range)
            cal.timeInMillis = range!!.startMs
            assertEquals("query=${c.query} startYear", c.startYear, cal.get(Calendar.YEAR))
            assertEquals("query=${c.query} startMonth", c.startMonth, cal.get(Calendar.MONTH))
            cal.timeInMillis = range.endMs
            assertEquals("query=${c.query} endYear", c.endYear, cal.get(Calendar.YEAR))
            assertEquals("query=${c.query} endMonth", c.endMonth, cal.get(Calendar.MONTH))
            if (c.endDay != null) {
                assertEquals("query=${c.query} endDay", c.endDay, cal.get(Calendar.DAY_OF_MONTH))
            }
        }
    }

    @Test
    fun `kinship terms are recognized as people search`() {
        assertTrue(QueryParser.isPeopleSearch("我儿子的照片"))
        assertTrue(QueryParser.isPeopleSearch("女儿和妈妈的合照"))
        assertFalse(QueryParser.isPeopleSearch("海边的日落"))
    }

    @Test
    fun `colloquial softener removal drops verb-xia without corrupting afternoon`() {
        for (query in listOf("找下我儿子的照片", "找一下我儿子的照片", "看下女儿的照片")) {
            assertTrue("query=$query", QueryParser.extractKeywords(query).none { it == "下" })
        }
        assertTrue(QueryParser.extractKeywords("下午的照片").none { it == "午" })
    }
}
