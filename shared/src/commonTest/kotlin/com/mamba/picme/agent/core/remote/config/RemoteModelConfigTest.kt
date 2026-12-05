package com.mamba.picme.agent.core.remote.config

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class RemoteModelConfigTest {

    @Test
    fun `picme server default model is deepseek-v4-flash`() {
        // 打底远程模型须与服务端 DeepSeek 直连渠道原生模型名一致，
        // 避免端上发 deepseek-v4-flash-202605 再经服务端 default_model 兜底回落。
        assertEquals("deepseek-v4-flash", RemoteModelConfig.PICME_SERVER_DEFAULT.modelId)
    }

    @Test
    fun `cloud agent allowance survives json round trip and defaults true for legacy`() {
        val localOnly = RemoteModelConfig(
            modelId = "MiniMax-M4",
            providerId = "minimax-token-plan",
            baseUrl = "https://api.minimax.cn/v1/",
            apiKey = "secret",
            cloudAgentAllowed = false,
        )
        val encoded = RemoteModelConfigs.toJson(RemoteModelConfigs(listOf(localOnly)))
        val decoded = RemoteModelConfigs.fromJson(encoded).configs.single()
        assertFalse(decoded.cloudAgentAllowed)

        val legacy = encoded.replace(",\"cloudAgentAllowed\":false", "")
        assertTrue(RemoteModelConfigs.fromJson(legacy).configs.single().cloudAgentAllowed)
    }
}
