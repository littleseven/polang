package com.mamba.picme.features.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeveloperOptionsUnlockCounterTest {

    @Test
    fun tapSequence_countsDownUnlocksAtThresholdAndResetsFresh() {
        var time = 0L
        val defaultCounter = DeveloperOptionsUnlockCounter(now = { time })
        assertEquals(UnlockTapResult.Countdown(DeveloperOptionsUnlockCounter.REQUIRED_TAPS - 1), defaultCounter.tap())
        time = 100
        assertEquals(UnlockTapResult.Countdown(DeveloperOptionsUnlockCounter.REQUIRED_TAPS - 2), defaultCounter.tap())

        time = 0L
        val counter = DeveloperOptionsUnlockCounter(requiredTaps = 3, now = { time })
        assertEquals(UnlockTapResult.Countdown(2), counter.tap())
        time = 100
        assertEquals(UnlockTapResult.Countdown(1), counter.tap())
        time = 200
        assertTrue(counter.tap() is UnlockTapResult.Unlocked)
        time = 300
        assertEquals(UnlockTapResult.Countdown(2), counter.tap())
    }

    @Test
    fun resetTimeout_keepsCountAtBoundaryAndResetsWhenExceeded() {
        var time = 0L
        val counter = DeveloperOptionsUnlockCounter(
            requiredTaps = 5,
            resetTimeoutMs = 4_000L,
            now = { time }
        )
        counter.tap() // count=1
        time = 4_000   // boundary, not exceeding (>), keep count
        assertEquals(UnlockTapResult.Countdown(3), counter.tap())
        time = 9_000   // gap > 4000 -> reset to 1
        assertEquals(UnlockTapResult.Countdown(4), counter.tap())
    }
}
