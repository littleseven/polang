package com.mamba.picme.domain.agent.remote

import com.mamba.picme.domain.model.RemoteChannelType
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelActivationResolverTest {

    @Test
    fun `resolve activates Feishu or Telegram only with required credentials and falls back to None`() {
        data class Case(
            val name: String,
            val type: RemoteChannelType,
            val appId: String,
            val secret: String,
            val token: String,
            val chatId: String,
            val expected: ChannelActivation,
        )

        val cases = listOf(
            Case("none type", RemoteChannelType.NONE, "id", "secret", "token", "chat", ChannelActivation.None),
            Case("feishu valid", RemoteChannelType.FEISHU, "id", "secret", "token", "chat", ChannelActivation.Feishu("id", "secret")),
            Case("feishu blank secret", RemoteChannelType.FEISHU, "id", "   ", "token", "chat", ChannelActivation.None),
            Case("feishu empty id", RemoteChannelType.FEISHU, "", "secret", "token", "chat", ChannelActivation.None),
            Case("telegram valid without chatId", RemoteChannelType.TELEGRAM, "id", "secret", "token", "", ChannelActivation.Telegram("token", "")),
            Case("telegram blank token", RemoteChannelType.TELEGRAM, "id", "secret", "  ", "chat", ChannelActivation.None),
        )
        for (c in cases) {
            assertEquals(c.name, c.expected, ChannelActivationResolver.resolve(c.type, c.appId, c.secret, c.token, c.chatId))
        }
    }
}
