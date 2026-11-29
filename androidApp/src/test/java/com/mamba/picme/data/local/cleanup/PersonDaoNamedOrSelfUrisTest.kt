package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.model.MediaEntity
import kotlinx.coroutines.flow.first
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
 * [PersonDao] 的「已命名 / 我」人物聚类成员 uri 两个查询 + [PersonDaoNamedOrSelfUris] 适配（Robolectric + Room 内存库，真实 SQL）。
 * 保护信号若静默返回空集，清理建议就会把命名人物的照片当 App 转存建议删除——这里钉住口径：
 * 命名人物（非空 name）与「我」（is_self）的 faceId 关联照片，去重；未命名、空名、无 faceId、悬空 faceId 一律不算。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PersonDaoNamedOrSelfUrisTest {

    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `named or self person uris cover exactly the clustered photos of named and self persons`() = runTest {
        val personDao = db.personDao()
        val alice = personDao.insertPerson(PersonEntity(name = "Alice"))
        val unnamed = personDao.insertPerson(PersonEntity(name = null))
        val me = personDao.insertPerson(PersonEntity(name = null, isSelf = true))
        val blankName = personDao.insertPerson(PersonEntity(name = ""))
        val mediaDao = db.mediaDao()
        insertPhoto(mediaDao, "content://media/alice-1", faceId = alice.toString())
        insertPhoto(mediaDao, "content://media/alice-2", faceId = alice.toString())
        insertPhoto(mediaDao, "content://media/me-1", faceId = me.toString())
        insertPhoto(mediaDao, "content://media/unnamed-1", faceId = unnamed.toString())
        insertPhoto(mediaDao, "content://media/blank-1", faceId = blankName.toString())
        insertPhoto(mediaDao, "content://media/no-face", faceId = null)
        insertPhoto(mediaDao, "content://media/dangling", faceId = DANGLING_FACE_ID)

        val expected = setOf("content://media/alice-1", "content://media/alice-2", "content://media/me-1")
        assertEquals(expected, personDao.getNamedOrSelfPersonUris().toSet())
        assertEquals(expected, personDao.observeNamedOrSelfPersonUris().first().toSet())
        // 窄适配与 DAO 同源
        val adapter = PersonDaoNamedOrSelfUris(personDao)
        assertEquals(expected, adapter.loadUris().toSet())
        assertEquals(expected, adapter.observeUris().first().toSet())
    }

    @Test
    fun `naming an unnamed person or marking self adds their photos`() = runTest {
        val personDao = db.personDao()
        val person = personDao.insertPerson(PersonEntity(name = null))
        val other = personDao.insertPerson(PersonEntity(name = null))
        val mediaDao = db.mediaDao()
        insertPhoto(mediaDao, "content://media/p", faceId = person.toString())
        insertPhoto(mediaDao, "content://media/o", faceId = other.toString())
        val adapter = PersonDaoNamedOrSelfUris(personDao)
        assertTrue(adapter.loadUris().isEmpty())

        personDao.updatePersonName(person, "Bob", now = 1L)
        assertEquals(listOf("content://media/p"), adapter.loadUris())

        personDao.setSelf(other, true, now = 2L)
        assertEquals(setOf("content://media/p", "content://media/o"), adapter.observeUris().first().toSet())
    }

    private suspend fun insertPhoto(mediaDao: MediaDao, uri: String, faceId: String?) {
        mediaDao.insertMedia(
            MediaEntity(
                uri = uri,
                type = MediaType.PHOTO,
                captureDate = 1L,
                fileName = "photo.jpg",
                faceId = faceId,
            )
        )
    }

    private companion object {
        /** 不指向任何人物的 faceId（人物被合并 / 删除后的悬空值）。 */
        const val DANGLING_FACE_ID = "999999"
    }
}
