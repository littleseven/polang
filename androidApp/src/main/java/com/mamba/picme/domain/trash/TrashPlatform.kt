package com.mamba.picme.domain.trash

import android.os.Build

/**
 * 平台删除能力真值表（sdkInt 注入可测；生产用 [TrashPlatform.current]）。
 * API 分支 SSOT：≤28 直删 / ==29 逐条授权 / ≥30 系统回收站。
 */
data class TrashPlatform(val sdkInt: Int) {

    /** createTrashRequest/createDeleteRequest 系统回收站授权流（API 30+）。 */
    val supportsTrashRequest: Boolean = sdkInt >= Build.VERSION_CODES.R

    /** 删除后可恢复（系统回收站存在）→ 文案/Undo 退化开关。 */
    val recoverable: Boolean = sdkInt >= Build.VERSION_CODES.R

    /** 逐条 RecoverableSecurityException 授权（API 29 独有）。 */
    val needsSequentialConsent: Boolean = sdkInt == Build.VERSION_CODES.Q

    /** 无授权直删（API ≤28 持 WRITE_EXTERNAL_STORAGE）。 */
    val directDeleteOnly: Boolean = sdkInt < Build.VERSION_CODES.Q

    companion object {
        val current: TrashPlatform
            get() = TrashPlatform(Build.VERSION.SDK_INT)
    }
}
