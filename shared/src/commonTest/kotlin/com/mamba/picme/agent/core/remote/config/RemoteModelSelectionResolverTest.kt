package com.mamba.picme.agent.core.remote.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteModelSelectionResolverTest {

    @Test
    fun `resolve handles default overrides fallbacks legacy cloudAllowed and missing keys`() {
        val single = configs(config("a"))
        assertEquals("a", resolve(AgentRuntimeModelTarget.LOCAL, RemoteModelSelectionKeys(defaultKey = "p:a"), single)?.modelId)
        assertEquals("a", resolve(AgentRuntimeModelTarget.CLOUD, RemoteModelSelectionKeys(defaultKey = "p:a"), single)?.modelId)

        val multi = configs(config("a"), config("b"), config("c"))
        val overrideKeys = RemoteModelSelectionKeys("p:a", "p:b", "p:c")
        assertEquals("b", resolve(AgentRuntimeModelTarget.LOCAL, overrideKeys, multi)?.modelId)
        assertEquals("c", resolve(AgentRuntimeModelTarget.CLOUD, overrideKeys, multi)?.modelId)

        val fallbackKeys = RemoteModelSelectionKeys("a", "p:deleted", "p:deleted")
        assertEquals("a", resolve(AgentRuntimeModelTarget.LOCAL, fallbackKeys, single)?.modelId)
        assertEquals("a", resolve(AgentRuntimeModelTarget.CLOUD, fallbackKeys, single)?.modelId)

        val planConfigs = configs(config("plan", cloudAllowed = false), config("standard"))
        assertEquals("plan", resolve(AgentRuntimeModelTarget.LOCAL, RemoteModelSelectionKeys(defaultKey = "p:plan"), planConfigs)?.modelId)
        assertEquals("plan", resolve(AgentRuntimeModelTarget.CLOUD, RemoteModelSelectionKeys(defaultKey = "p:standard", cloudOverrideKey = "p:plan"), planConfigs)?.modelId)

        assertNull(resolve(AgentRuntimeModelTarget.LOCAL, RemoteModelSelectionKeys(), single))
        assertNull(resolve(AgentRuntimeModelTarget.CLOUD, RemoteModelSelectionKeys(), single))
    }

    private fun resolve(target: AgentRuntimeModelTarget, keys: RemoteModelSelectionKeys, configs: RemoteModelConfigs) =
        RemoteModelSelectionResolver.resolve(target, keys, configs)

    private fun config(id: String, cloudAllowed: Boolean = true) = RemoteModelConfig(
        modelId = id,
        providerId = "p",
        baseUrl = "https://example.com/v1/",
        apiKey = "key",
        cloudAgentAllowed = cloudAllowed,
    )

    private fun configs(vararg configs: RemoteModelConfig) = RemoteModelConfigs(configs.toList())
}
