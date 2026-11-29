package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.data.local.entity.FaceEmbeddingEntity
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
 * 成员关系以 `face_embeddings`（人脸→人物的真实归属表，与人物页同源）为准，命名人物（非空 name）与「我」（is_self）
 * 出现过的照片去重返回；`media_assets.faceId` 只是单值冗余列（多人合影只记其中一个簇），不参与关联。
 * 未命名、空名、无 embedding、悬空 faceId、孤儿 embedding 一律不算。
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
        insertPhoto(mediaDao, personDao, "content://media/alice-1", faceId = alice.toString(), persons = listOf(alice))
        insertPhoto(mediaDao, personDao, "content://media/alice-2", faceId = alice.toString(), persons = listOf(alice))
        insertPhoto(mediaDao, personDao, "content://media/me-1", faceId = me.toString(), persons = listOf(me))
        insertPhoto(mediaDao, personDao, "content://media/unnamed-1", faceId = unnamed.toString(), persons = listOf(unnamed))
        insertPhoto(mediaDao, personDao, "content://media/blank-1", faceId = blankName.toString(), persons = listOf(blankName))
        insertPhoto(mediaDao, personDao, "content://media/no-face", faceId = null)
        insertPhoto(mediaDao, personDao, "content://media/dangling", faceId = DANGLING_FACE_ID)
        // 孤儿 embedding：人物是命名的，但 mediaId 指向已不存在的媒体（没有媒体行可关联）
        personDao.insertEmbedding(embedding(mediaId = ORPHAN_MEDIA_ID, personId = alice))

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
        insertPhoto(mediaDao, personDao, "content://media/p", faceId = person.toString(), persons = listOf(person))
        insertPhoto(mediaDao, personDao, "content://media/o", faceId = other.toString(), persons = listOf(other))
        val adapter = PersonDaoNamedOrSelfUris(personDao)
        assertTrue(adapter.loadUris().isEmpty())

        personDao.updatePersonName(person, "Bob", now = 1L)
        assertEquals(listOf("content://media/p"), adapter.loadUris())

        personDao.setSelf(other, true, now = 2L)
        assertEquals(setOf("content://media/p", "content://media/o"), adapter.observeUris().first().toSet())
    }

    @Test
    fun `group photo with a self face is protected even when faceId points at the unnamed cluster`() = runTest {
        val personDao = db.personDao()
        val unnamed = personDao.insertPerson(PersonEntity(name = null))
        val me = personDao.insertPerson(PersonEntity(name = null, isSelf = true))
        val mediaDao = db.mediaDao()
        // 最坏情况：合影里「我」+ 未命名亲戚，faceId 被后写入的较小簇（未命名）占住
        insertPhoto(mediaDao, personDao, "content://media/group-self", faceId = unnamed.toString(), persons = listOf(unnamed, me))

        val expected = setOf("content://media/group-self")
        assertEquals(expected, personDao.getNamedOrSelfPersonUris().toSet())
        assertEquals(expected, personDao.observeNamedOrSelfPersonUris().first().toSet())
    }

    @Test
    fun `group photo with a named face is protected even when faceId points at the unnamed cluster`() = runTest {
        val personDao = db.personDao()
        val unnamed = personDao.insertPerson(PersonEntity(name = null))
        val alice = personDao.insertPerson(PersonEntity(name = "Alice"))
        val mediaDao = db.mediaDao()
        insertPhoto(mediaDao, personDao, "content://media/group-named", faceId = unnamed.toString(), persons = listOf(unnamed, alice))

        val expected = setOf("content://media/group-named")
        assertEquals(expected, personDao.getNamedOrSelfPersonUris().toSet())
        assertEquals(expected, personDao.observeNamedOrSelfPersonUris().first().toSet())
    }

    @Test
    fun `faceId alone without embedding rows does not protect a photo`() = runTest {
        val personDao = db.personDao()
        val alice = personDao.insertPerson(PersonEntity(name = "Alice"))
        val mediaDao = db.mediaDao()
        // faceId 指向命名人物但没有任何 embedding 行：与人物页同源（人物页也不列它），不算成员
        insertPhoto(mediaDao, personDao, "content://media/faceid-only", faceId = alice.toString())

        assertTrue(personDao.getNamedOrSelfPersonUris().isEmpty())
        assertTrue(personDao.observeNamedOrSelfPersonUris().first().isEmpty())
    }

    /** 插一张照片并写入其人脸归属（`face_embeddings` 一行/人；`faceId` 只是单值冗余列，照常写入）。 */
    private suspend fun insertPhoto(
        mediaDao: MediaDao,
        personDao: PersonDao,
        uri: String,
        faceId: String?,
        persons: List<Long> = emptyList(),
    ) {
        val mediaId = mediaDao.insertMedia(
            MediaEntity(
                uri = uri,
                type = MediaType.PHOTO,
                captureDate = 1L,
                fileName = "photo.jpg",
                hasFace = persons.isNotEmpty(),
                faceId = faceId,
            )
        )
        persons.forEach { personId -> personDao.insertEmbedding(embedding(mediaId = mediaId, personId = personId)) }
    }

    private fun embedding(mediaId: Long, personId: Long): FaceEmbeddingEntity =
        FaceEmbeddingEntity(mediaId = mediaId, personId = personId, embedding = byteArrayOf(0))

    private companion object {
        /** 不指向任何人物的 faceId（人物被合并 / 删除后的悬空值）。 */
        const val DANGLING_FACE_ID = "999999"

        /** 不指向任何媒体行的 mediaId（媒体已删但 embedding 残留的孤儿行）。 */
        const val ORPHAN_MEDIA_ID = 424_242L
    }
}
