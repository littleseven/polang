package com.mamba.picme.server.cos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CosMetaValueCodecTest {

    @Test
    fun `encode and decode produce ASCII-safe values, round-trip Chinese, and preserve legacy ASCII`() {
        val encoded = CosService.encodeMetaValue("OTA 自更新基线包")
        assertTrue(encoded.all { it.code < 128 })

        val original = "修复打标崩溃 + 新增双轨"
        assertEquals(original, CosService.decodeMetaValue(CosService.encodeMetaValue(original)))
        assertEquals("", CosService.encodeMetaValue(""))
        assertEquals("bugfix release", CosService.decodeMetaValue("bugfix release"))
    }
}
