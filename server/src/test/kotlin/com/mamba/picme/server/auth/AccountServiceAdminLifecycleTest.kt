package com.mamba.picme.server.auth

import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.LlmCallLogs
import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.SqlExpressionBuilder
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AccountServiceAdminLifecycleTest {

    private fun seedAccount(email: String = "admin-test@example.com"): Pair<Int, String> {
        TestDb.init(Accounts, LlmCallLogs)
        return transaction(Db.instance) {
            Accounts.insert {
                it[Accounts.email] = email
                it[tokenHash] = "hash-$email"
                it[tokenPlain] = "plain-token"
                it[status] = "active"
                it[llmCallsUsed] = 0
                it[llmCallsLimit] = 100
                it[createdAt] = 1_700_000_000_000L
            }
            val id = Accounts.selectAll().single()[Accounts.id]
            LlmCallLogs.insert {
                it[accountId] = id
                it[model] = "gpt-4o"
                it[provider] = "CLOUDFLARE"
                it[totalTokens] = 10
                it[costCny] = 0.1
                it[respBytes] = 50
                it[status] = "ok"
                it[createdAt] = 1_700_000_001_000L
            }
            id to email
        }
    }

    @Test
    fun `setStatus revokes, unrevokes, and rejects unchanged, missing, or invalid status`() = runBlocking {
        val (id, _) = seedAccount()
        assertFalse(AccountService.setStatus(id, "active"))
        assertFalse(AccountService.setStatus(9999, "revoked"))

        assertTrue(AccountService.setStatus(id, "revoked"))
        assertEquals("revoked", transaction(Db.instance) { Accounts.selectAll().where { Accounts.id eq id }.single()[Accounts.status] })
        assertTrue(AccountService.setStatus(id, "active"))
        assertEquals("active", transaction(Db.instance) { Accounts.selectAll().where { Accounts.id eq id }.single()[Accounts.status] })

        try {
            AccountService.setStatus(id, "deleted")
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `adminSoftDelete anonymizes account, deletes call logs, and rejects repeated or missing`() = runBlocking {
        val (id, email) = seedAccount()
        assertTrue(AccountService.adminSoftDelete(id))

        transaction(Db.instance) {
            val acc = Accounts.selectAll().where { Accounts.id eq id }.single()
            assertEquals("deleted", acc[Accounts.status])
            assertTrue(acc[Accounts.email].startsWith("deleted_${id}__$email"))
            assertEquals("", acc[Accounts.tokenPlain])
            assertTrue(acc[Accounts.deletedAt] != null && acc[Accounts.deletedAt]!! > 0)
            assertEquals(0L, LlmCallLogs.selectAll().where { LlmCallLogs.accountId eq id }.count())
        }

        assertFalse(AccountService.adminSoftDelete(id))
        assertFalse(AccountService.adminSoftDelete(9999))
    }

    @Test
    fun `purgeAccount removes account and call logs immediately and returns false for missing`() = runBlocking {
        val (id, _) = seedAccount()
        assertFalse(AccountService.purgeAccount(9999))
        assertTrue(AccountService.purgeAccount(id))
        transaction(Db.instance) {
            assertNull(Accounts.selectAll().where { Accounts.id eq id }.firstOrNull())
            assertEquals(0L, LlmCallLogs.selectAll().where { LlmCallLogs.accountId eq id }.count())
        }
    }

    @Test
    fun `resetQuota and setLimit update quota safely and reject negative or missing`() = runBlocking {
        val (id, _) = seedAccount()
        transaction(Db.instance) {
            Accounts.update({ Accounts.id eq id }) {
                with(SqlExpressionBuilder) { it[llmCallsUsed] = llmCallsUsed + 30 }
            }
        }
        assertFalse(AccountService.resetQuota(9999))
        assertTrue(AccountService.resetQuota(id))
        transaction(Db.instance) {
            val acc = Accounts.selectAll().where { Accounts.id eq id }.single()
            assertEquals(0, acc[Accounts.llmCallsUsed])
            assertEquals(100, acc[Accounts.llmCallsLimit])
            assertEquals(1L, LlmCallLogs.selectAll().where { LlmCallLogs.accountId eq id }.count())
        }

        assertTrue(AccountService.setLimit(id, 500))
        assertEquals(500, transaction(Db.instance) { Accounts.selectAll().where { Accounts.id eq id }.single()[Accounts.llmCallsLimit] })

        try {
            AccountService.setLimit(id, -1)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
