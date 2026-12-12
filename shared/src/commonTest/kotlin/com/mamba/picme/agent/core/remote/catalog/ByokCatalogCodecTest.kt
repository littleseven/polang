package com.mamba.picme.agent.core.remote.catalog

import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.agent.core.remote.config.RemotePlanKind
import com.mamba.picme.agent.core.remote.config.RemoteProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ByokCatalogCodecTest {

    @Test
    fun `parse validates schema protocol https and bundled snapshot contains expected providers`() {
        val catalog = ByokCatalogCodec.parse(catalogJson())
        assertEquals(1, catalog.schemaVersion)
        assertEquals("rev-1", catalog.revision)
        assertEquals(2, catalog.providers.size)
        assertEquals(RemotePlanKind.STANDARD, catalog.providers[0].planKind)
        assertTrue(catalog.providers[0].cloudAgentAllowed)
        assertEquals(RemotePlanKind.TOKEN_PLAN, catalog.providers[1].planKind)
        assertEquals(false, catalog.providers[1].cloudAgentAllowed)

        assertNull(ByokCatalogCodec.parseOrNull(catalogJson().replace("\"OPENAI\"", "\"GEMINI_NATIVE\"")))
        assertFails { ByokCatalogCodec.parse(catalogJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2")) }

        val nonHttps = catalogJson()
            .replace("https://open.bigmodel.cn/api/paas/v4/", "http://open.bigmodel.cn/api/paas/v4/")
            .replace("\"glm-5.4\",\"glm-5.3\"", "\"glm-5.4\",\"glm-5.4\"")
        val filtered = ByokCatalogCodec.parseOrNull(nonHttps)
        assertEquals(1, filtered?.providers?.size)
        assertEquals("minimax-token-plan", filtered?.providers?.single()?.providerId)

        val ids = RemoteModelConfig.PROVIDERS.map { it.providerId }
        listOf(
            "zhipu-glm", "google-gemini", "zhipu-glm-coding", "kimi-code-plan",
            "aliyun-token-plan", "aliyun-coding-plan", "volcengine-ark-coding",
            "baidu-qianfan-token-plan", "tencent-tokenhub-coding", "minimax-token-plan",
        ).forEach { assertTrue(it in ids, "missing provider $it") }
        assertEquals(RemoteProtocol.OPENAI, RemoteModelConfig.getProvider("google-gemini")?.protocol)
    }

    private fun catalogJson(): String = """
        {
          "schemaVersion":1,
          "revision":"rev-1",
          "providers":[
            {
              "providerId":"zhipu-glm",
              "displayName":"智谱 GLM",
              "baseUrl":"https://open.bigmodel.cn/api/paas/v4/",
              "protocol":"OPENAI",
              "models":["glm-5.4","glm-5.3"],
              "isVisible":true,
              "apiKeyUrl":"https://open.bigmodel.cn/"
            },
            {
              "providerId":"minimax-token-plan",
              "displayName":"MiniMax Token Plan",
              "baseUrl":"https://api.minimax.cn/v1/",
              "protocol":"OPENAI",
              "planKind":"TOKEN_PLAN",
              "cloudAgentAllowed":false,
              "models":["MiniMax-M4"],
              "isVisible":true,
              "apiKeyUrl":"https://platform.minimaxi.com/"
            }
          ]
        }
    """.trimIndent()
}
