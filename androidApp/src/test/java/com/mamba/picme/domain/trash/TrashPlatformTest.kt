package com.mamba.picme.domain.trash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrashPlatformTest {

    @Test
    fun `api 24 and 28 direct delete only, not recoverable`() {
        listOf(24, 28).forEach { sdk ->
            val platform = TrashPlatform(sdk)
            assertTrue(platform.directDeleteOnly)
            assertFalse(platform.supportsTrashRequest)
            assertFalse(platform.recoverable)
            assertFalse(platform.needsSequentialConsent)
        }
    }

    @Test
    fun `api 29 needs sequential consent, not recoverable, not trash request`() {
        val platform = TrashPlatform(29)
        assertTrue(platform.needsSequentialConsent)
        assertFalse(platform.supportsTrashRequest)
        assertFalse(platform.recoverable)
        assertFalse(platform.directDeleteOnly)
    }

    @Test
    fun `api 30 supports trash request and recoverable, no sequential consent`() {
        val platform = TrashPlatform(30)
        assertTrue(platform.supportsTrashRequest)
        assertTrue(platform.recoverable)
        assertFalse(platform.needsSequentialConsent)
        assertFalse(platform.directDeleteOnly)
    }

    @Test
    fun `api 31+ same as 30`() {
        listOf(31, 36).forEach { sdk ->
            val platform = TrashPlatform(sdk)
            assertTrue(platform.supportsTrashRequest)
            assertTrue(platform.recoverable)
            assertFalse(platform.needsSequentialConsent)
            assertFalse(platform.directDeleteOnly)
        }
    }
}
