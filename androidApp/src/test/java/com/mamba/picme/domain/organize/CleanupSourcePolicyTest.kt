package com.mamba.picme.domain.organize

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupSourcePolicyTest {
    private val now = 200L * DAY

    @Test
    fun `received waits ninety days and saved never preselects`() {
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.RECEIVED, now - 89L * DAY), now, viewedAt = null))
        assertTrue(shouldPreselectAppMedia(sourceAt(AppOrigin.RECEIVED, now - 90L * DAY), now, viewedAt = null))
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.SAVED, now - 90L * DAY), now, viewedAt = null))
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.RECEIVED, now - 90L * DAY), now, viewedAt = now - DAY))
    }

    @Test
    fun `sent requires a non sent survivor`() {
        assertTrue(shouldPreselectAppMedia(sourceAt(AppOrigin.SENT_COPY, now - 100L * DAY), now, null, true))
        assertFalse(shouldPreselectAppMedia(sourceAt(AppOrigin.SENT_COPY, now - 100L * DAY), now, null, false))
    }

    @Test
    fun `created downloaded and unknown media stay listed only`() {
        listOf(AppOrigin.CREATED, AppOrigin.DOWNLOAD, AppOrigin.UNKNOWN).forEach { origin ->
            assertFalse(shouldPreselectAppMedia(sourceAt(origin, now - 100L * DAY), now, viewedAt = null))
        }
    }

    private fun sourceAt(origin: AppOrigin, capturedAt: Long) = ResolvedAppSource(
        source = AppSource.WHATSAPP,
        origin = origin,
        region = AppRegion.GLOBAL,
        matchedRuleId = "whatsapp.media",
        capturedAt = capturedAt,
    )

    companion object {
        private const val DAY = 24L * 3600 * 1000
    }
}
