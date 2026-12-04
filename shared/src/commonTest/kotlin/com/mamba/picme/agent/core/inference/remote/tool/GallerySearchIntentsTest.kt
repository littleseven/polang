package com.mamba.picme.agent.core.inference.remote.tool

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GallerySearchIntentsTest {

    private val shanghai = TimeZone.of("Asia/Shanghai")

    @Test
    fun `epoch millis are accepted as before`() {
        val intent = GallerySearchIntents.structuredSearchIntent(
            "旅行", "", "1735660800000", "1767196799000", "", shanghai,
        )
        assertNotNull(intent)
        assertEquals(1735660800000L, intent.timeRange?.startMs)
        assertEquals(1767196799000L, intent.timeRange?.endMs)
    }

    @Test
    fun `iso utc strings from the model are parsed`() {
        val intent = GallerySearchIntents.structuredSearchIntent(
            "旅行", "", "2025-01-01T00:00:00.000Z", "2025-12-31T23:59:59.999Z", "", shanghai,
        )
        assertNotNull(intent)
        assertEquals(1735689600000L, intent.timeRange?.startMs)
        assertEquals(1767225599999L, intent.timeRange?.endMs)
    }

    @Test
    fun `iso strings with numeric offset are parsed`() {
        val intent = GallerySearchIntents.structuredSearchIntent(
            "旅行", "", "2025-01-01T00:00:00+08:00", "2025-01-01T00:00:00-05:00", "", shanghai,
        )
        assertNotNull(intent)
        assertEquals(1735660800000L, intent.timeRange?.startMs)
        assertEquals(1735707600000L, intent.timeRange?.endMs)
    }

    @Test
    fun `date only strings resolve to local day bounds`() {
        val intent = GallerySearchIntents.structuredSearchIntent(
            "旅行", "", "2025-01-01", "2025-12-31", "", shanghai,
        )
        assertNotNull(intent)
        assertEquals(1735660800000L, intent.timeRange?.startMs)
        assertEquals(1767196799999L, intent.timeRange?.endMs)
    }

    @Test
    fun `space separated datetime is parsed`() {
        val intent = GallerySearchIntents.structuredSearchIntent(
            "旅行", "", "2025-01-01 08:00:00", "", "", TimeZone.UTC,
        )
        assertNotNull(intent)
        assertEquals(1735718400000L, intent.timeRange?.startMs)
        assertEquals(Long.MAX_VALUE, intent.timeRange?.endMs)
    }

    @Test
    fun `refine time bounds accept date strings`() {
        val intent = GallerySearchIntents.refineTimeIntent("2025-06-01", "2025-06-30T23:59:59.999+08:00", shanghai)
        assertNotNull(intent)
        assertEquals(1748707200000L, intent.timeRange?.startMs)
        assertEquals(1751299199999L, intent.timeRange?.endMs)
    }

    @Test
    fun `unparseable or impossible dates fall back to keyword search`() {
        assertNull(GallerySearchIntents.structuredSearchIntent("去年旅行", "", "去年", "今年", "", shanghai))
        assertNull(GallerySearchIntents.structuredSearchIntent("旅行", "", "2025-02-30", "", "", shanghai))
        assertNull(GallerySearchIntents.refineTimeIntent("abc", "", shanghai))
    }

    @Test
    fun `person and face constraints still produce a structured intent without time bounds`() {
        val intent = GallerySearchIntents.structuredSearchIntent("", "大宝", "", "", "true", shanghai)
        assertNotNull(intent)
        assertNull(intent.timeRange)
        assertEquals("大宝", intent.personName)
        assertEquals(true, intent.hasFaces)
    }
}
