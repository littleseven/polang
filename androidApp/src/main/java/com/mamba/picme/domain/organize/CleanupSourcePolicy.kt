package com.mamba.picme.domain.organize

const val APP_MEDIA_GRACE_MS: Long = 90L * 24 * 3600 * 1000

private val APP_MEDIA_LISTED_ORIGINS = setOf(
    AppOrigin.RECEIVED,
    AppOrigin.SENT_COPY,
    AppOrigin.SAVED,
    AppOrigin.STICKER,
    AppOrigin.UNKNOWN,
)

fun resolvedSourceOf(item: OrganizeItem): ResolvedAppSource =
    resolveAppSource(item.relativePath).copy(capturedAt = item.captureDate)

fun shouldListAppMedia(resolved: ResolvedAppSource): Boolean =
    resolved.source != AppSource.OTHER && resolved.origin in APP_MEDIA_LISTED_ORIGINS

fun shouldPreselectAppMedia(
    resolved: ResolvedAppSource,
    now: Long,
    viewedAt: Long?,
    hasNonSentSurvivor: Boolean = false,
): Boolean {
    if (viewedAt != null) return false
    return when (resolved.origin) {
        AppOrigin.RECEIVED, AppOrigin.STICKER ->
            resolved.capturedAt > 0L && now - resolved.capturedAt >= APP_MEDIA_GRACE_MS
        AppOrigin.SENT_COPY -> hasNonSentSurvivor
        AppOrigin.CAMERA,
        AppOrigin.SAVED,
        AppOrigin.CREATED,
        AppOrigin.DOWNLOAD,
        AppOrigin.SCREENSHOT,
        AppOrigin.UNKNOWN,
        -> false
    }
}
