package com.mamba.picme.domain.chat

import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.RendererHint

/** 浏览器会话在瞬态 BrowserLive 与持久化 ArtifactRef 两种承载形态下的统一锚。 */
fun MessagePart.browserSessionIdOrNull(): String? = when (this) {
    is MessagePart.BrowserLive -> sessionId
    is MessagePart.ArtifactRef -> {
        val prefix = "${ArtifactKind.BROWSER_SNAPSHOT.name.lowercase()}-"
        if (presentationHint == RendererHint.BROWSER_SNAPSHOT.name && artifactId.startsWith(prefix)) {
            artifactId.substring(prefix.length).takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    else -> null
}

/**
 * 浏览器直播卡 live 态挂载：会话期间的帧/动作流水更新走 BrowserLive part
 * **同 sessionId 原位覆写**（partId 不变，LazyColumn key 恒定），内存态不落 Room；
 * 持久化在会话结束时由调用方落最终卡（OUTPUT_AVAILABLE）。
 *
 * 形态与 [overlayLiveTaskState] 同构；纯函数：无 BrowserLive part / 无 live 态 → 原样返回。
 */
fun ChatMessage.overlayLiveBrowserState(live: Map<String, MessagePart.BrowserLive>): ChatMessage {
    if (live.isEmpty()) return this
    val index = parts.indexOfFirst { it is MessagePart.BrowserLive && it.sessionId in live }
    if (index < 0) return this
    val part = parts[index] as MessagePart.BrowserLive
    // partId 以流式轨占位为准（key 恒定）：live 条目 partId 约定为 ""，
    // 归一化为占位 partId 后再比较/覆写——直接等值短路在该约定下恒失效
    val normalized = live.getValue(part.sessionId).copy(partId = part.partId)
    if (normalized == part) return this
    return copy(parts = parts.toMutableList().also { it[index] = normalized })
}
