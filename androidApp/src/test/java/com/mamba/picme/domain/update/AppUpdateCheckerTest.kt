package com.mamba.picme.domain.update

import org.junit.Assert.assertEquals
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun `isUpdateAvailable handles higher, lower, equal, and republished remote builds`() {
        val cases = listOf(
            "higher version" to (Triple(RemoteBuild(10042, "2026-09-29 12:00"), 10041L, null) to true),
            "lower version" to (Triple(RemoteBuild(10040, "2026-09-29 12:00"), 10041L, null) to false),
            "equal without prior OTA" to (Triple(RemoteBuild(10041, "2026-09-29 12:00"), 10041L, null) to false),
            "equal republished" to (Triple(RemoteBuild(10041, "2026-09-29 13:00"), 10041L, "10041@2026-09-29 12:00") to true),
            "equal same build installed" to (Triple(RemoteBuild(10041, "2026-09-29 12:00"), 10041L, "10041@2026-09-29 12:00") to false),
        )
        for ((name, pair) in cases) {
            val (remote, current, key) = pair.first
            assertEquals(name, pair.second, AppUpdateChecker.isUpdateAvailable(remote, current, key))
        }
    }

    @Test
    fun `isSelfUpdateAllowed blocks Play Store and allows sideload or OEM installers`() {
        val cases = listOf(
            "com.android.vending" to false,
            null to true,
            "com.android.packageinstaller" to true,
            "com.miui.packageinstaller" to true,
        )
        for ((installer, expected) in cases) {
            assertEquals("installer=$installer", expected, AppUpdateChecker.isSelfUpdateAllowed(installer))
        }
    }
}
