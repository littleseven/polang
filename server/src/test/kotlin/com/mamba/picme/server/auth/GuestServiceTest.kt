package com.mamba.picme.server.auth

import com.mamba.picme.server.db.AnonymousDevices
import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestServiceTest {

    private val limit = 3

    @Test
    fun `quota increments up to limit, isolates devices, and reverts safely`() = runBlocking {
        TestDb.init(AnonymousDevices)
        val first = GuestService.checkAndIncrementQuota("dev-a", limit)
        assertTrue(first.allowed)
        assertEquals(2, first.remaining)

        repeat(limit - 1) { assertTrue(GuestService.checkAndIncrementQuota("dev-a", limit).allowed) }
        val blocked = GuestService.checkAndIncrementQuota("dev-a", limit)
        assertFalse(blocked.allowed)
        assertEquals(0, blocked.remaining)

        // Independent device unaffected
        assertTrue(GuestService.checkAndIncrementQuota("dev-b", limit).allowed)

        // Revert decrements; unknown device is no-op
        GuestService.revertQuota("dev-b")
        val usedB = transaction {
            AnonymousDevices.selectAll().where { AnonymousDevices.deviceId eq "dev-b" }.single()[AnonymousDevices.llmCallsUsed]
        }
        assertEquals(0, usedB)
        GuestService.revertQuota("never-seen")
        assertEquals(2L, transaction { AnonymousDevices.selectAll().count() })
    }

    @Test
    fun `deleteById and resetQuota manage rows and ignore unknown ids`() = runBlocking {
        TestDb.init(AnonymousDevices)
        val id = transaction {
            AnonymousDevices.insert {
                it[deviceId] = "dev-reset-id-1234"
                it[llmCallsUsed] = 42
                it[createdAt] = 1_000L
                it[lastSeenAt] = 2_000L
            } get AnonymousDevices.id
        }
        GuestService.resetQuota(id)
        assertEquals(0, transaction { AnonymousDevices.selectAll().single()[AnonymousDevices.llmCallsUsed] })
        GuestService.resetQuota(9999)

        GuestService.deleteById(id)
        assertEquals(0L, transaction { AnonymousDevices.selectAll().count() })
        GuestService.deleteById(999)
    }

    @Test
    fun `platform backfills null rows even when exhausted without overwriting existing`() = runBlocking {
        TestDb.init(AnonymousDevices)
        GuestService.checkAndIncrementQuota("dev-p1", limit)
        assertEquals(null, transaction { AnonymousDevices.selectAll().where { AnonymousDevices.deviceId eq "dev-p1" }.single()[AnonymousDevices.platform] })
        GuestService.checkAndIncrementQuota("dev-p1", limit, "android")
        assertEquals("android", transaction { AnonymousDevices.selectAll().where { AnonymousDevices.deviceId eq "dev-p1" }.single()[AnonymousDevices.platform] })

        GuestService.checkAndIncrementQuota("dev-p2", limit, "ios")
        GuestService.checkAndIncrementQuota("dev-p2", limit, "android")
        assertEquals("ios", transaction { AnonymousDevices.selectAll().where { AnonymousDevices.deviceId eq "dev-p2" }.single()[AnonymousDevices.platform] })

        repeat(limit) { GuestService.checkAndIncrementQuota("dev-p3", limit) }
        assertFalse(GuestService.checkAndIncrementQuota("dev-p3", limit, "android").allowed)
        assertEquals("android", transaction { AnonymousDevices.selectAll().where { AnonymousDevices.deviceId eq "dev-p3" }.single()[AnonymousDevices.platform] })
    }
}
