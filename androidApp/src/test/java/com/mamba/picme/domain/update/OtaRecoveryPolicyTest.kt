package com.mamba.picme.domain.update

import org.junit.Assert.assertEquals
import org.junit.Test

class OtaRecoveryPolicyTest {

    private val pending = OtaPendingDownload(downloadId = 42L, versionCode = 10047L, updatedAt = "2026-10-05 12:00:00")

    @Test
    fun `decide routes new-version download states and missing pending or dmStatus`() {
        val cases = listOf(
            Triple(null as OtaPendingDownload?, null as OtaDmStatus?, OtaRecoveryAction.ProceedCheck),
            Triple(pending, null, OtaRecoveryAction.ProceedCheck),
            Triple(pending, OtaDmStatus.Running(0.5f), OtaRecoveryAction.StaySilent),
            Triple(pending, OtaDmStatus.Successful, OtaRecoveryAction.OfferInstall(10047L)),
            Triple(pending, OtaDmStatus.Failed("reason=1000"), OtaRecoveryAction.OfferRetry("reason=1000")),
            Triple(pending, OtaDmStatus.Missing, OtaRecoveryAction.DiscardStale),
        )
        for ((p, dmStatus, expected) in cases) {
            assertEquals(
                "pending=$p dmStatus=$dmStatus",
                expected,
                OtaRecoveryPolicy.decide(10046L, null, p, dmStatus),
            )
        }
    }

    @Test
    fun `decide distinguishes stale installed builds from same-version republishes`() {
        data class Case(
            val installedVersionCode: Long,
            val installedRemoteKey: String?,
            val dmStatus: OtaDmStatus,
            val expected: OtaRecoveryAction,
        )

        val cases = listOf(
            Case(10047L, "10047@2026-10-05 12:00:00", OtaDmStatus.Successful, OtaRecoveryAction.DiscardStale),
            Case(10047L, "10047@2026-10-05 12:00:00", OtaDmStatus.Running(0.5f), OtaRecoveryAction.DiscardStale),
            Case(10047L, "10047@2026-10-06 00:00:00", OtaDmStatus.Running(0.5f), OtaRecoveryAction.StaySilent),
            Case(10047L, "10047@2026-10-06 00:00:00", OtaDmStatus.Successful, OtaRecoveryAction.OfferInstall(10047L)),
            Case(10048L, null, OtaDmStatus.Successful, OtaRecoveryAction.DiscardStale),
        )
        for (c in cases) {
            assertEquals(
                c.toString(),
                c.expected,
                OtaRecoveryPolicy.decide(c.installedVersionCode, c.installedRemoteKey, pending, c.dmStatus),
            )
        }
    }
}
