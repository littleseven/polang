package com.mamba.picme.features.cloudagent

import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAgentByokConsentTest {

    private val byokConfig = RemoteModelConfig(
        modelId = "kimi-k2.6",
        providerId = "kimi-official",
        apiKey = "sk-user-key",
        baseUrl = "https://api.moonshot.cn/v1/",
    )

    @Test
    fun `channel resolver enforces gateway fallback and BYOK consent gating`() {
        assertEquals(CloudAgentChannelChoice.Gateway, CloudAgentChannelResolver.resolve(null, consent = false))
        assertEquals(CloudAgentChannelChoice.Gateway, CloudAgentChannelResolver.resolve(null, consent = true))
        assertEquals(CloudAgentChannelChoice.Gateway, CloudAgentChannelResolver.resolve(byokConfig.copy(apiKey = ""), consent = false))

        assertEquals(CloudAgentChannelChoice.NeedConsent, CloudAgentChannelResolver.resolve(byokConfig, consent = false))
        val choice = CloudAgentChannelResolver.resolve(byokConfig, consent = true)
        assertTrue(choice is CloudAgentChannelChoice.Byok)
        val byok = choice as CloudAgentChannelChoice.Byok
        assertEquals("kimi-k2.6", byok.model)
        assertEquals("https://api.moonshot.cn/v1/", byok.baseUrl)
        assertEquals("sk-user-key", byok.apiKey)

        val legacyLocalOnly = byokConfig.copy(cloudAgentAllowed = false)
        assertEquals(CloudAgentChannelChoice.NeedConsent, CloudAgentChannelResolver.resolve(legacyLocalOnly, consent = false))
        assertTrue(CloudAgentChannelResolver.resolve(legacyLocalOnly, consent = true) is CloudAgentChannelChoice.Byok)
    }
}
