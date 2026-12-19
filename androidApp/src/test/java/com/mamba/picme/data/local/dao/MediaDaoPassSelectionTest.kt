package com.mamba.picme.data.local.dao

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.MediaDao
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MediaDaoPassSelectionTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: MediaDao

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dao = db.mediaDao()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `face-roi queries and incremental projection exclude videos and converge after sentinel update`() = runTest {
        val photoId = dao.insertMedia(MediaEntity(uri = "content://photo/1", type = MediaType.PHOTO, captureDate = 100L, fileName = "p1.jpg"))
        dao.insertMedia(MediaEntity(uri = "content://video/1", type = MediaType.VIDEO, captureDate = 200L, fileName = "v1.mp4"))

        assertEquals(1, dao.getMediaWithoutFaceRoiCount())
        assertEquals(listOf(photoId), dao.getMediaWithoutFaceRoiIds())
        assertEquals(listOf(photoId), dao.getMediaForIncrementalScanNewestProjection(Long.MAX_VALUE, 10, null).map { it.id })

        dao.updateFaceRoiResult(photoId, """{"hasFace":false,"faceCount":0,"decodeError":true}""", false)
        assertEquals(0, dao.getMediaWithoutFaceRoiCount())
        assertTrue(dao.getMediaWithoutFaceRoiIds().isEmpty())
    }

    @Test
    fun `incremental scan passPattern rescues old unscanned media while keeping recent-scan throttle`() = runTest {
        val coveredIds = (1..5).map { i ->
            dao.insertMedia(
                MediaEntity(
                    uri = "content://covered/$i", type = MediaType.PHOTO,
                    captureDate = 10_000L + i, fileName = "c$i.jpg",
                    lastTagScanPasses = "{\"1\":1,\"3\":1}", lastTagScanAt = 1L
                )
            )
        }
        val oldIds = (1..2).map { i ->
            dao.insertMedia(MediaEntity(uri = "content://old/$i", type = MediaType.PHOTO, captureDate = 100L + i, fileName = "o$i.jpg"))
        }

        assertEquals(coveredIds.takeLast(3).reversed(), dao.getMediaForIncrementalScanNewestProjection(Long.MAX_VALUE, 3, null).map { it.id })
        assertEquals(oldIds.reversed(), dao.getMediaForIncrementalScanNewestProjection(Long.MAX_VALUE, 3, "%\"3\"%").map { it.id })

        dao.insertMedia(
            MediaEntity(
                uri = "content://fresh/1",
                type = MediaType.PHOTO,
                captureDate = 99_999L,
                fileName = "f1.jpg",
                lastTagScanAt = Long.MAX_VALUE,
            )
        )
        assertEquals(oldIds.reversed(), dao.getMediaForIncrementalScanNewestProjection(Long.MAX_VALUE - 14400000, 10, "%\"1\"%").map { it.id })
    }
}
