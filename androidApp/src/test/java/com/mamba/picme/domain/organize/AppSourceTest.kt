package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSourceTest {

    @Test
    fun `appSourceOf maps OEM, scoped, legacy, and case-insensitive paths and preserves default tiers`() {
        val cases = listOf(
            "DCIM/Camera" to AppSource.CAMERA,
            "dcim/camera" to AppSource.CAMERA,
            "/storage/emulated/0/DCIM/Camera/IMG_1.jpg" to AppSource.CAMERA,
            "Pictures/WeChat" to AppSource.WECHAT,
            "Android/media/com.tencent.mm/MicroMsg/WeiXin" to AppSource.WECHAT,
            "/storage/emulated/0/Pictures/WeChat/img.jpg" to AppSource.WECHAT,
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images" to AppSource.WHATSAPP,
            "Pictures/Telegram" to AppSource.TELEGRAM,
            "Pictures/Instagram" to AppSource.INSTAGRAM,
            "Pictures/Screenshots" to AppSource.SCREENSHOTS,
            "DCIM/Screenshots" to AppSource.SCREENSHOTS,
            "Pictures/截屏" to AppSource.SCREENSHOTS,
            "Download" to AppSource.DOWNLOAD,
            "Pictures/QQ Images" to AppSource.QQ,
            "Android/media/com.tencent.mobileqq/MobileQQ/download" to AppSource.QQ,
            "Android/media/com.facebook.orca" to AppSource.MESSENGER,
            "Pictures/Messenger" to AppSource.MESSENGER,
            "Pictures/UnknownApp" to AppSource.OTHER,
            null to AppSource.OTHER,
        )
        for ((path, expected) in cases) {
            assertEquals("path=$path", expected, appSourceOf(path))
        }

        assertEquals(SourceTier.PROTECTED, AppSource.CAMERA.defaultTier)
        assertEquals(SourceTier.LOW_VALUE, AppSource.QQ.defaultTier)
        assertEquals(SourceTier.LOW_VALUE, AppSource.MESSENGER.defaultTier)
    }
}
