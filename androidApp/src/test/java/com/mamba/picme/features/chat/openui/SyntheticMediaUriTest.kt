package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [syntheticMediaUri]：负合成 id（-(mediaStoreId*10+salt)）→ MediaStore content uri 反推。
 * 句柄 payload 里的 id 在 Room 行被清/重建后仍可还原出真实媒体引用（不查 Room）。
 */
class SyntheticMediaUriTest {

    @Test
    fun `photo synthetic id maps to images uri`() {
        assertEquals(
            "content://media/external/images/media/366497",
            syntheticMediaUri(-3664971L),
        )
    }

    @Test
    fun `video synthetic id maps to video uri`() {
        assertEquals(
            "content://media/external/video/media/366497",
            syntheticMediaUri(-3664972L),
        )
    }

    @Test
    fun `positive id is not synthetic and returns null`() {
        assertNull(syntheticMediaUri(12345L))
        assertNull(syntheticMediaUri(0L))
    }

    @Test
    fun `zero mediaStoreId returns null`() {
        assertNull(syntheticMediaUri(-1L))
        assertNull(syntheticMediaUri(-2L))
    }

    @Test
    fun `unknown salt returns null`() {
        assertNull(syntheticMediaUri(-3664973L))
        assertNull(syntheticMediaUri(-3664979L))
    }
}
