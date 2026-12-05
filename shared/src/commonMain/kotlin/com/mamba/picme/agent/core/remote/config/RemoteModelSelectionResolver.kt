package com.mamba.picme.agent.core.remote.config

enum class AgentRuntimeModelTarget {
    LOCAL,
    CLOUD,
}

data class RemoteModelSelectionKeys(
    val defaultKey: String = "",
    val localOverrideKey: String = "",
    val cloudOverrideKey: String = "",
)

object RemoteModelSelectionResolver {
    fun resolve(
        target: AgentRuntimeModelTarget,
        keys: RemoteModelSelectionKeys,
        configs: RemoteModelConfigs,
    ): RemoteModelConfig? {
        val overrideKey = when (target) {
            AgentRuntimeModelTarget.LOCAL -> keys.localOverrideKey
            AgentRuntimeModelTarget.CLOUD -> keys.cloudOverrideKey
        }
        return candidate(overrideKey, target, configs) ?: candidate(keys.defaultKey, target, configs)
    }

    private fun candidate(
        key: String,
        target: AgentRuntimeModelTarget,
        configs: RemoteModelConfigs,
    ): RemoteModelConfig? {
        if (key.isBlank()) return null
        val config = configs.getConfig(key) ?: configs.getConfigByModelId(key)
        return config?.takeIf {
            it.isConfigured && (target == AgentRuntimeModelTarget.LOCAL || it.cloudAgentAllowed)
        }
    }
}
