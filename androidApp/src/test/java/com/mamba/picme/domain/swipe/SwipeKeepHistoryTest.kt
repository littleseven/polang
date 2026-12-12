package com.mamba.picme.domain.swipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeKeepHistoryTest {

    @Test
    fun `encode, activeEntries, and activeUris handle round-trip, ttl boundary, dirty entries, and pipe-in-uri`() {
        val now = 10_000_000_000_000L
        val fresh = SwipeKeepHistory.encode("content://media/1", now - SwipeKeepHistory.TTL_MS + 1)
        val withPipe = SwipeKeepHistory.encode("b|c", now)
        val expired = SwipeKeepHistory.encode("expired", now - SwipeKeepHistory.TTL_MS)

        assertEquals(setOf(fresh, withPipe), SwipeKeepHistory.activeEntries(setOf(fresh, withPipe, expired), now))
        assertEquals(setOf("content://media/1", "b|c"), SwipeKeepHistory.activeUris(setOf(fresh, withPipe)))
        assertTrue(SwipeKeepHistory.activeEntries(setOf("no-separator", "tail|", "a|not-a-number"), now).isEmpty())
    }
}
