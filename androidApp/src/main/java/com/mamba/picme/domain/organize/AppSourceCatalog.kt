package com.mamba.picme.domain.organize

import java.util.Locale

enum class AppRegion { SYSTEM, CHINA, GLOBAL, JAPAN, KOREA, VIETNAM, EASTERN_EUROPE }

enum class AppOrigin { CAMERA, RECEIVED, SENT_COPY, SAVED, CREATED, STICKER, DOWNLOAD, SCREENSHOT, UNKNOWN }

data class ResolvedAppSource(
    val source: AppSource,
    val origin: AppOrigin,
    val region: AppRegion,
    val matchedRuleId: String,
    val capturedAt: Long = 0L,
)

data class AppSourceRule(
    val id: String,
    val source: AppSource,
    val region: AppRegion,
    val packageNames: Set<String>,
    val folderAliases: Set<String>,
    val receivedFolders: Set<String> = emptySet(),
    val savedFolders: Set<String> = emptySet(),
    val createdFolders: Set<String> = emptySet(),
    val stickerFolders: Set<String> = emptySet(),
)

object AppSourceCatalog {
    val rules = listOf(
        AppSourceRule(
            id = "wechat.media",
            source = AppSource.WECHAT,
            region = AppRegion.CHINA,
            packageNames = setOf("com.tencent.mm"),
            folderAliases = setOf("WeChat", "MicroMsg", "WeiXin"),
            receivedFolders = setOf("WeiXin"),
            savedFolders = setOf("WeChat"),
        ),
        AppSourceRule(
            id = "qq.media",
            source = AppSource.QQ,
            region = AppRegion.CHINA,
            packageNames = setOf("com.tencent.mobileqq"),
            folderAliases = setOf("QQ Images", "QQfile_recv"),
            receivedFolders = setOf("QQ Images", "QQfile_recv"),
        ),
        AppSourceRule(
            id = "douyin.media",
            source = AppSource.DOUYIN,
            region = AppRegion.CHINA,
            packageNames = setOf("com.ss.android.ugc.aweme"),
            folderAliases = setOf("aweme", "douyin"),
            savedFolders = setOf("aweme", "douyin"),
        ),
        AppSourceRule(
            id = "xiaohongshu.media",
            source = AppSource.XIAOHONGSHU,
            region = AppRegion.CHINA,
            packageNames = setOf("com.xingin.xhs"),
            folderAliases = setOf("xhs", "xiaohongshu"),
            savedFolders = setOf("xhs", "xiaohongshu"),
        ),
        AppSourceRule(
            id = "kuaishou.media",
            source = AppSource.KUAISHOU,
            region = AppRegion.CHINA,
            packageNames = setOf("com.smile.gifmaker"),
            folderAliases = setOf("kuaishou"),
            savedFolders = setOf("kuaishou"),
        ),
        AppSourceRule(
            id = "weibo.media",
            source = AppSource.WEIBO,
            region = AppRegion.CHINA,
            packageNames = setOf("com.sina.weibo"),
            folderAliases = setOf("weibo"),
            savedFolders = setOf("weibo"),
        ),
        AppSourceRule(
            id = "whatsapp.media",
            source = AppSource.WHATSAPP,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.whatsapp"),
            folderAliases = setOf("WhatsApp", "WhatsApp Images"),
            receivedFolders = setOf("WhatsApp Images"),
        ),
        AppSourceRule(
            id = "telegram.media",
            source = AppSource.TELEGRAM,
            region = AppRegion.GLOBAL,
            packageNames = setOf("org.telegram.messenger", "org.telegram"),
            folderAliases = setOf("Telegram", "Telegram Images"),
            receivedFolders = setOf("Telegram", "Telegram Images"),
        ),
        AppSourceRule(
            id = "instagram.media",
            source = AppSource.INSTAGRAM,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.instagram.android"),
            folderAliases = setOf("Instagram"),
            savedFolders = setOf("Instagram"),
        ),
        AppSourceRule(
            id = "messenger.media",
            source = AppSource.MESSENGER,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.facebook.orca"),
            folderAliases = setOf("Messenger"),
            savedFolders = setOf("Messenger"),
        ),
        AppSourceRule(
            id = "facebook.media",
            source = AppSource.FACEBOOK,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.facebook.katana"),
            folderAliases = setOf("Facebook"),
            savedFolders = setOf("Facebook"),
        ),
        AppSourceRule(
            id = "tiktok.media",
            source = AppSource.TIKTOK,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.zhiliaoapp.musically"),
            folderAliases = setOf("TikTok"),
            savedFolders = setOf("TikTok"),
        ),
        AppSourceRule(
            id = "snapchat.media",
            source = AppSource.SNAPCHAT,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.snapchat.android"),
            folderAliases = setOf("Snapchat"),
            savedFolders = setOf("Snapchat"),
        ),
        AppSourceRule(
            id = "x.media",
            source = AppSource.X,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.twitter.android"),
            folderAliases = setOf("Twitter", "X"),
            savedFolders = setOf("Twitter", "X"),
        ),
        AppSourceRule(
            id = "pinterest.media",
            source = AppSource.PINTEREST,
            region = AppRegion.GLOBAL,
            packageNames = setOf("com.pinterest"),
            folderAliases = setOf("Pinterest"),
            savedFolders = setOf("Pinterest"),
        ),
        AppSourceRule(
            id = "signal.media",
            source = AppSource.SIGNAL,
            region = AppRegion.GLOBAL,
            packageNames = setOf("org.thoughtcrime.securesms"),
            folderAliases = setOf("Signal"),
            savedFolders = setOf("Signal"),
        ),
        AppSourceRule(
            id = "line.media",
            source = AppSource.LINE,
            region = AppRegion.JAPAN,
            packageNames = setOf("jp.naver.line.android"),
            folderAliases = setOf("LINE"),
            savedFolders = setOf("LINE"),
        ),
        AppSourceRule(
            id = "kakao.media",
            source = AppSource.KAKAO_TALK,
            region = AppRegion.KOREA,
            packageNames = setOf("com.kakao.talk"),
            folderAliases = setOf("KakaoTalk"),
            savedFolders = setOf("KakaoTalk"),
        ),
        AppSourceRule(
            id = "zalo.media",
            source = AppSource.ZALO,
            region = AppRegion.VIETNAM,
            packageNames = setOf("com.zing.zalo"),
            folderAliases = setOf("Zalo"),
            savedFolders = setOf("Zalo"),
        ),
        AppSourceRule(
            id = "viber.media",
            source = AppSource.VIBER,
            region = AppRegion.EASTERN_EUROPE,
            packageNames = setOf("com.viber.voip"),
            folderAliases = setOf("Viber"),
            savedFolders = setOf("Viber"),
        ),
    )
}

