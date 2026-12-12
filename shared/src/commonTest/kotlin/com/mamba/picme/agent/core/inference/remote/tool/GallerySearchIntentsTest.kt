package com.mamba.picme.agent.core.inference.remote.tool

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GallerySearchIntentsTest {

    private val shanghai = TimeZone.of("Asia/Shanghai")

    @Test
    fun `time bounds parse epoch millis iso offsets local dates space datetime and reject invalid dates`() {
        data class TimeCase(val from: String, val to: String, val tz: TimeZone, val expectedStart: Long, val expectedEnd: Long)

        listOf(
            TimeCase("1735660800000", "1767196799000", shanghai, 1735660800000L, 1767196799000L),
            TimeCase("2025-01-01T00:00:00.000Z", "2025-12-31T23:59:59.999Z", shanghai, 1735689600000L, 1767225599999L),
            TimeCase("2025-01-01T00:00:00+08:00", "2025-01-01T00:00:00-05:00", shanghai, 1735660800000L, 1735707600000L),
            TimeCase("2025-01-01", "2025-12-31", shanghai, 1735660800000L, 1767196799999L),
            TimeCase("2025-01-01 08:00:00", "", TimeZone.UTC, 1735718400000L, Long.MAX_VALUE),
        ).forEach { c ->
            val intent = GallerySearchIntents.structuredSearchIntent("旅行", "", c.from, c.to, "", c.tz)
            assertNotNull(intent, "from=${c.from}, to=${c.to}")
            assertEquals(c.expectedStart, intent.timeRange?.startMs, "startMs for ${c.from}")
            assertEquals(c.expectedEnd, intent.timeRange?.endMs, "endMs for ${c.to}")
        }

        val refined = GallerySearchIntents.refineTimeIntent("2025-06-01", "2025-06-30T23:59:59.999+08:00", shanghai)
        assertNotNull(refined)
        assertEquals(1748707200000L, refined.timeRange?.startMs)
        assertEquals(1751299199999L, refined.timeRange?.endMs)

        assertNull(GallerySearchIntents.structuredSearchIntent("去年旅行", "", "去年", "今年", "", shanghai))
        assertNull(GallerySearchIntents.structuredSearchIntent("旅行", "", "2025-02-30", "", "", shanghai))
        assertNull(GallerySearchIntents.refineTimeIntent("abc", "", shanghai))
    }

    @Test
    fun `person face and faceCount constraints map to structured intent or fall back on invalid input`() {
        val personAndFace = GallerySearchIntents.structuredSearchIntent("", "大宝", "", "", "true", shanghai)
        assertNotNull(personAndFace)
        assertNull(personAndFace.timeRange)
        assertEquals("大宝", personAndFace.personName)
        assertEquals(true, personAndFace.hasFaces)

        val twoFaces = GallerySearchIntents.structuredSearchIntent("双人合照", "", "", "", "true", shanghai, faceCount = "2")
        assertNotNull(twoFaces)
        assertEquals(2, twoFaces.exactFaceCount)
        assertEquals(true, twoFaces.hasFaces)

        listOf("1" to 1, "3" to 3).forEach { (raw, expected) ->
            val intent = GallerySearchIntents.structuredSearchIntent("合影", "", "", "", "", shanghai, faceCount = raw)
            assertNotNull(intent)
            assertEquals(expected, intent.exactFaceCount)
            assertNull(intent.hasFaces)
        }

        listOf("", "abc").forEach { invalid ->
            assertNull(GallerySearchIntents.structuredSearchIntent("合照", "", "", "", "", shanghai, faceCount = invalid))
        }
    }
}
