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
    fun `parses standard and local only plan providers`() {
        val catalog = ByokCatalogCodec.parse(catalogJson())

        assertEquals(1, catalog.schemaVersion)
        assertEquals("rev-1", catalog.revision)
        assertEquals(2, catalog.providers.size)
        assertEquals(RemotePlanKind.STANDARD, catalog.providers[0].planKind)
        assertTrue(catalog.providers[0].cloudAgentAllowed)
        assertEquals(RemotePlanKind.TOKEN_PLAN, catalog.providers[1].planKind)
        assertEquals(false, catalog.providers[1].cloudAgentAllowed)
    }

    @Test
    fun `drops unsupported providers and rejects empty result`() {
        val json = catalogJson().replace("\"OPENAI\"", "\"GEMINI_NATIVE\"")
        assertNull(ByokCatalogCodec.parseOrNull(json))
    }

    @Test
    fun `rejects unsupported schema`() {
        assertFails { ByokCatalogCodec.parse(catalogJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2")) }
    }

    @Test
    fun `drops non https providers and duplicate models`() {
        val json = catalogJson()
            .replace("https://open.bigmodel.cn/api/paas/v4/", "http://open.bigmodel.cn/api/paas/v4/")
            .replace("\"glm-5.4\",\"glm-5.3\"", "\"glm-5.4\",\"glm-5.4\"")
        val catalog = ByokCatalogCodec.parseOrNull(json)
        assertEquals(1, catalog?.providers?.size)
        assertEquals("minimax-token-plan", catalog?.providers?.single()?.providerId)
    }

    @Test
    fun `bundled snapshot contains glm gemini and domestic plans`() {
        val ids = RemoteModelConfig.PROVIDERS.map { it.providerId }
        assertTrue("zhipu-glm" in ids)
        assertTrue("google-gemini" in ids)
        assertTrue("zhipu-glm-coding" in ids)
        assertTrue("kimi-code-plan" in ids)
        assertTrue("aliyun-token-plan" in ids)
        assertTrue("aliyun-coding-plan" in ids)
        assertTrue("volcengine-ark-coding" in ids)
        assertTrue("baidu-qianfan-token-plan" in ids)
        assertTrue("tencent-tokenhub-coding" in ids)
        assertTrue("minimax-token-plan" in ids)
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
