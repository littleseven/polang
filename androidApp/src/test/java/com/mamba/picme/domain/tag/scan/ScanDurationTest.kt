package com.mamba.picme.domain.tag.scan

import com.mamba.picme.data.local.entity.TagScanPass
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanDurationTest {

    @Test
    fun `formatDuration formats seconds, minutes, hours, days, and clamps non-positive values`() {
        val cases = listOf(
            -100L to "0s",
            0L to "0s",
            45_000L to "45s",
            90_000L to "1m 30s",
            3_599_000L to "59m 59s",
            7_200_000L to "2h 0m",
            24 * 3_600_000L to "1d 0h",
            25 * 3_600_000L to "1d 1h",
            26 * 3_600_000L to "1d 2h",
        )
        for ((ms, expected) in cases) {
            assertEquals("ms=$ms", expected, formatDuration(ms))
        }
    }

    @Test
    fun `scanStageOf maps every TagScanPass and null to ScanStage`() {
        val cases = listOf(
            TagScanPass.FACE_DETECTION to ScanStage.FACE,
            TagScanPass.DBSCAN to ScanStage.CLUSTER,
            TagScanPass.IMAGE_TAGGING to ScanStage.CONTENT,
            TagScanPass.MOBILE_CLIP_ENCODING to ScanStage.SEMANTIC,
            null to ScanStage.PREPARING,
        )
        for ((pass, expected) in cases) {
            assertEquals("pass=$pass", expected, scanStageOf(pass))
        }
    }
}
