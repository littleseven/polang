package com.mamba.picme.data.local.dao

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.model.MediaEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MediaDaoScanEntriesTest {

    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `scan entries keep id uri type and capture date ordered by capture date`() = runTest {
        val dao = db.mediaDao()
        val older = dao.insertMedia(
            MediaEntity(uri = "content://x/1", type = MediaType.PHOTO, captureDate = 10L, fileName = "a.jpg")
        )
        val newer = dao.insertMedia(
            MediaEntity(
                uri = "content://x/2", type = MediaType.VIDEO, captureDate = 20L, fileName = "b.mp4",
                labels = """["猫"]""", ocrText = "一段很长的识别文本", city = "深圳市",
            )
        )

        val rows = dao.getAllMediaScanEntries()

        assertEquals(listOf(newer, older), rows.map { it.id })
        assertEquals("content://x/2", rows[0].uri)
        assertEquals(MediaType.VIDEO, rows[0].type)
        assertEquals(20L, rows[0].captureDate)
    }

    @Test
    fun `scan entries are empty for an unindexed library`() = runTest {
        assertEquals(emptyList<Unit>(), db.mediaDao().getAllMediaScanEntries().map { it.id })
    }
}
