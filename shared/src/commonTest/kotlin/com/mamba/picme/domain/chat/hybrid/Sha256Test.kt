package com.mamba.picme.domain.chat.hybrid

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class Sha256Test {

    @Test
    fun `standard vectors`() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc"))
        // 56 字节：跨两个分组，钉长度填充边界
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
    }

    @Test
    fun `input is utf-8 encoded`() {
        assertNotEquals(Sha256.hex("é"), Sha256.hex("e"))
        assertEquals(64, Sha256.hex("照片 /storage/emulated/0").length)
    }
}
