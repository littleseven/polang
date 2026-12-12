package com.mamba.picme.server.auth

import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.AiEngineerWhitelists
import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEngineerWhitelistServiceTest {

    @Test
    fun `allow, revoke, case-insensitivity, and reverse-chronological list`() = runBlocking {
        TestDb.init(Accounts, AiEngineerWhitelists)
        assertFalse(AiEngineerWhitelistService.isAllowed("a@x.com"))
        assertFalse(AiEngineerWhitelistService.revoke("a@x.com"))

        assertTrue(AiEngineerWhitelistService.allow("B@X.COM"))
        assertFalse(AiEngineerWhitelistService.allow("b@x.com"))
        assertTrue(AiEngineerWhitelistService.isAllowed("b@x.com"))
        assertTrue(AiEngineerWhitelistService.isAllowed("B@X.COM"))

        Thread.sleep(10)
        assertTrue(AiEngineerWhitelistService.allow("a@x.com"))
        assertEquals(listOf("a@x.com", "b@x.com"), AiEngineerWhitelistService.list().map { it.email })

        assertTrue(AiEngineerWhitelistService.revoke("A@X.COM"))
        assertFalse(AiEngineerWhitelistService.isAllowed("a@x.com"))
    }

    @Test
    fun `isAllowedByTokenHash checks account existence and whitelist membership`() = runBlocking {
        TestDb.init(Accounts, AiEngineerWhitelists)
        assertFalse(AiEngineerWhitelistService.isAllowedByTokenHash("no-such-hash"))

        val token = AccountService.createOrRefresh("a@x.com", 100).token
        val hash = AccountService.sha256(token)
        assertFalse(AiEngineerWhitelistService.isAllowedByTokenHash(hash))

        AiEngineerWhitelistService.allow("a@x.com")
        assertTrue(AiEngineerWhitelistService.isAllowedByTokenHash(hash))
    }
}
