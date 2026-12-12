package com.mamba.picme.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class QuerySegmenterTest {

    @Test
    fun `segment classifies time, location, person, scene, ocr, object, activity, and unknown`() {
        val cases = listOf(
            "去年3月在室内小孩的照片" to listOf(
                Segment(SegmentType.TIME, "去年3月"),
                Segment(SegmentType.LOCATION, "室内"),
                Segment(SegmentType.PERSON, "小孩"),
                Segment(SegmentType.UNKNOWN, "照片")
            ),
            "五月的照片" to listOf(
                Segment(SegmentType.TIME, "五月"),
                Segment(SegmentType.UNKNOWN, "照片")
            ),
            "去年五月" to listOf(Segment(SegmentType.TIME, "去年五月")),
            "北京公园里的小孩" to listOf(
                Segment(SegmentType.LOCATION, "北京"),
                Segment(SegmentType.LOCATION, "公园"),
                Segment(SegmentType.PERSON, "小孩")
            ),
            "猫的照片" to listOf(
                Segment(SegmentType.OBJECT, "猫"),
                Segment(SegmentType.UNKNOWN, "照片")
            ),
            "海边日落" to listOf(
                Segment(SegmentType.SCENE, "海边"),
                Segment(SegmentType.SCENE, "日落")
            ),
            "上周发票截图" to listOf(
                Segment(SegmentType.TIME, "上周"),
                Segment(SegmentType.OCR, "发票"),
                Segment(SegmentType.OCR, "截图")
            ),
            "聚餐时拍的食物" to listOf(
                Segment(SegmentType.ACTIVITY, "聚餐"),
                Segment(SegmentType.UNKNOWN, "时"),
                Segment(SegmentType.OBJECT, "食物")
            ),
            "自定义地点" to listOf(Segment(SegmentType.UNKNOWN, "自定义地点")),
            "近半年小孩的照片" to listOf(
                Segment(SegmentType.TIME, "近半年"),
                Segment(SegmentType.PERSON, "小孩"),
                Segment(SegmentType.UNKNOWN, "照片")
            ),
            "最近半年" to listOf(Segment(SegmentType.TIME, "最近半年")),
            "半年内" to listOf(Segment(SegmentType.TIME, "半年内")),
            "去年夏天的照片" to listOf(
                Segment(SegmentType.TIME, "去年夏天"),
                Segment(SegmentType.UNKNOWN, "照片")
            ),
            "去年夏天儿子的照片" to listOf(
                Segment(SegmentType.TIME, "去年夏天"),
                Segment(SegmentType.PERSON, "儿子"),
                Segment(SegmentType.UNKNOWN, "照片")
            )
        )
        for ((query, expected) in cases) {
            assertEquals("query=$query", expected, QuerySegmenter.segment(query).segments)
        }
    }

    @Test
    fun `segment returns empty for blank or stop-word-only queries`() {
        for (input in listOf("", "   ", "的照片")) {
            val result = QuerySegmenter.segment(input)
            assertTrue("input='$input' should be empty", result.isEmpty)
        }
    }

    @Test
    fun `hasNarrowingExplicit distinguishes pure person queries from narrowed compound queries`() {
        val purePerson = QuerySegmenter.segment("小孩")
        assertTrue("人物词应被识别为 explicit 段", purePerson.hasExplicit)
        assertFalse("纯人物查询不应有收窄型 explicit 约束", purePerson.hasNarrowingExplicit)

        val narrowedQueries = listOf(
            "去年3月在室内小孩的照片",
            "北京公园里的小孩",
            "近半年小孩的照片",
            "去年夏天的照片"
        )
        for (query in narrowedQueries) {
            assertTrue("query=$query should narrow", QuerySegmenter.segment(query).hasNarrowingExplicit)
        }
    }

    @Test
    fun `toFilters converts explicit time, location, person, and content keywords`() {
        val segmented = SegmentedQuery(
            original = "去年3月在室内小孩",
            segments = listOf(
                Segment(SegmentType.TIME, "去年3月"),
                Segment(SegmentType.LOCATION, "室内"),
                Segment(SegmentType.PERSON, "小孩")
            )
        )
        val (explicit, content) = QuerySegmenter.toFilters(segmented)
        assertNotNull(explicit.timeRange)
        assertEquals(listOf("室内"), explicit.locationKeywords)
        assertEquals(true, explicit.hasFaces)
        assertEquals(listOf("小孩"), explicit.personKeywords)
        assertEquals(listOf("小孩"), content.keywords)

        val (noPersonExplicit, _) = QuerySegmenter.toFilters(QuerySegmenter.segment("猫的照片"))
        assertNull(noPersonExplicit.hasFaces)

        val (halfYearExplicit, halfYearContent) = QuerySegmenter.toFilters(QuerySegmenter.segment("近半年小孩的照片"))
        assertNotNull(halfYearExplicit.timeRange)
        assertEquals(true, halfYearExplicit.hasFaces)
        assertEquals(listOf("小孩"), halfYearContent.keywords)

        QueryParser.currentYear = 2026
        QueryParser.currentMonth = 7
        val (summerExplicit, summerContent) = QuerySegmenter.toFilters(QuerySegmenter.segment("去年夏天的照片"))
        assertNotNull(summerExplicit.timeRange)
        val cal = Calendar.getInstance().apply { timeInMillis = summerExplicit.timeRange!!.startMs }
        assertEquals(2025, cal.get(Calendar.YEAR))
        assertEquals(5, cal.get(Calendar.MONTH)) // June
        assertEquals(emptyList<String>(), summerContent.keywords)
    }
}
