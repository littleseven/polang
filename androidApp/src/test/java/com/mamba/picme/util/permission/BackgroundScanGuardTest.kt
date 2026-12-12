package com.mamba.picme.util.permission

import com.mamba.picme.util.permission.BackgroundScanGuard.IssueType
import com.mamba.picme.util.permission.BackgroundScanGuard.evaluate
import com.mamba.picme.util.permission.BackgroundScanGuard.filterUnacknowledged
import com.mamba.picme.util.permission.BackgroundScanGuard.isRowResolved
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundScanGuardTest {

    @Test
    fun `evaluate returns ordered issues for all battery, notification, and MIUI combinations`() {
        val cases = listOf(
            Triple(true, true, false) to emptyList(),
            Triple(false, true, false) to listOf(IssueType.BATTERY_OPTIMIZATION),
            Triple(true, false, false) to listOf(IssueType.NOTIFICATIONS),
            Triple(true, true, true) to listOf(IssueType.MIUI_AUTOSTART),
            Triple(false, false, true) to listOf(
                IssueType.BATTERY_OPTIMIZATION,
                IssueType.NOTIFICATIONS,
                IssueType.MIUI_AUTOSTART
            )
        )
        for ((flags, expected) in cases) {
            val (batteryOk, notificationsOk, isMiui) = flags
            assertEquals(
                "batteryOk=$batteryOk notificationsOk=$notificationsOk isMiui=$isMiui",
                expected,
                evaluate(batteryOk = batteryOk, notificationsOk = notificationsOk, isMiui = isMiui)
            )
        }
    }

    @Test
    fun `isRowResolved uses system state for battery and notifications and visited flag for MIUI`() {
        val cases = listOf(
            Triple(IssueType.BATTERY_OPTIMIZATION, true, false) to false,
            Triple(IssueType.BATTERY_OPTIMIZATION, false, false) to true,
            Triple(IssueType.NOTIFICATIONS, false, false) to true,
            Triple(IssueType.NOTIFICATIONS, true, true) to false,
            Triple(IssueType.MIUI_AUTOSTART, true, false) to false,
            Triple(IssueType.MIUI_AUTOSTART, true, true) to true
        )
        for ((input, expected) in cases) {
            val (type, stillMissing, visited) = input
            assertEquals(
                "type=$type stillMissing=$stillMissing visited=$visited",
                expected,
                isRowResolved(type, stillMissing = stillMissing, visited = visited)
            )
        }
    }

    @Test
    fun `filterUnacknowledged removes acknowledged issues while preserving order`() {
        val all = listOf(IssueType.BATTERY_OPTIMIZATION, IssueType.NOTIFICATIONS, IssueType.MIUI_AUTOSTART)
        assertEquals(all, filterUnacknowledged(all, acknowledged = emptySet()))
        assertEquals(
            listOf(IssueType.MIUI_AUTOSTART),
            filterUnacknowledged(all, acknowledged = setOf(IssueType.BATTERY_OPTIMIZATION, IssueType.NOTIFICATIONS))
        )
        assertEquals(emptyList<IssueType>(), filterUnacknowledged(all, acknowledged = all.toSet()))
    }
}
