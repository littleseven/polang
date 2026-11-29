package com.mamba.picme.domain.swipe

import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class SwipeMonthsTest {

    private fun msOf(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            clear(); set(year, month - 1, day)
        }.timeInMillis

    /** [uri] 为短名，拼成真实 content uri（封面断言用）。 */
    private fun item(
        uri: String,
        captureDate: Long,
        isVideo: Boolean = false,
        relativePath: String? = null,
    ) = OrganizeItem(
        uri = "content://media/external/$uri",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = 1_000_000L,
        relativePath = relativePath,
        ocrText = null,
        pixelArea = null,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
    )

    @Test
    fun `availableMonths groups by local month, photos only, newest first`() {
        val items = listOf(
            item("a", msOf(2026, 11, 3)),
            item("b", msOf(2026, 11, 18)),
            item("c", msOf(2026, 9, 1)),
            item("d", msOf(2025, 12, 31)),
            item("v", msOf(2026, 11, 5), isVideo = true), // 视频不计
        )
        val months = SwipeMonths.availableMonths(items)
        assertEquals(
            listOf(
                SwipeMonth(2026, 11, 2, coverUri = "content://media/external/b"),
                SwipeMonth(2026, 9, 1, coverUri = "content://media/external/c"),
                SwipeMonth(2025, 12, 1, coverUri = "content://media/external/d"),
            ),
            months,
        )
    }

    @Test
    fun `rangeOf december rolls into january of next year`() {
        val (start, end) = SwipeMonths.rangeOf(2025, 12)
        assertEquals(msOf(2025, 12, 1), start)
        assertEquals(msOf(2026, 1, 1), end)
    }

    @Test
    fun `rangeContaining returns the month of the given instant`() {
        val (start, end) = SwipeMonths.rangeContaining(msOf(2026, 11, 19))
        assertEquals(msOf(2026, 11, 1), start)
        assertEquals(msOf(2026, 12, 1), end)
    }

    @Test
    fun `month cover is the newest photo of that month, videos never win`() {
        val items = listOf(
            item("older", msOf(2026, 11, 3)),
            item("newer", msOf(2026, 11, 18)),
            item("newest-video", msOf(2026, 11, 25), isVideo = true),
        )
        assertEquals("content://media/external/newer", SwipeMonths.availableMonths(items).single().coverUri)
    }

    @Test
    fun `cover tie on identical capture date resolves by uri`() {
        val sameInstant = msOf(2026, 11, 18)
        val items = listOf(
            item("tie-b", sameInstant),
            item("tie-a", sameInstant),
            item("earlier", msOf(2026, 11, 3)),
        )
        // 拍摄时间戳（毫秒）完全相同 → uri 字典序最小者当封面（与 OrganizeHubProjections.newestPhotoUri
        // 同一口径，滑动整理封面与月份封面并列时取到同一张）；日期不同仍以日期优先
        assertEquals("content://media/external/tie-a", SwipeMonths.availableMonths(items).single().coverUri)
    }

    @Test
    fun `month cover skips screenshots, a screenshot-only month has no cover but still counts`() {
        val items = listOf(
            item("shot", msOf(2026, 11, 25), relativePath = "Pictures/Screenshots/shot.png"),
            item("photo", msOf(2026, 11, 18), relativePath = "DCIM/Camera/a.jpg"),
            item("shot-only", msOf(2026, 10, 3), relativePath = "Pictures/Screenshots/b.png"),
        )
        // 「按月回顾」瓷贴封面与 newestPhotoUri 同源：截图（常为暗色应用截图）不当封面
        val months = SwipeMonths.availableMonths(items)
        assertEquals(
            listOf(
                SwipeMonth(2026, 11, 2, coverUri = "content://media/external/photo"),
                SwipeMonth(2026, 10, 1, coverUri = null),
            ),
            months,
        )
    }

    @Test
    fun `undated items and empty input yield no months`() {
        assertEquals(emptyList<SwipeMonth>(), SwipeMonths.availableMonths(emptyList()))
        assertEquals(
            emptyList<SwipeMonth>(),
            SwipeMonths.availableMonths(listOf(item("unknown", 0L), item("negative", -1L))),
        )
    }
}
