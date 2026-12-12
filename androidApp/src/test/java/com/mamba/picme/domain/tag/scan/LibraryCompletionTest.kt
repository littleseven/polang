package com.mamba.picme.domain.tag.scan

import com.mamba.picme.domain.tagscan.ScanPassWeights
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 口径立法契约测试：库域加权完成度。
 */
class LibraryCompletionTest {

    @Test
    fun `LibraryCompletion computes weighted fraction and rounded percent across boundary states`() {
        val weights = ScanPassWeights(faceDetectionMs = 800, imageTaggingMs = 7_000)

        val halfTag = LibraryCompletion(totalPhotos = 1000, remainingPass1 = 0, remainingPass3 = 500, weights = weights)
        assertEquals(4_300_000f / 7_800_000f, halfTag.fraction, 1e-4f)
        assertEquals(55, halfTag.percentRounded())

        val early = LibraryCompletion(totalPhotos = 1000, remainingPass1 = 500, remainingPass3 = 1000, weights = weights)
        assertEquals(400_000f / 7_800_000f, early.fraction, 1e-4f)

        val empty = LibraryCompletion(totalPhotos = 0, remainingPass1 = 0, remainingPass3 = 0)
        assertEquals(0, empty.percentRounded())
        assertEquals(0f, empty.fraction, 1e-5f)

        val complete = LibraryCompletion(totalPhotos = 500, remainingPass1 = 0, remainingPass3 = 0)
        assertEquals(100, complete.percentRounded())
        assertEquals(1f, complete.fraction, 1e-5f)

        assertEquals(10, LibraryCompletion(totalPhotos = 100, remainingPass1 = 0, remainingPass3 = 100).percentRounded())
    }
}
