package com.mamba.picme.server.llm

import com.mamba.picme.server.db.LlmChannels
import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChannelRepositoryTest {

    private fun input(name: String = "C1", enabled: Boolean = true) = ChannelInput(
        name = name, kind = "direct", baseUrl = "https://example.com/chat",
        authStyle = "bearer", apiToken = "tok-123456",
        modelMap = mapOf("deepseek-chat" to "glm-5.2"), enabled = enabled,
        defaultModel = "deepseek-v4-flash",
    )

    @Before
    fun setUp() {
        TestDb.init(LlmChannels)
    }

    @Test
    fun `crud creates, updates token, defaultModel, balanceUrl, and deletes non-active`() = runBlocking {
        val id = ChannelRepository.create(input().copy(balanceUrl = "https://api.deepseek.com/user/balance"))
        val rows = ChannelRepository.list()
        assertEquals(1, rows.size)
        assertEquals("tok-••••3456", rows[0].apiTokenMasked)
        assertEquals("deepseek-v4-flash", ChannelRepository.get(id)!!.defaultModel)
        assertEquals("https://api.deepseek.com/user/balance", ChannelRepository.get(id)!!.balanceUrl)

        // Empty token keeps original; non-empty overwrites
        ChannelRepository.update(id, input(name = "C2").copy(apiToken = "", defaultModel = "glm-5.2", balanceUrl = ""))
        assertEquals("C2", ChannelRepository.get(id)!!.name)
        assertEquals("tok-••••3456", ChannelRepository.get(id)!!.apiTokenMasked)
        assertEquals("glm-5.2", ChannelRepository.get(id)!!.defaultModel)
        assertEquals("", ChannelRepository.get(id)!!.balanceUrl)

        ChannelRepository.update(id, input().copy(apiToken = "new-tok-9999", defaultModel = ""))
        assertEquals("new-••••9999", ChannelRepository.get(id)!!.apiTokenMasked)
        assertEquals("", ChannelRepository.get(id)!!.defaultModel)

        assertTrue(ChannelRepository.delete(id))
        assertTrue(ChannelRepository.list().isEmpty())
    }

    @Test
    fun `active and enabled state enforces single active, rejects disabled or active delete, and loads active`() = runBlocking {
        val a = ChannelRepository.create(input("A"))
        val b = ChannelRepository.create(input("B"))
        val disabled = ChannelRepository.create(input("OFF", enabled = false))

        assertNull(ChannelRepository.loadActive())
        assertFalse(ChannelRepository.setActive(disabled))
        assertFalse(ChannelRepository.get(disabled)!!.isActive)

        ChannelRepository.setActive(a)
        assertTrue(ChannelRepository.get(a)!!.isActive)
        assertFalse(ChannelRepository.get(b)!!.isActive)
        assertFalse(ChannelRepository.delete(a))

        val activeCfg = ChannelRepository.loadActive()!!
        assertEquals("A", activeCfg.name)
        assertEquals("tok-123456", activeCfg.apiToken)
        assertEquals(AuthStyle.BEARER, activeCfg.authStyle)

        ChannelRepository.setActive(b)
        assertFalse(ChannelRepository.get(a)!!.isActive)
        assertTrue(ChannelRepository.get(b)!!.isActive)

        ChannelRepository.setEnabled(b, false)
        assertFalse(ChannelRepository.get(b)!!.enabled)
        assertFalse(ChannelRepository.get(b)!!.isActive)
    }

    @Test
    fun `balanceConfig and balance cache read and write per channel`() = runBlocking {
        assertNull(ChannelRepository.balanceConfig(9999))
        val id = ChannelRepository.create(input().copy(apiToken = "sk-bal-1234"))
        val cfg = ChannelRepository.balanceConfig(id)
        assertNotNull(cfg)
        assertEquals("sk-bal-1234", cfg!!.apiToken)
        assertEquals(AuthStyle.BEARER, cfg.authStyle)

        ChannelRepository.saveBalanceCache(id, """{"x":1}""", 1_700_000_000_000L)
        val cached = ChannelRepository.cachedBalance(id)
        assertEquals("""{"x":1}""", cached?.json)
        assertEquals(1_700_000_000_000L, cached?.checkedAt)
    }
}
