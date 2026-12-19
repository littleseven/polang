package com.mamba.picme.core.image

import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailCachePolicyTest {

    @Test
    fun `isCacheAdequate enforces upscale threshold, downscale acceptance, and invalid dimension rejection`() {
        val cases = listOf(
            "4:3 normal" to (listOf(360, 270, 360, 360) to true),
            "5:1 long screenshot" to (listOf(72, 360, 360, 360) to false),
            "5:1 wide panorama" to (listOf(360, 72, 360, 360) to false),
            "exact 1.5x threshold" to (listOf(240, 360, 360, 360) to true),
            "just above 1.5x" to (listOf(239, 360, 360, 360) to false),
            "downscale" to (listOf(720, 540, 360, 360) to true),
            "zero dims" to (listOf(0, 0, 360, 360) to false),
            "negative width" to (listOf(-1, 360, 360, 360) to false),
        )
        for ((name, pair) in cases) {
            val cw = pair.first[0]
            val ch = pair.first[1]
            val rw = pair.first[2]
            val rh = pair.first[3]
            assertEquals(name, pair.second, ThumbnailCachePolicy.isCacheAdequate(cw, ch, rw, rh))
        }
    }
}
