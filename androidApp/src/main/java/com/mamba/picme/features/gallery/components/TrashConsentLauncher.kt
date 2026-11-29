package com.mamba.picme.features.gallery.components

import android.app.Activity
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mamba.picme.domain.trash.TrashSessionController

/**
 * 仅拉起系统回收站确认的宿主（Agent 清理 M2 的执行器专用）：pendingRequest → launcher → onTrashResult。
 * 不消费 partialNotice / errorEvent——这两个一次性事件由后台执行器（CleanupPlanExecutor）消费并结算，
 * 界面抢先消费会让执行器等不到结局。拉起按 RESUMED 门控：执行在后台时挂起的请求，等用户回到前台再弹。
 *
 * 不会重复拉起：授权回调在宿主 STARTED 时送达并同步清空 pending，宿主随后回到 RESUMED 时
 * effect 重跑看到的已是 null。[controller] 须是清理执行器独占的那个控制器（别的宿主不要再对它挂 [TrashAuthEffects]）。
 */
@Composable
fun TrashConsentLauncher(controller: TrashSessionController) {
    val pendingRequest by controller.pendingRequest.collectAsState()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()

    // token 即 IntentSender（DedupTrashBackend 生产适配），isRestore 分流 launcher；回调只回传授权结果
    val trashLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result: ActivityResult ->
        controller.onTrashResult(result.resultCode == Activity.RESULT_OK)
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result: ActivityResult ->
        controller.onRestoreResult(result.resultCode == Activity.RESULT_OK)
    }

    // 两个 key 任一变化都重评：有 pending 且宿主在前台才拉起；后台期间挂起的请求等回到前台（key 变化）再弹
    LaunchedEffect(pendingRequest, lifecycleState) {
        val pending = pendingRequest ?: return@LaunchedEffect
        if (!lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val request = IntentSenderRequest.Builder(pending.token as IntentSender).build()
        if (pending.isRestore) {
            restoreLauncher.launch(request)
        } else {
            trashLauncher.launch(request)
        }
    }
}
