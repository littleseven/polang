package com.mamba.picme.features.chat.js

import com.mamba.picme.agent.core.js.JsValue
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.local.entity.TagScanPass
import com.mamba.picme.data.model.MediaEntity
import com.mamba.picme.domain.model.GalleryQueryResult
import com.mamba.picme.domain.tag.scan.ScanSessionState
import com.mamba.picme.domain.tag.scan.TagScanSessionProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryJsTest {

    @Test
    fun `intersect parsing computation and result serialization cover all ops and defaults`() {
        val full = parseIntersectArgs(
            JsValue.Obj(
                linkedMapOf(
                    "idsA" to JsValue.Arr(listOf(JsValue.Num(1.0), JsValue.Num(2.0), JsValue.Num(3.0))),
                    "idsB" to JsValue.Arr(listOf(JsValue.Num(2.0), JsValue.Num(3.0), JsValue.Num(4.0))),
                    "op" to JsValue.Str("intersect"),
                )
            )
        )
        assertEquals(listOf(1L, 2L, 3L), full.idsA)
        assertEquals(listOf(2L, 3L, 4L), full.idsB)
        assertEquals("intersect", full.op)

        assertEquals(
            "intersect",
            parseIntersectArgs(JsValue.Obj(linkedMapOf("idsA" to JsValue.Arr(listOf(JsValue.Num(1.0))), "idsB" to JsValue.Arr(listOf(JsValue.Num(1.0)))))).op,
        )
        val nullReq = parseIntersectArgs(JsValue.Null)
        assertTrue(nullReq.idsA.isEmpty() && nullReq.idsB.isEmpty())

        assertEquals(listOf(2L, 3L), computeIntersect(IntersectRequest(listOf(1L, 2L, 3L), listOf(2L, 3L, 4L), "intersect")))
        assertEquals(listOf(1L, 2L, 3L), computeIntersect(IntersectRequest(listOf(1L, 2L), listOf(2L, 3L), "union")))
        assertEquals(listOf(1L, 3L), computeIntersect(IntersectRequest(listOf(1L, 2L, 3L), listOf(2L), "diff")))
        assertEquals(listOf(2L), computeIntersect(IntersectRequest(listOf(1L, 2L), listOf(2L, 3L), "unknown")))

        val entries = (intersectResult(listOf(1L, 2L)) as JsValue.Obj).entries
        assertEquals(2, (entries["ids"] as JsValue.Arr).items.size)
        assertEquals(1.0, ((entries["ids"] as JsValue.Arr).items[0] as JsValue.Num).value, 0.001)
        assertEquals(2.0, (entries["total"] as JsValue.Num).value, 0.001)
    }

    @Test
    fun `timeline and query filter parsers and result converters handle full and empty inputs`() {
        val timelineObj = (linkedMapOf(1704067200000L to 15, 1706745600000L to 23).toTimelineJsValue() as JsValue.Obj).entries
        assertEquals(2, timelineObj.size)
        assertEquals(15.0, (timelineObj["1704067200000"] as JsValue.Num).value, 0.001)
        assertEquals(23.0, (timelineObj["1706745600000"] as JsValue.Num).value, 0.001)
        assertTrue((emptyMap<Long, Int>().toTimelineJsValue() as JsValue.Obj).entries.isEmpty())

        val (fromMs, toMs, bucketMs) = parseTimelineArgs(
            JsValue.Obj(
                linkedMapOf(
                    "fromMs" to JsValue.Num(1704067200000.0),
                    "toMs" to JsValue.Num(1735689600000.0),
                    "bucketMs" to JsValue.Num(2592000000.0),
                )
            )
        )
        assertEquals(1704067200000L, fromMs)
        assertEquals(1735689600000L, toMs)
        assertEquals(2592000000L, bucketMs)

        val (dFrom, dTo, dBucket) = parseTimelineArgs(JsValue.Null)
        assertEquals(null, dFrom)
        assertEquals(null, dTo)
        assertTrue(dBucket > 0)

        val filter = parseQueryFilter(
            JsValue.Obj(
                linkedMapOf(
                    "label" to JsValue.Str("户外"),
                    "ocr" to JsValue.Str("菜单"),
                    "location" to JsValue.Str("北京"),
                    "fromMs" to JsValue.Num(1704067200000.0),
                    "toMs" to JsValue.Num(1735689600000.0),
                    "hasFace" to JsValue.Bool(true),
                    "limit" to JsValue.Num(50.0),
                )
            )
        )
        assertEquals("户外", filter.label)
        assertEquals("菜单", filter.ocr)
        assertEquals("北京", filter.location)
        assertEquals(1704067200000L, filter.fromMs)
        assertEquals(1735689600000L, filter.toMs)
        assertEquals(true, filter.hasFace)
        assertEquals(50, filter.limit)

        val defaultFilter = parseQueryFilter(JsValue.Null)
        assertEquals(null, defaultFilter.label)
        assertEquals(null, defaultFilter.fromMs)
        assertEquals(200, defaultFilter.limit)

        val queryObj = (GalleryQueryResult(ids = listOf(1L, 2L), total = 2).toResultJsValue() as JsValue.Obj).entries
        assertEquals(listOf(1.0, 2.0), (queryObj["ids"] as JsValue.Arr).items.map { (it as JsValue.Num).value })
        assertEquals(2.0, (queryObj["total"] as JsValue.Num).value, 0.0)
    }

    @Test
    fun `media metadata js conversions enforce privacy whitelist and handle null fields`() {
        val m = MediaEntity(
            id = 12,
            uri = "content://x/12",
            type = MediaType.PHOTO,
            captureDate = 1_000L,
            fileName = "IMG_1.jpg",
            labels = """["猫","户外"]""",
            locationName = "北京",
            city = "北京",
            hasFace = true,
            faceId = "p_3",
            aestheticScore = 7.5f,
            faceQualityScore = 0.82f,
        )
        val obj = (m.toMetaJsValue() as JsValue.Obj).entries
        assertEquals(12.0, (obj["id"] as JsValue.Num).value, 0.0)
        assertEquals("PHOTO", (obj["type"] as JsValue.Str).value)
        assertEquals(listOf("猫", "户外"), (obj["labels"] as JsValue.Arr).items.map { (it as JsValue.Str).value })
        assertEquals("北京", (obj["locationName"] as JsValue.Str).value)
        assertEquals("北京", (obj["city"] as JsValue.Str).value)
        assertEquals(true, (obj["hasFace"] as JsValue.Bool).value)
        assertEquals("p_3", (obj["faceId"] as JsValue.Str).value)
        assertEquals(7.5, (obj["aestheticScore"] as JsValue.Num).value, 0.001)
        assertEquals(0.82, (obj["faceQualityScore"] as JsValue.Num).value, 0.001)
        // 隐私白名单：不含 uri / GPS / ocrText
        assertFalse(obj.containsKey("uri"))
        assertFalse(obj.containsKey("latitude"))
        assertFalse(obj.containsKey("longitude"))
        assertFalse(obj.containsKey("ocrText"))

        val minimal = MediaEntity(id = 1, uri = "u", type = MediaType.PHOTO, captureDate = 1L, fileName = "f")
        val nullObj = (minimal.toMetaJsValue() as JsValue.Obj).entries
        listOf("labels", "locationName", "faceId", "city", "aestheticScore", "faceQualityScore").forEach { key ->
            assertEquals(JsValue.Null, nullObj[key])
        }

        val batch = listOf(m, minimal).toBatchMetaJsValue() as JsValue.Arr
        assertEquals(2, batch.items.size)
        assertEquals("IMG_1.jpg", ((batch.items[0] as JsValue.Obj).entries["fileName"] as JsValue.Str).value)
        assertTrue((emptyList<MediaEntity>().toBatchMetaJsValue() as JsValue.Arr).items.isEmpty())
    }

    @Test
    fun `person js conversion enforces privacy whitelist and outOfVocabTags filters and limits`() {
        val full = PersonEntity(personId = 7, name = "小明", coverMediaId = 42, faceCount = 15).toPersonJsValue().entries
        assertEquals(7.0, (full["personId"] as JsValue.Num).value, 0.0)
        assertEquals("小明", (full["name"] as JsValue.Str).value)
        assertEquals(15.0, (full["faceCount"] as JsValue.Num).value, 0.0)
        assertEquals(42.0, (full["coverMediaId"] as JsValue.Num).value, 0.0)
        assertFalse(full.containsKey("embedding"))

        val minimal = PersonEntity(personId = 3, name = null, coverMediaId = null, faceCount = 2).toPersonJsValue().entries
        assertEquals(JsValue.Null, minimal["name"])
        assertEquals(JsValue.Null, minimal["coverMediaId"])

        val dist = linkedMapOf("户外" to 10, "奇怪的标签" to 7, "猫" to 5, "另一个非标" to 3)
        assertEquals(linkedMapOf("奇怪的标签" to 7, "另一个非标" to 3), outOfVocabTags(dist, listOf("户外", "猫"), limit = 10))
        assertTrue(outOfVocabTags(linkedMapOf("户外" to 10, "猫" to 5), listOf("户外", "猫"), limit = 10).isEmpty())

        val limited = outOfVocabTags((1..20).associate { "非标$it" to it }, emptyList(), limit = 5)
        assertEquals(listOf(20, 19, 18, 17, 16), limited.values.toList())
    }

    @Test
    fun `toScanStatusJsValue maps null running paused and completed sessions`() {
        val nullObj = (null as TagScanSessionProgress?).toScanStatusJsValue().entries
        assertEquals(false, (nullObj["active"] as JsValue.Bool).value)
        assertEquals(JsValue.Null, nullObj["state"])
        assertEquals(2, nullObj.size)

        val running = TagScanSessionProgress(
            sessionId = "s-1",
            state = ScanSessionState.RUNNING,
            currentPass = TagScanPass.IMAGE_TAGGING,
            processed = 10,
            total = 50,
            pending = 39,
            failed = 1,
            estimatedRemainingMs = 30_000L,
        ).toScanStatusJsValue().entries
        assertEquals(true, (running["active"] as JsValue.Bool).value)
        assertEquals("RUNNING", (running["state"] as JsValue.Str).value)
        assertEquals("IMAGE_TAGGING", (running["currentPass"] as JsValue.Str).value)
        assertEquals(10.0, (running["processed"] as JsValue.Num).value, 0.0)
        assertEquals(50.0, (running["total"] as JsValue.Num).value, 0.0)
        assertEquals(39.0, (running["pending"] as JsValue.Num).value, 0.0)
        assertEquals(1.0, (running["failed"] as JsValue.Num).value, 0.0)
        assertEquals(30_000.0, (running["estimatedRemainingMs"] as JsValue.Num).value, 0.0)

        val paused = TagScanSessionProgress(
            sessionId = "s",
            state = ScanSessionState.PAUSED,
        ).toScanStatusJsValue().entries
        assertEquals(true, (paused["active"] as JsValue.Bool).value)

        val completed = TagScanSessionProgress(sessionId = "s", state = ScanSessionState.COMPLETED).toScanStatusJsValue().entries
        assertEquals(false, (completed["active"] as JsValue.Bool).value)
        assertEquals("COMPLETED", (completed["state"] as JsValue.Str).value)
        assertEquals(JsValue.Null, completed["currentPass"])
        assertEquals(JsValue.Null, completed["estimatedRemainingMs"])
    }
}
