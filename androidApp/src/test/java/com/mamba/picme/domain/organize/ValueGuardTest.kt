package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValueGuardTest {

    private val now = 1_800_000_000_000L

    @Suppress("LongParameterList")
    private fun item(
        captureDate: Long = now,
        lastViewedAt: Long? = null,
        isFavorite: Boolean = false,
        personPhotoCount: Int? = null,
        relativePath: String? = "DCIM/Camera/",
        displayName: String? = null,
        ocrText: String? = null,
    ) = OrganizeItem(
        uri = "a", isVideo = false, captureDate = captureDate, sizeBytes = 1_000_000,
        relativePath = relativePath, ocrText = ocrText, pixelArea = 12_000_000,
        labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
        blurScore = 10.0f, lastViewedAt = lastViewedAt, isFavorite = isFavorite,
        personPhotoCount = personPhotoCount, displayName = displayName,
    )

    @Test
    fun `quality categories enforce old-photo, scarce-person, user-engaged boundaries and accumulate reasons`() {
        val fiveYearsAgo = now - OrganizeThresholds.OLD_PHOTO_YEARS * OrganizeThresholds.YEAR_MILLIS

        val old = ValueGuard.assess(item(captureDate = fiveYearsAgo - 1), OrganizeCategory.LOW_QUALITY_PHOTOS, now)
        assertTrue(old.isProtected)
        assertEquals(setOf(ProtectReason.OLD_PHOTO), old.reasons)

        val boundary = ValueGuard.assess(item(captureDate = fiveYearsAgo), OrganizeCategory.LOW_QUALITY_PHOTOS, now)
        assertFalse(boundary.isProtected)

        assertEquals(
            setOf(ProtectReason.SCARCE_PERSON),
            ValueGuard.assess(item(personPhotoCount = 3), OrganizeCategory.LOW_QUALITY_PORTRAITS, now).reasons,
        )
        for (count in listOf(4, null, 0)) {
            assertTrue(
                "count=$count",
                ProtectReason.SCARCE_PERSON !in ValueGuard.assess(item(personPhotoCount = count), OrganizeCategory.LOW_QUALITY_PORTRAITS, now).reasons,
            )
        }

        assertEquals(
            setOf(ProtectReason.USER_ENGAGED),
            ValueGuard.assess(item(isFavorite = true), OrganizeCategory.LOW_QUALITY_PHOTOS, now).reasons,
        )
        assertEquals(
            setOf(ProtectReason.USER_ENGAGED),
            ValueGuard.assess(item(lastViewedAt = now - 1000), OrganizeCategory.LOW_QUALITY_PHOTOS, now).reasons,
        )

        val multi = ValueGuard.assess(
            item(captureDate = now - 6 * OrganizeThresholds.YEAR_MILLIS, isFavorite = true, personPhotoCount = 1),
            OrganizeCategory.LOW_QUALITY_PHOTOS, now,
        )
        assertEquals(
            setOf(ProtectReason.OLD_PHOTO, ProtectReason.USER_ENGAGED, ProtectReason.SCARCE_PERSON),
            multi.reasons,
        )
    }

    @Test
    fun `screen content protects only sensitive screenshots and ignores quality rules or non-screenshot paths`() {
        val finance = ValueGuard.assess(
            item(relativePath = "Pictures/Screenshots/", displayName = "Screenshot_2025-06-12-08-29-24-341_cn.futu.trader.jpg"),
            OrganizeCategory.SCREEN_CONTENT, now,
        )
        assertEquals(setOf(ProtectReason.SENSITIVE_SCREENSHOT), finance.reasons)

        val health = ValueGuard.assess(
            item(relativePath = "Pictures/Screenshots/", ocrText = "门诊挂号单"),
            OrganizeCategory.SCREEN_CONTENT, now,
        )
        assertEquals(setOf(ProtectReason.SENSITIVE_SCREENSHOT), health.reasons)

        val unprotected = listOf(
            item(relativePath = "Pictures/Screenshots/", displayName = "Screenshot_1_com.sankuai.meituan.jpg"),
            item(relativePath = "Pictures/Screenshots/"),
            item(captureDate = now - 6 * OrganizeThresholds.YEAR_MILLIS, isFavorite = true, personPhotoCount = 1, relativePath = "Pictures/Screenshots/"),
            item(relativePath = "DCIM/Camera/", displayName = "Screenshot_2025-06-12-08-29-24-341_cn.futu.trader.jpg"),
        )
        for (input in unprotected) {
            val verdict = ValueGuard.assess(input, OrganizeCategory.SCREEN_CONTENT, now)
            assertFalse(verdict.isProtected)
            assertTrue(verdict.reasons.isEmpty())
        }
    }
}
