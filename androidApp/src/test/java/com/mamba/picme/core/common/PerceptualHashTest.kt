package com.mamba.picme.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * [QA] PerceptualHash 纯 Kotlin 去重核心单测：MD5 / pHash(DCT) / 汉明距离 / 并查集聚类。
 */
class PerceptualHashTest {

    @Test
    fun `md5Hex and hammingDistance satisfy determinism, sensitivity, bounds, and symmetry`() {
        val h1 = PerceptualHash.md5Hex(ByteArrayInputStream("test content".toByteArray()))
        val h2 = PerceptualHash.md5Hex(ByteArrayInputStream("test content".toByteArray()))
        val h3 = PerceptualHash.md5Hex(ByteArrayInputStream("content B".toByteArray()))
        assertEquals(32, h1.length)
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)

        val a = 0x123456789ABCDEF0L
        val b = 0x0FEDCBA987654321L
        assertEquals(0, PerceptualHash.hammingDistance(a, a))
        assertEquals(1, PerceptualHash.hammingDistance(0L, 1L))
        assertEquals(64, PerceptualHash.hammingDistance(0L, -1L))
        assertEquals(PerceptualHash.hammingDistance(a, b), PerceptualHash.hammingDistance(b, a))
    }

    @Test
    fun `phash is deterministic, robust to global brightness shift, and distinguishes orthogonal patterns`() {
        val horiz = gradient(32, horizontal = true)
        assertEquals(PerceptualHash.phash(horiz), PerceptualHash.phash(horiz.copyOf()))

        val randomField = deterministicRandomField(32)
        val brighter = DoubleArray(randomField.size) { i -> randomField[i] + 50.0 }
        val shiftDist = PerceptualHash.hammingDistance(PerceptualHash.phash(randomField), PerceptualHash.phash(brighter))
        assertTrue("brightness shift should barely change pHash, got $shiftDist", shiftDist <= 4)

        val vert = gradient(32, horizontal = false)
        val patternDist = PerceptualHash.hammingDistance(PerceptualHash.phash(horiz), PerceptualHash.phash(vert))
        assertTrue("expected large hamming distance, got $patternDist", patternDist > 10)
    }

    @Test
    fun `clusterByHamming enforces threshold boundary and ignores empty or singleton inputs`() {
        val hashes = listOf(0L, 0x000000000000001FL, 0x000000000000003FL)
        val t5 = PerceptualHash.clusterByHamming(hashes, threshold = 5)
        assertEquals(1, t5.size)
        assertTrue(t5[0].containsAll(listOf(0, 1)))

        val t6 = PerceptualHash.clusterByHamming(hashes, threshold = 6)
        assertEquals(1, t6.size)
        assertEquals(3, t6[0].size)

        assertTrue(PerceptualHash.clusterByHamming(emptyList()).isEmpty())
        assertTrue(PerceptualHash.clusterByHamming(listOf(1L)).isEmpty())
    }

    private fun gradient(size: Int, horizontal: Boolean): DoubleArray {
        val g = DoubleArray(size * size)
        for (r in 0 until size) {
            for (c in 0 until size) {
                g[r * size + c] = if (horizontal) c.toDouble() else r.toDouble()
            }
        }
        return g
    }

    private fun deterministicRandomField(size: Int, seed: Int = 12345): DoubleArray {
        val g = DoubleArray(size * size)
        var s = seed.toLong() and 0x7fffffffL
        for (i in g.indices) {
            s = (1103515245L * s + 12345L) and 0x7fffffffL
            g[i] = (s % 256).toDouble()
        }
        return g
    }
}
