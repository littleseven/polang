package com.mamba.picme.domain.tag

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * isImageMimeType 谓词测试：Tag 管道在解码前按 MIME 拦截非图片媒体。
 */
class LoadBitmapMimePredicateTest {

    @Test
    fun `isImageMimeType accepts image mimes case-insensitively and rejects non-image or null`() {
        val cases = listOf(
            "image/jpeg" to true,
            "image/png" to true,
            "image/heif" to true,
            "image/webp" to true,
            "IMAGE/JPEG" to true,
            "Image/Png" to true,
            "video/mp4" to false,
            "video/quicktime" to false,
            "audio/ogg" to false,
            "application/octet-stream" to false,
            null to false,
        )
        for ((mime, expected) in cases) {
            assertEquals("mime=$mime", expected, isImageMimeType(mime))
        }
    }
}
