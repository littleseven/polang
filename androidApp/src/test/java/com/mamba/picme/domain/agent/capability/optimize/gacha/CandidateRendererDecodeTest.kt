package com.mamba.picme.domain.agent.capability.optimize.gacha

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.domain.agent.capability.optimize.openImageInputStream
import com.mamba.picme.features.editor.RecipeApplier
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CandidateRendererDecodeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun newRenderer() = CandidateRenderer(context, mockk<RecipeApplier>(), faceData = null)

    private fun writeTempImage(): File {
        val file = File.createTempFile("gacha_decode_test", ".png")
        file.deleteOnExit()
        val bmp = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    @Test
    fun `decodeDownscaled supports bare path and file scheme and returns null when missing`() {
        val file = writeTempImage()
        val bare = newRenderer().decodeDownscaled(file.absolutePath)
        assertNotNull(bare)
        assertEquals(128, bare!!.width)
        assertEquals(64, bare.height)

        assertNotNull(newRenderer().decodeDownscaled("file://${file.absolutePath}"))
        assertNull(newRenderer().decodeDownscaled("/nonexistent/path/img_000.jpg"))
    }

    @Test
    fun `openImageInputStream routes bare path to file, content uri to resolver, and throws when missing`() {
        val file = writeTempImage()
        val bareCtx = mockk<Context>(relaxed = true)
        openImageInputStream(bareCtx, file.absolutePath)!!.use { }
        verify(exactly = 0) { bareCtx.contentResolver }

        val resolver = mockk<ContentResolver>()
        val payload = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        every { resolver.openInputStream(any()) } returns payload
        val contentCtx = mockk<Context>()
        every { contentCtx.contentResolver } returns resolver
        assertEquals(payload, openImageInputStream(contentCtx, "content://media/123"))
        verify(exactly = 1) { resolver.openInputStream(any()) }

        assertThrows(FileNotFoundException::class.java) {
            openImageInputStream(mockk(relaxed = true), "/nonexistent/path/img_000.jpg")
        }
    }
}
