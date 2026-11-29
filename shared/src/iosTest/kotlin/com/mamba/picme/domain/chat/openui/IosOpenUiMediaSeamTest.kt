package com.mamba.picme.domain.chat.openui

import com.mamba.picme.data.IosMediaItem
import com.mamba.picme.data.IosMediaRepository
import com.mamba.picme.data.IosMediaRepositoryBridge
import com.mamba.picme.domain.repository.AccessState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class MutableSeamBridge : IosMediaRepositoryBridge {
    var items: List<IosMediaItem> = emptyList()

    override fun currentAccessState(): AccessState = AccessState.Full
    override fun fetchAllMedia(): List<IosMediaItem> = items
    override fun requestReadWriteAuthorization() = Unit
    override fun addChangeListener(listener: () -> Unit) = Unit
    override fun removeChangeListener() = Unit
    override fun deleteMedia(localIdentifiers: List<String>): Boolean = true
    override fun setFavorite(localIdentifier: String, favorite: Boolean): Boolean = true
}

class IosOpenUiMediaSeamTest {
    @Test
    fun emptySnapshotDoesNotPoisonLaterResolution() = runTest {
        val bridge = MutableSeamBridge()
        val seam = IosOpenUiMediaSeam(IosMediaRepository(bridge))
        val id = "L-1".hashCode().toLong()

        assertNull(seam.resolveUri(id))
        bridge.items = listOf(IosMediaItem("L-1", "PHOTO", 1000, fileName = "1.jpg"))

        assertEquals("L-1", seam.resolveUri(id))
    }

    @Test
    fun cacheMissRefreshesNewlyAddedMedia() = runTest {
        val bridge = MutableSeamBridge()
        bridge.items = listOf(IosMediaItem("L-1", "PHOTO", 1000, fileName = "1.jpg"))
        val seam = IosOpenUiMediaSeam(IosMediaRepository(bridge))
        assertEquals("L-1", seam.resolveUri("L-1".hashCode().toLong()))
        bridge.items += IosMediaItem("L-2", "PHOTO", 2000, fileName = "2.jpg")

        assertEquals("L-2", seam.resolveUri("L-2".hashCode().toLong()))
    }
}
