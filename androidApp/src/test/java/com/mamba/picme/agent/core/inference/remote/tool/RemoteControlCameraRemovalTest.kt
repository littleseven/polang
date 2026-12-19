package com.mamba.picme.agent.core.inference.remote.tool

import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteControlCameraRemovalTest {

    private val service = RemoteControlToolService(mockk())

    @Test
    fun captureReportsThatCameraIsUnavailable() = runBlocking {
        assertEquals(CAMERA_UNAVAILABLE_ERROR, service.capture())
    }

    @Test
    fun cameraNavigationIsRejected() = runBlocking {
        val result = service.navigateTo("camera")

        assertTrue(result, result.startsWith("Error: Invalid destination: 'camera'"))
    }

    private companion object {
        const val CAMERA_UNAVAILABLE_ERROR = "Error: camera_unavailable: use Polang Camera"
    }
}
