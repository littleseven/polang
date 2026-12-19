package com.mamba.picme.domain.swipe

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeQueueBuilderTest {

    private val now = 1_800_000_000_000L

    @Suppress("LongParameterList")
    private fun item(
        uri: String,
        isVideo: Boolean = false,
        captureDate: Long = now,
        relativePath: String? = "DCIM/Camera/",
        blurScore: Float? = null,
        faceQualityScore: Float? = null,
        hasFace: Boolean = false,
        isFavorite: Boolean = false,
        exactDupGroupSize: Int = 0,
    ) = OrganizeItem(
        uri = uri, isVideo = isVideo, captureDate = captureDate, sizeBytes = 1_000_000,
        relativePath = relativePath, ocrText = null, pixelArea = 12_000_000, labels = null,
        hasFace = hasFace, aestheticScore = null, faceQualityScore = faceQualityScore,
        blurScore = blurScore, isFavorite = isFavorite, exactDupGroupSize = exactDupGroupSize,
    )

    @Test
    fun `build orders buckets, sorts newest first within bucket, and falls back protected or dup items to RECENT`() {
        val queue = SwipeQueueBuilder.build(
            listOf(
                item("recent-old", captureDate = now - 3_000),
                item("recent-new", captureDate = now - 1_000),
                item("portrait", hasFace = true, faceQualityScore = 0.1f),
                item("blur", blurScore = 10.0f),
                item("shot-and-blur", relativePath = "Pictures/Screenshots/", blurScore = 10.0f),
                item("favBlur", blurScore = 10.0f, isFavorite = true),
                item("dup", exactDupGroupSize = 2),
            ),
            now = now,
        )
        assertEquals(
            listOf("shot-and-blur", "blur", "portrait", "favBlur", "dup", "recent-new", "recent-old"),
            queue.map { it.uri },
        )
        assertEquals(SwipeReason.SCREENSHOT, queue[0].reason)
        assertEquals(SwipeReason.LOW_QUALITY_PORTRAIT, queue[2].reason)
        assertEquals(SwipeReason.RECENT, queue[3].reason)
        assertEquals(SwipeReason.RECENT, queue[4].reason)
    }

    @Test
    fun `build excludes videos, deduplicates repeated uris, and filters by captureRange`() {
        val noVideos = SwipeQueueBuilder.build(
            listOf(item("v", isVideo = true, relativePath = "Pictures/Screenshots/")),
            now = now,
        )
        assertEquals(0, noVideos.size)

        val deduped = SwipeQueueBuilder.build(
            listOf(
                item("dup", captureDate = now - 1_000),
                item("dup", captureDate = now - 2_000),
                item("other", captureDate = now - 3_000),
            ),
            now = now,
        )
        assertEquals(listOf("dup", "other"), deduped.map { it.uri })
        assertEquals(now - 2_000, deduped.first().captureDate)

        val ranged = SwipeQueueBuilder.build(
            items = listOf(item(uri = "in", captureDate = 1_000L), item(uri = "out", captureDate = 10_000L)),
            now = 20_000L,
            captureRange = 500L to 5_000L,
        )
        assertEquals(listOf("in"), ranged.map { it.uri })
    }

    @Test
    fun `source filter includes only requested app photos`() {
        val queue = SwipeQueueBuilder.build(
            items = listOf(
                item("wechat", relativePath = "Pictures/WeChat"),
                item("whatsapp", relativePath = "WhatsApp/Media/WhatsApp Images"),
                item("video", relativePath = "Pictures/WeChat", isVideo = true),
            ),
            now = now,
            source = AppSource.WECHAT,
        )
        assertEquals(listOf("wechat"), queue.map { it.uri })
    }
}
