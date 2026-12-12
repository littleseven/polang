package com.mamba.picme.beauty.internal.facedetect.adapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MnnLandmarkAdapterTest {

    private val adapter = MnnLandmarkAdapter()

    @Test
    fun remap_isStableAndProducesUniqueMapping() {
        val native1 = FloatArray(106 * 2) { index ->
            if (index % 2 == 0) (index / 2).toFloat() else 0f
        }
        val native2 = FloatArray(106 * 2) { index ->
            if (index % 2 == 0) (index / 2 + 1000).toFloat() else 0f
        }
        val unified1 = adapter.adapt(native1, lensFacing = 1).getOrThrow()
        val unified2 = adapter.adapt(native2, lensFacing = 1).getOrThrow()
        val identityMappings = (0 until 106).filter { unifiedIndex ->
            kotlin.math.abs(unified1[unifiedIndex * 2] - unifiedIndex) < 0.001f
        }
        val identityMappings2 = (0 until 106).filter { unifiedIndex ->
            kotlin.math.abs(unified2[unifiedIndex * 2] - (unifiedIndex + 1000)) < 0.001f
        }

        assertEquals(identityMappings, identityMappings2)
        assertEquals("Unexpected identity mappings: $identityMappings", 2, identityMappings.size)

        val changed1 = FloatArray(106 * 2) { 0.5f }
        val changed2 = FloatArray(106 * 2) { 0.5f }
        changed1[42 * 2] = 0.1f
        changed1[42 * 2 + 1] = 0.2f
        changed2[42 * 2] = 0.9f
        changed2[42 * 2 + 1] = 0.8f
        val changedUnified1 = adapter.adapt(changed1, lensFacing = 1).getOrThrow()
        val changedUnified2 = adapter.adapt(changed2, lensFacing = 1).getOrThrow()
        val diffCount = (0 until 106).count { unifiedIndex ->
            changedUnified1[unifiedIndex * 2] != changedUnified2[unifiedIndex * 2] ||
                changedUnified1[unifiedIndex * 2 + 1] != changedUnified2[unifiedIndex * 2 + 1]
        }
        assertEquals(1, diffCount)
    }

    @Test
    fun adapt_backPreserves_frontMirrors_andYUnchanged() {
        val native = FloatArray(106 * 2) { index -> (index / 2) / 106f }
        val backUnified = adapter.adapt(native, lensFacing = 1).getOrThrow()
        val frontUnified = adapter.adapt(native, lensFacing = 0).getOrThrow()
        val expectedValues = (0 until 106).map { index -> index / 106f }.toSortedSet()
        val expectedMirroredX = (0 until 106).map { index -> 1f - index / 106f }.toSortedSet()

        assertEquals(expectedValues, (0 until 106).map { index -> backUnified[index * 2] }.toSortedSet())
        assertEquals(expectedValues, (0 until 106).map { index -> backUnified[index * 2 + 1] }.toSortedSet())
        assertEquals(expectedMirroredX, (0 until 106).map { index -> frontUnified[index * 2] }.toSortedSet())
        assertEquals(expectedValues, (0 until 106).map { index -> frontUnified[index * 2 + 1] }.toSortedSet())

        val zeroBack = adapter.adapt(FloatArray(212), lensFacing = 1).getOrThrow()
        val zeroFront = adapter.adapt(FloatArray(212), lensFacing = 0).getOrThrow()
        zeroBack.forEachIndexed { index, value ->
            assertEquals("Back zero at $index", 0f, value, 0.0001f)
        }
        for (unifiedIndex in 0 until 106) {
            assertEquals(1f, zeroFront[unifiedIndex * 2], 0.0001f)
            assertEquals(0f, zeroFront[unifiedIndex * 2 + 1], 0.0001f)
        }
    }

    @Test
    fun adapt_inputSizeVariants_correctSuccessOrFail() {
        assertFalse(adapter.adapt(FloatArray(100), lensFacing = 1).isSuccess)

        val exactResult = adapter.adapt(FloatArray(212) { index -> index / 212f }, lensFacing = 1)
        assertTrue(exactResult.isSuccess)
        assertEquals(212, exactResult.getOrThrow().size)
        assertTrue(adapter.adapt(FloatArray(300) { index -> index / 300f }, lensFacing = 1).isSuccess)
    }
}
