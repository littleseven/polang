package com.mamba.picme.domain.tag.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TagPassProgressTest {

    @Test
    fun `tagPassProgress computes processed, fraction, flags, and clamps out-of-range inputs`() {
        val partial = tagPassProgress(total = 100, remaining = 20)
        assertEquals(80, partial.processed)
        assertEquals(20, partial.remaining)
        assertEquals(0.8f, partial.fraction, 1e-5f)
        assertFalse(partial.isComplete)
        assertFalse(partial.isEmpty)

        val complete = tagPassProgress(total = 100, remaining = 0)
        assertEquals(100, complete.processed)
        assertEquals(1f, complete.fraction, 1e-5f)
        assertTrue(complete.isComplete)
        assertFalse(complete.isEmpty)

        val empty = tagPassProgress(total = 0, remaining = 0)
        assertEquals(0, empty.processed)
        assertEquals(0f, empty.fraction, 1e-5f)
        assertTrue(empty.isEmpty)
        assertFalse(empty.isComplete)

        val clampedHigh = tagPassProgress(total = 10, remaining = 99)
        assertEquals(0, clampedHigh.processed)
        assertEquals(10, clampedHigh.remaining)
        assertEquals(0f, clampedHigh.fraction, 1e-5f)
        assertFalse(clampedHigh.isComplete)

        val clampedNeg = tagPassProgress(total = -5, remaining = -3)
        assertEquals(0, clampedNeg.total)
        assertEquals(0, clampedNeg.remaining)
        assertEquals(0, clampedNeg.processed)
        assertTrue(clampedNeg.isEmpty)
    }

    @Test
    fun `percentRounded rounds half up and handles empty and complete boundaries`() {
        val cases = listOf(
            Triple(1000, 904, 10),
            Triple(100, 20, 80),
            Triple(1000, 875, 13),
            Triple(0, 0, 0),
            Triple(100, 0, 100),
        )
        for ((total, remaining, expected) in cases) {
            assertEquals("total=$total remaining=$remaining", expected, tagPassProgress(total, remaining).percentRounded())
        }
    }
}
