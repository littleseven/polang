package com.mamba.picme.features.common.avatar

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarCaptureControllerTest {

    @After
    fun tearDown() {
        AvatarCaptureController.clear()
    }

    @Test
    fun controllerLifecycleHandlesBeginOverwriteActivateAndClear() {
        assertNull(AvatarCaptureController.pending.value)
        AvatarCaptureController.markActivated()
        assertFalse(AvatarCaptureController.activated.value)

        AvatarCaptureController.begin(AvatarCaptureTarget.Person(7L), AvatarCaptureOrigin.PEOPLE_PAGE)
        assertEquals(AvatarCaptureTarget.Person(7L), AvatarCaptureController.pending.value?.target)
        assertEquals(AvatarCaptureOrigin.PEOPLE_PAGE, AvatarCaptureController.pending.value?.origin)
        assertFalse(AvatarCaptureController.activated.value)

        AvatarCaptureController.markActivated()
        assertTrue(AvatarCaptureController.activated.value)

        AvatarCaptureController.begin(AvatarCaptureTarget.Self, AvatarCaptureOrigin.SETTINGS_PAGE)
        assertEquals(AvatarCaptureTarget.Self, AvatarCaptureController.pending.value?.target)
        assertEquals(AvatarCaptureOrigin.SETTINGS_PAGE, AvatarCaptureController.pending.value?.origin)
        assertFalse(AvatarCaptureController.activated.value)

        AvatarCaptureController.clear()
        assertNull(AvatarCaptureController.pending.value)
        assertFalse(AvatarCaptureController.activated.value)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AvatarCaptureFinisherTest {

    private fun newFinisher(
        latestMediaId: Long?,
        selfPersonId: Long? = null,
        updateCoverCalls: MutableList<Pair<Long, Long>> = mutableListOf()
    ) = AvatarCaptureFinisher(
        ioDispatcher = UnconfinedTestDispatcher(),
        findLatestCapturedMediaId = { latestMediaId },
        getSelfPersonId = { selfPersonId },
        updateCover = { personId, mediaId -> updateCoverCalls.add(personId to mediaId) },
        pollIntervalMs = 0L,
        delayMs = { }
    )

    @Test
    fun finishUpdatesCoverForPersonAndSelfAndGuardsFailures() = runTest {
        val personCalls = mutableListOf<Pair<Long, Long>>()
        assertTrue(
            newFinisher(latestMediaId = 42L, updateCoverCalls = personCalls).finish(
                AvatarCaptureTarget.Person(7L),
                success = true,
                captureStartMs = 1000L,
            )
        )
        assertEquals(listOf(7L to 42L), personCalls)

        val selfCalls = mutableListOf<Pair<Long, Long>>()
        assertTrue(
            newFinisher(
                latestMediaId = 42L,
                selfPersonId = 3L,
                updateCoverCalls = selfCalls,
            ).finish(
                AvatarCaptureTarget.Self,
                success = true,
                captureStartMs = 1000L,
            )
        )
        assertEquals(listOf(3L to 42L), selfCalls)

        val noSelfCalls = mutableListOf<Pair<Long, Long>>()
        assertFalse(
            newFinisher(
                latestMediaId = 42L,
                selfPersonId = null,
                updateCoverCalls = noSelfCalls,
            ).finish(
                AvatarCaptureTarget.Self,
                success = true,
                captureStartMs = 1000L,
            )
        )
        assertTrue(noSelfCalls.isEmpty())

        val failedCaptureCalls = mutableListOf<Pair<Long, Long>>()
        assertFalse(
            newFinisher(latestMediaId = 42L, updateCoverCalls = failedCaptureCalls).finish(
                AvatarCaptureTarget.Person(7L),
                success = false,
                captureStartMs = 1000L,
            )
        )
        assertTrue(failedCaptureCalls.isEmpty())

        val throwingFinisher = AvatarCaptureFinisher(
            ioDispatcher = UnconfinedTestDispatcher(),
            findLatestCapturedMediaId = { 42L },
            getSelfPersonId = { null },
            updateCover = { _, _ -> throw IllegalStateException("db write failed") },
            pollIntervalMs = 0L,
            delayMs = { }
        )
        assertFalse(throwingFinisher.finish(AvatarCaptureTarget.Person(7L), success = true, captureStartMs = 1000L))
    }

    @Test
    fun finishPollsUntilPhotoAppearsAndStopsAtDefaultAttempts() = runTest {
        val updateCoverCalls = mutableListOf<Pair<Long, Long>>()
        var queryCount = 0
        val pollingFinisher = AvatarCaptureFinisher(
            ioDispatcher = UnconfinedTestDispatcher(),
            findLatestCapturedMediaId = {
                queryCount += 1
                if (queryCount >= 3) 42L else null
            },
            getSelfPersonId = { null },
            updateCover = { personId, mediaId -> updateCoverCalls.add(personId to mediaId) },
            pollIntervalMs = 0L,
            delayMs = { }
        )
        assertTrue(pollingFinisher.finish(AvatarCaptureTarget.Person(7L), success = true, captureStartMs = 1000L))
        assertEquals(3, queryCount)
        assertEquals(listOf(7L to 42L), updateCoverCalls)

        var exhaustedCount = 0
        val exhaustedFinisher = AvatarCaptureFinisher(
            ioDispatcher = UnconfinedTestDispatcher(),
            findLatestCapturedMediaId = {
                exhaustedCount += 1
                null
            },
            getSelfPersonId = { null },
            updateCover = { _, _ -> },
            pollIntervalMs = 0L,
            delayMs = { }
        )
        assertFalse(exhaustedFinisher.finish(AvatarCaptureTarget.Person(7L), success = true, captureStartMs = 1000L))
        assertEquals(10, exhaustedCount)
    }
}
