package com.mamba.picme.domain.organize

/** 媒体来源 App 的稳定 id；路径与角色判定统一由 [resolveAppSource] 完成。 */
enum class AppSource {
    CAMERA,
    WECHAT,
    QQ,
    DOUYIN,
    XIAOHONGSHU,
    KUAISHOU,
    WEIBO,
    WHATSAPP,
    TELEGRAM,
    INSTAGRAM,
    MESSENGER,
    FACEBOOK,
    TIKTOK,
    SNAPCHAT,
    X,
    PINTEREST,
    SIGNAL,
    LINE,
    KAKAO_TALK,
    ZALO,
    VIBER,
    DOWNLOAD,
    SCREENSHOTS,
    OTHER,
}

enum class SourceTier { PROTECTED, LOW_VALUE, NEUTRAL }

val AppSource.defaultTier: SourceTier
    get() = when (this) {
        AppSource.CAMERA -> SourceTier.PROTECTED
        AppSource.WECHAT,
        AppSource.QQ,
        AppSource.WHATSAPP,
        AppSource.TELEGRAM,
        AppSource.INSTAGRAM,
        AppSource.MESSENGER,
        -> SourceTier.LOW_VALUE
        AppSource.DOUYIN,
        AppSource.XIAOHONGSHU,
        AppSource.KUAISHOU,
        AppSource.WEIBO,
        AppSource.FACEBOOK,
        AppSource.TIKTOK,
        AppSource.SNAPCHAT,
        AppSource.X,
        AppSource.PINTEREST,
        AppSource.SIGNAL,
        AppSource.LINE,
        AppSource.KAKAO_TALK,
        AppSource.ZALO,
        AppSource.VIBER,
        AppSource.DOWNLOAD,
        AppSource.SCREENSHOTS,
        AppSource.OTHER,
        -> SourceTier.NEUTRAL
    }

fun appSourceOf(relativePath: String?): AppSource = resolveAppSource(relativePath).source
