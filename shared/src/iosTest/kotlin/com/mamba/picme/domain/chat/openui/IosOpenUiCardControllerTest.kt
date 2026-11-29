package com.mamba.picme.domain.chat.openui

import com.mamba.picme.data.IosLocalHandleStore
import com.mamba.picme.data.IosMediaItem
import com.mamba.picme.data.IosMediaRepository
import com.mamba.picme.data.IosMediaRepositoryBridge
import com.mamba.picme.domain.repository.AccessState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private class PreviewBridge : IosMediaRepositoryBridge {
    override fun currentAccessState(): AccessState = AccessState.Full
    override fun fetchAllMedia(): List<IosMediaItem> = listOf(
        IosMediaItem("L-1", "PHOTO", 1000, fileName = "1.jpg"),
        IosMediaItem("L-2", "PHOTO", 2000, fileName = "2.jpg"),
        IosMediaItem("L-3", "PHOTO", 3000, fileName = "3.jpg"),
    )
    override fun requestReadWriteAuthorization() = Unit
    override fun addChangeListener(listener: () -> Unit) = Unit
    override fun removeChangeListener() = Unit
    override fun deleteMedia(localIdentifiers: List<String>): Boolean = true
    override fun setFavorite(localIdentifier: String, favorite: Boolean): Boolean = true
}

class IosOpenUiCardControllerTest {
    @Test
    fun openPhotoKeepsFullNaturalOrderAndCarriesClickedUri() = runTest {
        val store = IosLocalHandleStore()
        val entries = listOf("L-1", "L-2", "L-3").mapIndexed { index, uri ->
            ScanPhotoEntry(uri.hashCode().toLong(), (index + 1) * 1000L)
        }
        val handle = store.put(
            OpenUiContract.DOMAIN_SCAN,
            Json.encodeToString(ListSerializer(ScanPhotoEntry.serializer()), entries))
        val handleId = handle.substringAfter("scan/")
        val bridge = PreviewBridge()
        val controller = IosOpenUiCardController(
            program = "root = Markdown(\"preview\")\n// local://scan/$handleId#photos",
            initialViewState = null,
            handleStore = store,
            writeTools = null,
            mediaSeam = IosOpenUiMediaSeam(IosMediaRepository(bridge)))
        controller.prepare()

        val result = controller.dispatch(listOf(
            OpenUiAction(OpenUiContract.Actions.OPEN_PHOTO, listOf(OpenUiValue.Str("L-2")))))
        val effect = assertIs<IosOpenUiSideEffect.OpenPhoto>(result.sideEffects.single())
        assertEquals(listOf("L-1", "L-2", "L-3"), effect.uris)
        assertEquals("L-2", effect.clickedUri)
    }

    @Test
    fun videoHandleAlsoProvidesFullPreviewOrder() = runTest {
        val store = IosLocalHandleStore()
        val entries = listOf("L-1", "L-2", "L-3").mapIndexed { index, uri ->
            ScanPhotoEntry(uri.hashCode().toLong(), (index + 1) * 1000L, mediaType = "VIDEO")
        }
        val handle = store.put(
            OpenUiContract.DOMAIN_SCAN,
            Json.encodeToString(ListSerializer(ScanPhotoEntry.serializer()), entries))
        val controller = IosOpenUiCardController(
            program = "root = Markdown(\"preview\")\n// local://scan/${handle.substringAfter("scan/")}#videos",
            initialViewState = null,
            handleStore = store,
            writeTools = null,
            mediaSeam = IosOpenUiMediaSeam(IosMediaRepository(PreviewBridge())))
        controller.prepare()

        val result = controller.dispatch(listOf(
            OpenUiAction(OpenUiContract.Actions.OPEN_PHOTO, listOf(OpenUiValue.Str("L-2")))))

        val effect = assertIs<IosOpenUiSideEffect.OpenPhoto>(result.sideEffects.single())
        assertEquals(listOf("L-1", "L-2", "L-3"), effect.uris)
        assertEquals("L-2", effect.clickedUri)
    }

    @Test
    fun openPhotoFallsBackToActionArgsWhenClickedItemIsMissingFromFullSet() = runTest {
        val store = IosLocalHandleStore()
        val entries = listOf("L-1", "L-3").mapIndexed { index, uri ->
            ScanPhotoEntry(uri.hashCode().toLong(), (index + 1) * 1000L)
        }
        val handle = store.put(
            OpenUiContract.DOMAIN_SCAN,
            Json.encodeToString(ListSerializer(ScanPhotoEntry.serializer()), entries))
        val controller = IosOpenUiCardController(
            program = "root = Markdown(\"preview\")\n// local://scan/${handle.substringAfter("scan/")}#photos",
            initialViewState = null,
            handleStore = store,
            writeTools = null,
            mediaSeam = IosOpenUiMediaSeam(IosMediaRepository(PreviewBridge())))
        controller.prepare()

        val result = controller.dispatch(listOf(
            OpenUiAction(OpenUiContract.Actions.OPEN_PHOTO, listOf(OpenUiValue.Str("L-2")))))
        val effect = assertIs<IosOpenUiSideEffect.OpenPhoto>(result.sideEffects.single())
        assertEquals(listOf("L-2"), effect.uris)
        assertEquals("L-2", effect.clickedUri)
    }
}
