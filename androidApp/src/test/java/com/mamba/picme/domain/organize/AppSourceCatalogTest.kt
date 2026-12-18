package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSourceCatalogTest {

    @Test
    fun `package segment wins over DCIM and aliases do not substring match`() {
        assertEquals(AppSource.WHATSAPP, resolveAppSource("DCIM/WhatsApp/Media/WhatsApp Images").source)
        assertEquals(AppSource.OTHER, resolveAppSource("Pictures/MYQQFILES").source)
        assertEquals(AppSource.QQ, resolveAppSource("Android/media/com.tencent.mobileqq/Tencent/QQfile_recv").source)
    }

    @Test
    fun `origin distinguishes received sent saved and unknown`() {
        assertEquals(AppOrigin.RECEIVED, resolveAppSource("WhatsApp/Media/WhatsApp Images").origin)
        assertEquals(AppOrigin.SENT_COPY, resolveAppSource("WhatsApp/Media/WhatsApp Images/Sent").origin)
        assertEquals(AppOrigin.SAVED, resolveAppSource("Pictures/Instagram").origin)
        assertEquals(AppOrigin.UNKNOWN, resolveAppSource("Android/media/com.zhiliaoapp.musically/new-cache").origin)
    }

    @Test
    fun `regional catalog covers and resolves the approved apps`() {
        val cases = listOf(
            AppSource.WECHAT to "Android/media/com.tencent.mm/MicroMsg/WeiXin",
            AppSource.QQ to "Android/media/com.tencent.mobileqq/Tencent/QQfile_recv",
            AppSource.DOUYIN to "Android/media/com.ss.android.ugc.aweme/aweme",
            AppSource.XIAOHONGSHU to "Pictures/xhs",
            AppSource.KUAISHOU to "Pictures/kuaishou",
            AppSource.WEIBO to "Pictures/sina/weibo",
            AppSource.WHATSAPP to "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
            AppSource.TELEGRAM to "Pictures/Telegram",
            AppSource.INSTAGRAM to "Pictures/Instagram",
            AppSource.MESSENGER to "Pictures/Messenger",
            AppSource.FACEBOOK to "Pictures/Facebook",
            AppSource.TIKTOK to "Android/media/com.zhiliaoapp.musically/TikTok",
            AppSource.SNAPCHAT to "Pictures/Snapchat",
            AppSource.X to "Pictures/Twitter",
            AppSource.PINTEREST to "Pictures/Pinterest",
            AppSource.SIGNAL to "Pictures/Signal",
            AppSource.LINE to "Pictures/LINE",
            AppSource.KAKAO_TALK to "Pictures/KakaoTalk",
            AppSource.ZALO to "Pictures/Zalo",
            AppSource.VIBER to "Pictures/Viber",
        )
        assertEquals(cases.map { it.first }.toSet(), AppSourceCatalog.rules.map { it.source }.toSet())
        cases.forEach { (source, path) ->
            assertEquals("path=$path", source, resolveAppSource(path).source)
        }
    }

    @Test
    fun `screenshots and system folders retain their priority`() {
        assertEquals(AppSource.SCREENSHOTS, resolveAppSource("DCIM/Screenshots").source)
        assertEquals(AppSource.CAMERA, resolveAppSource("DCIM/Camera").source)
        assertEquals(AppSource.DOWNLOAD, resolveAppSource("Download").source)
        assertEquals(AppOrigin.UNKNOWN, resolveAppSource(null).origin)
    }
}
