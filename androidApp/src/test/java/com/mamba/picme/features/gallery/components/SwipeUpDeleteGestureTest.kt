package com.mamba.picme.features.gallery.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeUpDeleteGestureTest {

    private val pageHeight = 800f
    private val threshold = pageHeight * SwipeUpDeleteGesture.THRESHOLD_FRACTION

    @Test
    fun `swipe up delete gesture dominance commit follow and flyOut contracts`() {
        assertTrue(SwipeUpDeleteGesture.isVerticalDominant(dragX = 10f, dragY = -30f))
        assertTrue(SwipeUpDeleteGesture.isVerticalDominant(dragX = 0f, dragY = 5f))
        assertFalse(SwipeUpDeleteGesture.isVerticalDominant(dragX = 30f, dragY = -10f))
        assertFalse(SwipeUpDeleteGesture.isVerticalDominant(dragX = 20f, dragY = -20f))

        assertTrue(SwipeUpDeleteGesture.shouldCommit(offsetY = -threshold - 1f, pageHeight))
        assertTrue(SwipeUpDeleteGesture.shouldCommit(offsetY = -threshold - 0.001f, pageHeight))
        assertFalse(SwipeUpDeleteGesture.shouldCommit(offsetY = -threshold, pageHeight))
        assertFalse(SwipeUpDeleteGesture.shouldCommit(offsetY = -threshold + 1f, pageHeight))
        assertFalse(SwipeUpDeleteGesture.shouldCommit(offsetY = 100f, pageHeight))
        assertFalse(SwipeUpDeleteGesture.shouldCommit(offsetY = 0f, pageHeight))
        assertFalse(SwipeUpDeleteGesture.shouldCommit(offsetY = -100f, pageHeight = 0f))

        assertEquals(-50f, SwipeUpDeleteGesture.followOffset(current = 0f, dragY = -50f))
        assertEquals(-80f, SwipeUpDeleteGesture.followOffset(current = -30f, dragY = -50f))
        assertEquals(0f, SwipeUpDeleteGesture.followOffset(current = 0f, dragY = 40f))
        assertEquals(0f, SwipeUpDeleteGesture.followOffset(current = -30f, dragY = 40f))

        assertEquals(-pageHeight * SwipeUpDeleteGesture.FLY_OUT_DISTANCE_FACTOR, SwipeUpDeleteGesture.flyOutTargetY(pageHeight))
    }
}
