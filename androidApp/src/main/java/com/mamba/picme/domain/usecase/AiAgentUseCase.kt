package com.mamba.picme.domain.usecase

import android.content.Context
import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.agent.core.model.config.AiAgentMode
import com.mamba.picme.agent.core.model.config.AiAgentPrivacyLevel
import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.core.common.Logger

/**
 * 将页面当前 Agent 配置同步到共享编排器。
 *
 * 相机指令链路已随 Polang Camera 拆出；相册与 Chat 的直接输入由各自 Turn/Chat 通路处理。
 */
class AiAgentUseCase(
    context: Context,
    agentMode: AiAgentMode = AiAgentMode.REMOTE,
    privacyLevel: AiAgentPrivacyLevel = AiAgentPrivacyLevel.STRICT,
    remoteConfig: RemoteModelConfig? = null,
    gatewayToken: String? = null
) {
    private val tag = "AiAgent"
    private val orchestrator = AgentOrchestrator.getInstance()

    private val userRemoteConfig: RemoteModelConfig? =
        remoteConfig?.takeIf { it.baseUrl.isNotBlank() && it.modelId.isNotBlank() }

    private val fallbackRemoteConfig: RemoteModelConfig =
        RemoteModelConfig.PICME_SERVER_DEFAULT.copy(
            gatewayToken = gatewayToken?.takeIf { it.isNotBlank() } ?: ""
        )

    private val effectiveRemoteConfig: RemoteModelConfig
        get() = userRemoteConfig ?: fallbackRemoteConfig

    val currentMode: AiAgentMode = agentMode

    init {
        Logger.i(
            tag,
            "AiAgentUseCase init: remoteConfig=${remoteConfig?.modelId ?: "null"}, " +
                "baseUrl=${remoteConfig?.baseUrl?.take(40) ?: "null"}, " +
                "apiKey=${if (remoteConfig?.apiKey.isNullOrBlank()) "empty" else "set"}, " +
                "gatewayToken=${if (remoteConfig?.gatewayToken.isNullOrBlank()) "empty" else "set"}, " +
                "effectiveBaseUrl=${effectiveRemoteConfig.baseUrl.take(40)}, " +
                "isUsingFallbackGateway=${userRemoteConfig == null}"
        )
        orchestrator.configure(
            mode = agentMode,
            modelId = TAGGER_MODEL_ID,
            privacyLevel = privacyLevel,
            remoteConfig = effectiveRemoteConfig
        )
    }

    private companion object {
        const val TAGGER_MODEL_ID = "qwen3_vl_2b"
    }
}
