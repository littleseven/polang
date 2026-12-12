package com.mamba.picme.domain.trash

import org.junit.Assert.assertEquals
import org.junit.Test

class TrashPlatformTest {

    @Test
    fun `TrashPlatform capabilities match Android SDK tiers`() {
        data class Expected(val direct: Boolean, val sequential: Boolean, val trashReq: Boolean, val recoverable: Boolean)

        val cases = listOf(
            24 to Expected(direct = true, sequential = false, trashReq = false, recoverable = false),
            28 to Expected(direct = true, sequential = false, trashReq = false, recoverable = false),
            29 to Expected(direct = false, sequential = true, trashReq = false, recoverable = false),
            30 to Expected(direct = false, sequential = false, trashReq = true, recoverable = true),
            31 to Expected(direct = false, sequential = false, trashReq = true, recoverable = true),
            36 to Expected(direct = false, sequential = false, trashReq = true, recoverable = true),
        )
        for ((sdk, exp) in cases) {
            val p = TrashPlatform(sdk)
            assertEquals("sdk=$sdk direct", exp.direct, p.directDeleteOnly)
            assertEquals("sdk=$sdk sequential", exp.sequential, p.needsSequentialConsent)
            assertEquals("sdk=$sdk trashReq", exp.trashReq, p.supportsTrashRequest)
            assertEquals("sdk=$sdk recoverable", exp.recoverable, p.recoverable)
        }
    }
}
