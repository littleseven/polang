package com.mamba.picme.server.agent

import com.mamba.picme.server.llm.AuthStyle
import com.mamba.picme.server.llm.ChannelConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentTargetResolverTest {

    @Test
    fun `splitEndpoint, fromChannel, and byok produce Koog-ready origin and path`() {
        val cases = listOf(
            "https://api.deepseek.com/v1/chat/completions" to ("https://api.deepseek.com" to "v1/chat/completions"),
            "https://api.deepseek.com/v1" to ("https://api.deepseek.com" to "v1/chat/completions"),
            "https://api.deepseek.com/v1/" to ("https://api.deepseek.com" to "v1/chat/completions"),
            "https://api.deepseek.com" to ("https://api.deepseek.com" to "v1/chat/completions"),
            "https://gateway.ai.cloudflare.com/v1/abc123/picme/compat/chat/completions" to
                ("https://gateway.ai.cloudflare.com" to "v1/abc123/picme/compat/chat/completions"),
            "https://open.bigmodel.cn/api/paas/v4/chat/completions" to
                ("https://open.bigmodel.cn" to "api/paas/v4/chat/completions"),
        )
        cases.forEach { (url, expected) ->
            assertEquals("url=$url", expected, AgentTargetResolver.splitEndpoint(url))
        }

        val channel = ChannelConfig(
            3, "DeepSeek 直连", "direct", "https://api.deepseek.com/v1/chat/completions",
            AuthStyle.BEARER, "tok-abc", emptyMap(), "deepseek-v4-flash",
        )
        val chTarget = AgentTargetResolver.fromChannel(channel, "any-model")!!
        assertEquals("https://api.deepseek.com", chTarget.baseUrl)
        assertEquals("v1/chat/completions", chTarget.chatCompletionsPath)
        assertEquals("deepseek-v4-flash", chTarget.model)

        val byokTarget = AgentTargetResolver.byok("user-key", "https://api.moonshot.cn/v1", "kimi-k2.7")
        assertEquals("https://api.moonshot.cn", byokTarget.baseUrl)
        assertEquals("v1/chat/completions", byokTarget.chatCompletionsPath)
    }
}
