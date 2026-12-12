package com.mamba.picme.server.ratelimit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class RateLimiterTest {

    @Test
    fun `peek, allow, zero limit, window expiry, and live limit provider behave accurately`() {
        val limiter = RateLimiter(1, 60_000L)
        assertTrue(limiter.peek("u", now = 1_000L))
        assertTrue(limiter.peek("u", now = 1_000L))
        assertTrue(limiter.allow("u", now = 1_000L))
        assertFalse(limiter.peek("u", now = 2_000L))
        assertFalse(limiter.allow("u", now = 2_000L))
        assertTrue(limiter.peek("u", now = 62_000L))
        assertTrue(limiter.allow("u", now = 62_000L))

        val zero = RateLimiter(0, 60_000L)
        assertFalse(zero.peek("u"))
        assertFalse(zero.allow("u"))

        var limit = 1
        val dynamic = RateLimiter({ limit }, 60_000L)
        assertTrue(dynamic.allow("u"))
        assertFalse(dynamic.allow("u"))
        limit = 5
        assertTrue(dynamic.allow("u"))
    }
}
