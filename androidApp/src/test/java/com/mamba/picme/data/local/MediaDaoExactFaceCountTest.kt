package com.mamba.picme.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.model.MediaEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [MediaDao.getMediaIdsByExactFaceCount]：按 faceRoiResult.faceCount 精确人数检索（真实 SQL）。
 * faceRoiResult 为手写 JSON（`TagGenerationPipeline.faceRoiToJson`，字段间无空格），
 * LIKE 必须带逗号后缀防 faceCount=2 误中 faceCount=20。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MediaDaoExactFaceCountTest {

    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `exact face count matches only photos with that many faces`() = runTest {
        val two = insertPhoto(faceCount = 2)
        val twoAgain = insertPhoto(faceCount = 2)
        insertPhoto(faceCount = 1)
        insertPhoto(faceCount = 4)

        assertEquals(setOf(two, twoAgain), db.mediaDao().getMediaIdsByExactFaceCount(2).toSet())
    }

    @Test
    fun `count 2 does not match count 20`() = runTest {
        insertPhoto(faceCount = 20)
        insertPhoto(faceCount = 12)

        assertTrue(db.mediaDao().getMediaIdsByExactFaceCount(2).isEmpty())
    }

    @Test
    fun `photos without roi result or without faces are excluded`() = runTest {
        insertPhotoWithRoi(faceRoiJson = null)
        insertPhotoWithRoi(faceRoiJson = """{"hasFace":false,"faceCount":0,"isSelfie":false,"isGroupPhoto":false}""")

        assertTrue(db.mediaDao().getMediaIdsByExactFaceCount(2).isEmpty())
    }

    @Test
    fun `four people query matches the four face photo`() = runTest {
        val four = insertPhoto(faceCount = 4)
        insertPhoto(faceCount = 2)

        assertEquals(listOf(four), db.mediaDao().getMediaIdsByExactFaceCount(4))
    }

    private suspend fun insertPhoto(faceCount: Int = 0): Long =
        insertPhotoWithRoi(
            faceCount = faceCount,
            faceRoiJson = """{"hasFace":${faceCount > 0},"faceCount":$faceCount,"isSelfie":false,"isGroupPhoto":${faceCount >= 2}}"""
        )

    private suspend fun insertPhotoWithRoi(faceCount: Int = 0, faceRoiJson: String?): Long {
        return db.mediaDao().insertMedia(
            MediaEntity(
                uri = "content://media/${System.nanoTime()}",
                type = MediaType.PHOTO,
                captureDate = 1L,
                fileName = "photo.jpg",
                hasFace = faceCount > 0,
                faceRoiResult = faceRoiJson,
            )
        )
    }
}
