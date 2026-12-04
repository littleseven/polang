package com.mamba.picme.server.auth

import com.mamba.picme.server.db.AccountTokens
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.Migrations
import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * 多设备登录（account_token，2026-12-04）：
 * 每设备一条 token 并存不互踢；额度账号级共享；重登录不重置额度；
 * 软删/物理清理级联失效全部设备 token；存量单槽 token 回填无感升级。
 */
class AccountServiceMultiTokenTest {

    @Test
    fun `two devices hold independent tokens and both validate`() = runBlocking {
        TestDb.init(Accounts)
        val a = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-a", platform = "android")
        val b = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-b", platform = "ios")

        assertTrue(a.token != b.token)
        assertTrue(AccountService.validateToken(a.token).valid)
        assertTrue(AccountService.validateToken(b.token).valid)
        assertEquals(1L, transaction(Db.instance) { Accounts.selectAll().count() })
        assertEquals(2L, transaction(Db.instance) { AccountTokens.selectAll().count() })
        // 两设备共享账号级额度视图
        assertEquals(AccountService.getQuota(AccountService.sha256(a.token)),
            AccountService.getQuota(AccountService.sha256(b.token)))
    }

    @Test
    fun `re-login on same device replaces old token but keeps other devices`() = runBlocking {
        TestDb.init(Accounts)
        val a1 = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-a")
        val b = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-b")
        val a2 = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-a")

        assertFalse(AccountService.validateToken(a1.token).valid)
        assertTrue(AccountService.validateToken(a2.token).valid)
        assertTrue(AccountService.validateToken(b.token).valid)
        // 每设备至多一行：dev-a 旧行已删
        assertEquals(2L, transaction(Db.instance) { AccountTokens.selectAll().count() })
    }

    @Test
    fun `re-login does not reset used quota nor overwrite limit`() = runBlocking {
        TestDb.init(Accounts)
        val a = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-a")
        val hash = AccountService.sha256(a.token)
        repeat(5) { assertTrue(AccountService.checkAndIncrementQuota(hash)) }
        // 管理员手工提额
        val id = AccountService.idForTokenHash(hash)!!
        assertTrue(AccountService.setLimit(id, 5000))

        val b = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-b")

        assertEquals(5, b.llmCallsUsed)
        assertEquals(5000, b.llmCallsLimit)
        val quota = AccountService.getQuota(AccountService.sha256(b.token))!!
        assertEquals(5, quota.llmCallsUsed)
        assertEquals(5000, quota.llmCallsLimit)
    }

    @Test
    fun `resetQuota flag only resets used for review account path`() = runBlocking {
        TestDb.init(Accounts)
        val a = AccountService.createOrRefresh("review@example.com", 100, deviceId = "dev-a")
        repeat(3) { AccountService.checkAndIncrementQuota(AccountService.sha256(a.token)) }

        val b = AccountService.createOrRefresh("review@example.com", 100, deviceId = "dev-b", resetQuota = true)

        assertEquals(0, b.llmCallsUsed)
        assertEquals(100, b.llmCallsLimit)
    }

    @Test
    fun `legacy single-slot token without account_token row still validates via fallback`() = runBlocking {
        TestDb.init(Accounts)
        val token = AccountService.generateToken()
        val hash = AccountService.sha256(token)
        val now = Instant.now().toEpochMilli()
        transaction(Db.instance) {
            Accounts.insert {
                it[email] = "legacy@example.com"
                it[tokenHash] = hash
                it[tokenPlain] = token
                it[status] = "active"
                it[llmCallsUsed] = 7
                it[llmCallsLimit] = 100
                it[createdAt] = now
            }
        }

        assertTrue(AccountService.validateToken(token).valid)
        assertEquals(7, AccountService.getQuota(hash)!!.llmCallsUsed)
        assertTrue(AccountService.checkAndIncrementQuota(hash))
        assertEquals(8, AccountService.getQuota(hash)!!.llmCallsUsed)
    }

    @Test
    fun `soft delete invalidates all device tokens and removes token rows`() = runBlocking {
        TestDb.init(Accounts)
        val a = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-a")
        val b = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-b")

        assertTrue(AccountService.softDelete(AccountService.sha256(a.token)))

        assertFalse(AccountService.validateToken(a.token).valid)
        assertFalse(AccountService.validateToken(b.token).valid)
        assertEquals(0L, transaction(Db.instance) { AccountTokens.selectAll().count() })
    }

    @Test
    fun `backfill migrates legacy account token idempotently`() = runBlocking {
        TestDb.init(Accounts)
        val token = AccountService.generateToken()
        val hash = AccountService.sha256(token)
        val now = Instant.now().toEpochMilli()
        transaction(Db.instance) {
            Accounts.insert {
                it[email] = "old@example.com"
                it[tokenHash] = hash
                it[tokenPlain] = token
                it[status] = "active"
                it[llmCallsUsed] = 0
                it[llmCallsLimit] = 100
                it[createdAt] = now
            }
        }

        Migrations.backfillAccountTokens()
        Migrations.backfillAccountTokens()

        assertEquals(1L, transaction(Db.instance) { AccountTokens.selectAll().count() })
        val row = transaction(Db.instance) { AccountTokens.selectAll().single() }
        assertEquals(hash, row[AccountTokens.tokenHash])
        assertEquals(token, row[AccountTokens.tokenPlain])
        // 回填后鉴权走 account_token 主路
        assertTrue(AccountService.validateToken(token).valid)
    }

    @Test
    fun `touchLastPlatform backfills token row platform`() = runBlocking {
        TestDb.init(Accounts)
        val a = AccountService.createOrRefresh("u@example.com", 100, deviceId = "dev-a")
        val hash = AccountService.sha256(a.token)

        AccountService.touchLastPlatform(hash, "android")

        val row = transaction(Db.instance) { AccountTokens.selectAll().single() }
        assertEquals("android", row[AccountTokens.platform])
    }

    @Test
    fun `quota is shared across devices of the same account`() = runBlocking {
        TestDb.init(Accounts)
        val a = AccountService.createOrRefresh("u@example.com", 2, deviceId = "dev-a")
        val b = AccountService.createOrRefresh("u@example.com", 2, deviceId = "dev-b")

        assertTrue(AccountService.checkAndIncrementQuota(AccountService.sha256(a.token)))
        assertTrue(AccountService.checkAndIncrementQuota(AccountService.sha256(b.token)))
        // 账号级共享：第三刀无论哪个设备都被拦
        assertFalse(AccountService.checkAndIncrementQuota(AccountService.sha256(a.token)))
        assertFalse(AccountService.checkAndIncrementQuota(AccountService.sha256(b.token)))
        // 回退同样作用于账号级
        AccountService.revertQuota(AccountService.sha256(b.token))
        assertTrue(AccountService.checkAndIncrementQuota(AccountService.sha256(a.token)))
    }
}
