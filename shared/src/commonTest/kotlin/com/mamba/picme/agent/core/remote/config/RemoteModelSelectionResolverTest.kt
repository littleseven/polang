package com.mamba.picme.agent.core.remote.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteModelSelectionResolverTest {

    @Test
    fun `local and cloud share default byok when overrides are empty`() {
        val configs = configs(config("a"))
        val keys = RemoteModelSelectionKeys(defaultKey = "p:a")
        assertEquals("a", resolve(AgentRuntimeModelTarget.LOCAL, keys, configs)?.modelId)
        assertEquals("a", resolve(AgentRuntimeModelTarget.CLOUD, keys, configs)?.modelId)
    }

    @Test
    fun `runtime overrides win independently`() {
        val configs = configs(config("a"), config("b"), config("c"))
        val keys = RemoteModelSelectionKeys("p:a", "p:b", "p:c")
        assertEquals("b", resolve(AgentRuntimeModelTarget.LOCAL, keys, configs)?.modelId)
        assertEquals("c", resolve(AgentRuntimeModelTarget.CLOUD, keys, configs)?.modelId)
    }

    @Test
    fun `invalid override falls back to default and legacy model id matches`() {
        val configs = configs(config("a"))
        val keys = RemoteModelSelectionKeys("a", "p:deleted", "p:deleted")
        assertEquals("a", resolve(AgentRuntimeModelTarget.LOCAL, keys, configs)?.modelId)
        assertEquals("a", resolve(AgentRuntimeModelTarget.CLOUD, keys, configs)?.modelId)
    }

    @Test
    fun `legacy local only flag never blocks plan from cloud`() {
        val plan = config("plan", cloudAllowed = false)
        val standard = config("standard")
        val configs = configs(plan, standard)
        assertEquals("plan", resolve(
            AgentRuntimeModelTarget.LOCAL,
            RemoteModelSelectionKeys(defaultKey = "p:plan"),
            configs,
        )?.modelId)
        assertEquals("plan", resolve(
            AgentRuntimeModelTarget.CLOUD,
            RemoteModelSelectionKeys(defaultKey = "p:plan", cloudOverrideKey = "p:plan"),
            configs,
        )?.modelId)
        assertEquals("plan", resolve(
            AgentRuntimeModelTarget.CLOUD,
            RemoteModelSelectionKeys(defaultKey = "p:standard", cloudOverrideKey = "p:plan"),
            configs,
        )?.modelId)
    }

    @Test
    fun `missing byok returns null instead of first arbitrary config`() {
        val configs = configs(config("a"))
        assertNull(resolve(AgentRuntimeModelTarget.LOCAL, RemoteModelSelectionKeys(), configs))
        assertNull(resolve(AgentRuntimeModelTarget.CLOUD, RemoteModelSelectionKeys(), configs))
    }

    private fun resolve(
        target: AgentRuntimeModelTarget,
        keys: RemoteModelSelectionKeys,
        configs: RemoteModelConfigs,
    ) = RemoteModelSelectionResolver.resolve(target, keys, configs)

    private fun config(id: String, cloudAllowed: Boolean = true) = RemoteModelConfig(
        modelId = id,
        providerId = "p",
        baseUrl = "https://example.com/v1/",
        apiKey = "key",
        cloudAgentAllowed = cloudAllowed,
    )

    private fun configs(vararg configs: RemoteModelConfig) = RemoteModelConfigs(configs.toList())
}
