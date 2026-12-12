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
    fun `availableMonths groups photos newest first, picks non-screenshot cover with uri tie-break, and ignores undated`() {
        val items = listOf(
            item("a", msOf(2026, 11, 3)),
            item("tie-b", msOf(2026, 11, 18)),
            item("tie-a", msOf(2026, 11, 18)),
            item("shot", msOf(2026, 11, 25), relativePath = "Pictures/Screenshots/shot.png"),
            item("v", msOf(2026, 11, 26), isVideo = true),
            item("shot-only", msOf(2026, 10, 3), relativePath = "Pictures/Screenshots/b.png"),
            item("d", msOf(2025, 12, 31)),
            item("unknown", 0L),
            item("negative", -1L),
        )
        assertEquals(
            listOf(
                SwipeMonth(2026, 11, 4, coverUri = "content://media/external/tie-a"),
                SwipeMonth(2026, 10, 1, coverUri = null),
                SwipeMonth(2025, 12, 1, coverUri = "content://media/external/d"),
            ),
            SwipeMonths.availableMonths(items),
        )
        assertEquals(emptyList<SwipeMonth>(), SwipeMonths.availableMonths(emptyList()))
    }

    @Test
    fun `rangeOf and rangeContaining compute month boundaries including December rollover`() {
        assertEquals(msOf(2025, 12, 1) to msOf(2026, 1, 1), SwipeMonths.rangeOf(2025, 12))
        assertEquals(msOf(2026, 11, 1) to msOf(2026, 12, 1), SwipeMonths.rangeContaining(msOf(2026, 11, 19)))
    }
}
