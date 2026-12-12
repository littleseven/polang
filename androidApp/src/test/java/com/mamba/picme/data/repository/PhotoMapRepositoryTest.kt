package com.mamba.picme.data.repository

import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.domain.chat.mcp.PhotoMapIdentity
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhotoMapRepositoryTest {
    @Test
    fun staticResourceReloadDoesNotQueryMediaOrLeakPrivateData() {
        val repository = PhotoMapRepository(ApplicationProvider.getApplicationContext(), mockk<MediaDao>())

        val resource = repository.renderResource()

        assertEquals(PhotoMapIdentity.RESOURCE_URI, resource.uri)
        assertTrue(resource.text.contains("id=\"map\""))
    }
}