fun resolveAppSource(relativePath: String?): ResolvedAppSource {
    val path = relativePath.orEmpty().replace('\\', '/').uppercase(Locale.ROOT)
    val segments = path.split('/').filter { it.isNotEmpty() }.toSet()
    if (segments.any { it == "SCREENSHOTS" || it == "截屏" }) {
        return ResolvedAppSource(AppSource.SCREENSHOTS, AppOrigin.SCREENSHOT, AppRegion.SYSTEM, "system.screenshot")
    }
    val rule = AppSourceCatalog.rules.firstOrNull { candidate ->
        candidate.packageNames.any { it.uppercase(Locale.ROOT) in segments } ||
            candidate.folderAliases.any { it.uppercase(Locale.ROOT) in segments }
    }
    if (rule != null) {
        val origin = when {
            "SENT" in segments -> AppOrigin.SENT_COPY
            rule.createdFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.CREATED
            rule.stickerFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.STICKER
            rule.savedFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.SAVED
            rule.receivedFolders.any { it.uppercase(Locale.ROOT) in segments } -> AppOrigin.RECEIVED
            else -> AppOrigin.UNKNOWN
        }
        return ResolvedAppSource(rule.source, origin, rule.region, rule.id)
    }
    if ("DCIM" in segments) {
        return ResolvedAppSource(AppSource.CAMERA, AppOrigin.CAMERA, AppRegion.SYSTEM, "system.camera")
    }
    if ("DOWNLOAD" in segments) {
        return ResolvedAppSource(AppSource.DOWNLOAD, AppOrigin.DOWNLOAD, AppRegion.SYSTEM, "system.download")
    }
    return ResolvedAppSource(AppSource.OTHER, AppOrigin.UNKNOWN, AppRegion.SYSTEM, "system.other")
}
