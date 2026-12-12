package com.mamba.picme.features.gallery.dedup

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.MatrixCursor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.domain.dedup.DOCUMENT_OCR_CHAR_THRESHOLD
import com.mamba.picme.domain.dedup.DedupContentType
import com.mamba.picme.domain.repository.AndroidMediaRepository
import io.mockk.CapturingSlot
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaStoreDedupMediaSourceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val qColumns = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.RELATIVE_PATH,
        MediaStore.MediaColumns.DATA,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT,
    )

    private val legacyColumns = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.DATA,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT,
    )

    private fun fakeResolver(
        columns: Array<String>,
        rows: List<Array<Any>>,
        projectionSlot: CapturingSlot<Array<String>>? = null,
    ): ContentResolver {
        val resolver = mockk<ContentResolver>()
        val cursor = MatrixCursor(columns).apply { rows.forEach { addRow(it) } }
        if (projectionSlot != null) {
            every { resolver.query(any(), capture(projectionSlot), null, null, null) } returns cursor
        } else {
            every { resolver.query(any(), any(), null, null, null) } returns cursor
        }
        return resolver
    }

    private fun sourceWith(resolver: ContentResolver, photos: List<MediaAsset>): MediaStoreDedupMediaSource {
        val mockContext = mockk<Context> { every { contentResolver } returns resolver }
        val repository = mockk<AndroidMediaRepository> { every { allMedia } returns flowOf(photos) }
        return MediaStoreDedupMediaSource(mockContext, repository)
    }

    @Test
    fun `API 33 joins by content uri classifies contentType with OCR density and handles empty`() = runTest {
        val emptyRepo = mockk<AndroidMediaRepository> { every { allMedia } returns flowOf(emptyList()) }
        assertEquals(0, MediaStoreDedupMediaSource(context, emptyRepo).photoScanItems().size)

        val contentUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uriShot = ContentUris.withAppendedId(contentUri, 301L).toString()
        val uriDocFallback = ContentUris.withAppendedId(contentUri, 302L).toString()
        val uriPortrait = ContentUris.withAppendedId(contentUri, 303L).toString()
        val uriPoster = ContentUris.withAppendedId(contentUri, 401L).toString()
        val uriSmallDoc = ContentUris.withAppendedId(contentUri, 402L).toString()
        val projectionSlot = slot<Array<String>>()
        val resolver = fakeResolver(
            qColumns,
            listOf(
                arrayOf(301L, 2_000L, 1_700_000L, "image/png", "DCIM/Screenshots/", "/sdcard/DCIM/Screenshots/s.png", 1080L, 2400L),
                arrayOf(302L, 2_000L, 1_700_000L, "image/jpeg", "DCIM/Camera/", "/sdcard/DCIM/Camera/d.jpg", 0L, 0L),
                arrayOf(303L, 3_000L, 1_700_001L, "image/jpeg", "DCIM/Camera/", "/sdcard/DCIM/Camera/p.jpg", 4000L, 3000L),
                arrayOf(401L, 2_000L, 1_700_000L, "image/jpeg", "DCIM/Camera/", "/sdcard/DCIM/Camera/poster.jpg", 8000L, 6000L),
                arrayOf(402L, 2_000L, 1_700_000L, "image/jpeg", "DCIM/Camera/", "/sdcard/DCIM/Camera/doc.jpg", 640L, 480L),
            ),
            projectionSlot,
        )
        val photos = listOf(
            MediaAsset(-3011L, uriShot, MediaType.PHOTO, 1L, "s.png"),
            MediaAsset(-3021L, uriDocFallback, MediaType.PHOTO, 2L, "d.jpg", ocrText = "字".repeat(DOCUMENT_OCR_CHAR_THRESHOLD + 1)),
            MediaAsset(-3031L, uriPortrait, MediaType.PHOTO, 3L, "p.jpg", hasFace = true, faceQualityScore = 0.8f),
            MediaAsset(-4011L, uriPoster, MediaType.PHOTO, 4L, "poster.jpg", ocrText = "字".repeat(250)),
            MediaAsset(-4021L, uriSmallDoc, MediaType.PHOTO, 5L, "doc.jpg", ocrText = "字".repeat(250)),
            MediaAsset(-9L, "content://media/external/video/media/9", MediaType.VIDEO, 6L, "v.mp4"),
        )

        val items = sourceWith(resolver, photos).photoScanItems()
        assertEquals(5, items.size)
        val byUri = items.associateBy { it.uri }
        assertEquals(2_000L, byUri.getValue(uriShot).sizeBytes)
        assertEquals(1_700_000_000L, byUri.getValue(uriShot).modifiedAt)
        assertEquals(DedupContentType.SCREENSHOT, byUri.getValue(uriShot).contentType)
        assertEquals(DedupContentType.DOCUMENT, byUri.getValue(uriDocFallback).contentType)
        assertEquals(DedupContentType.PORTRAIT, byUri.getValue(uriPortrait).contentType)
        assertEquals(0.8f, byUri.getValue(uriPortrait).faceQualityScore)
        assertEquals(DedupContentType.GENERAL, byUri.getValue(uriPoster).contentType)
        assertEquals(DedupContentType.DOCUMENT, byUri.getValue(uriSmallDoc).contentType)
        assertTrue(MediaStore.MediaColumns.RELATIVE_PATH in projectionSlot.captured)
        assertTrue(MediaStore.MediaColumns.WIDTH in projectionSlot.captured)
        assertTrue(MediaStore.MediaColumns.HEIGHT in projectionSlot.captured)
    }

    @Test
    @Config(sdk = [28])
    fun `API 28 falls back to DATA column without RELATIVE_PATH in projection`() = runTest {
        val contentUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uriShot = ContentUris.withAppendedId(contentUri, 501L).toString()
        val uriDoc = ContentUris.withAppendedId(contentUri, 502L).toString()
        val uriPortrait = ContentUris.withAppendedId(contentUri, 503L).toString()
        val uriGeneral = ContentUris.withAppendedId(contentUri, 504L).toString()
        val projectionSlot = slot<Array<String>>()
        val resolver = fakeResolver(
            legacyColumns,
            listOf(
                arrayOf(501L, 2_000L, 1_700_000L, "image/png", "/storage/emulated/0/DCIM/Screenshots/s.png", 1080L, 2400L),
                arrayOf(502L, 2_000L, 1_700_000L, "image/jpeg", "/storage/emulated/0/DCIM/Camera/d.jpg", 640L, 480L),
                arrayOf(503L, 2_000L, 1_700_000L, "image/jpeg", "/storage/emulated/0/DCIM/Camera/p.jpg", 4000L, 3000L),
                arrayOf(504L, 2_000L, 1_700_000L, "image/jpeg", "/storage/emulated/0/DCIM/Camera/g.jpg", 4000L, 3000L),
            ),
            projectionSlot,
        )
        val photos = listOf(
            MediaAsset(-501L, uriShot, MediaType.PHOTO, 1L, "s.png"),
            MediaAsset(-502L, uriDoc, MediaType.PHOTO, 2L, "d.jpg", ocrText = "字".repeat(DOCUMENT_OCR_CHAR_THRESHOLD + 1)),
            MediaAsset(-503L, uriPortrait, MediaType.PHOTO, 3L, "p.jpg", hasFace = true),
            MediaAsset(-504L, uriGeneral, MediaType.PHOTO, 4L, "g.jpg"),
        )

        val items = sourceWith(resolver, photos).photoScanItems()
        val byUri = items.associateBy { it.uri }
        assertEquals(DedupContentType.SCREENSHOT, byUri.getValue(uriShot).contentType)
        assertEquals(DedupContentType.DOCUMENT, byUri.getValue(uriDoc).contentType)
        assertEquals(DedupContentType.PORTRAIT, byUri.getValue(uriPortrait).contentType)
        assertEquals(DedupContentType.GENERAL, byUri.getValue(uriGeneral).contentType)
        assertFalse(MediaStore.MediaColumns.RELATIVE_PATH in projectionSlot.captured)
        assertTrue(MediaStore.MediaColumns.WIDTH in projectionSlot.captured)
        assertTrue(MediaStore.MediaColumns.HEIGHT in projectionSlot.captured)
    }
}
