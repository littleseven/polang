package com.mamba.picme.domain.usertask

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserTaskMappingTest {

    @Test
    fun `能力集推导矩阵`() {
        assertEquals(setOf(UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskStatus.PENDING))
        assertEquals(setOf(UserTaskAction.PAUSE, UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskStatus.RUNNING))
        assertEquals(setOf(UserTaskAction.RESUME, UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskStatus.PAUSED))
        assertEquals(setOf(UserTaskAction.RETRY), UserTaskMapping.actionsFor(UserTaskStatus.FAILED))
        assertTrue(UserTaskMapping.actionsFor(UserTaskStatus.COMPLETED).isEmpty())
        assertTrue(UserTaskMapping.actionsFor(UserTaskStatus.CANCELLED).isEmpty())
    }

    @Test
    fun `活动态判据与 destination 推导`() {
        assertTrue(UserTaskMapping.isActive(UserTaskStatus.PENDING))
        assertTrue(UserTaskMapping.isActive(UserTaskStatus.RUNNING))
        assertTrue(UserTaskMapping.isActive(UserTaskStatus.PAUSED))
        assertFalse(UserTaskMapping.isActive(UserTaskStatus.COMPLETED))
        assertFalse(UserTaskMapping.isActive(UserTaskStatus.FAILED))
        assertFalse(UserTaskMapping.isActive(UserTaskStatus.CANCELLED))
        assertEquals(UserTaskDestination.TAG_SCAN_CONTROL, UserTaskMapping.destinationFor(UserTaskKind.TAG_SCAN))
        assertEquals(UserTaskDestination.MODEL_CENTER, UserTaskMapping.destinationFor(UserTaskKind.MODEL_DOWNLOAD))
        assertEquals(UserTaskDestination.ORGANIZE_HUB, UserTaskMapping.destinationFor(UserTaskKind.DEDUP_SCAN))
    }

    @Test
    fun `cleanup execute opens the plan page`() {
        assertEquals(UserTaskDestination.CLEANUP_PLAN, UserTaskMapping.destinationFor(UserTaskKind.CLEANUP_EXECUTE))
    }

    @Test
    fun `cleanup execute only supports cancel while active and retry after failure`() {
        assertEquals(setOf(UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.RUNNING))
        assertEquals(setOf(UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.PAUSED))
        assertEquals(setOf(UserTaskAction.RETRY), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.FAILED))
        assertEquals(setOf(UserTaskAction.PAUSE, UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.DEDUP_SCAN, UserTaskStatus.RUNNING))
    }

    @Test
    fun `kind aware action set never exceeds the status base set`() {
        for (kind in UserTaskKind.entries) {
            for (status in UserTaskStatus.entries) {
                val base = UserTaskMapping.actionsFor(status)
                val narrowed = UserTaskMapping.actionsFor(kind, status)
                assertTrue(narrowed.all { action -> action in base })
                // 其余 kind 的动词集与状态基础集完全一致；清理任务去掉的只有 PAUSE / RESUME
                if (kind != UserTaskKind.CLEANUP_EXECUTE) assertEquals(base, narrowed)
            }
        }
        assertEquals(setOf(UserTaskAction.CANCEL), UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.PENDING))
        assertTrue(UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.COMPLETED).isEmpty())
        assertTrue(UserTaskMapping.actionsFor(UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.CANCELLED).isEmpty())
    }
}
