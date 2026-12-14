package com.mamba.picme.features.gallery.components

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mamba.picme.service.tag.TagGenerationService
import com.mamba.picme.util.permission.BackgroundScanGuard

/**
 * 全局打标扫描开关（2026-12-03）：扫描中 → 暂停；否则 → 经后台扫描守卫后开始增量扫描。
 * 与相册页顶栏的播放/暂停同一语义，供聊天页 / 整理页顶栏的 `ic/scan` 复用；
 * 守卫弹窗（电池优化 / 通知 / 自启动缺失项）由 [TagScanToggleGuardDialog] 渲染。
 */
@Stable
class TagScanToggleState(private val appContext: Context) {
    var guardIssues by mutableStateOf<List<BackgroundScanGuard.Issue>>(emptyList())
        private set
    private var pendingStart: (() -> Unit)? = null

    fun toggle() {
        if (TagGenerationService.isScanning.value) {
            ContextCompat.startForegroundService(appContext, TagGenerationService.intentPause(appContext))
            return
        }
        val start: () -> Unit = {
            ContextCompat.startForegroundService(appContext, TagGenerationService.intentScanIncremental(appContext))
        }
        // 先检查再提醒：只报未确认过的缺失项，全部确认过则静默直启（同 GalleryScreen.startScanWithGuard）
        val issues = runCatching { BackgroundScanGuard.unacknowledgedIssues(appContext) }
            .getOrDefault(emptyList())
        if (issues.isNotEmpty()) {
            guardIssues = issues
            pendingStart = start
        } else {
            start()
        }
    }

    fun continueStart() {
        val pending = pendingStart
        guardIssues = emptyList()
        pendingStart = null
        pending?.invoke()
    }

    fun dontRemind() {
        // 按项确认：仅静默当前缺失项，未来新项/回归项仍会提醒
        BackgroundScanGuard.acknowledgeIssues(appContext, guardIssues.map { issue -> issue.type })
        guardIssues = emptyList()
        pendingStart = null
    }
}

@Composable
fun rememberTagScanToggleState(): TagScanToggleState {
    val context = LocalContext.current
    return remember { TagScanToggleState(context.applicationContext) }
}

/** 守卫弹窗宿主：与触发按钮挂在同一组合树即可。 */
@Composable
fun TagScanToggleGuardDialog(state: TagScanToggleState) {
    if (state.guardIssues.isNotEmpty()) {
        BackgroundScanGuardDialog(
            issues = state.guardIssues,
            onContinue = state::continueStart,
            onDontRemind = state::dontRemind,
        )
    }
}
