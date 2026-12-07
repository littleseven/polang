package com.mamba.picme.data.local.dao

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.entity.FaceEmbeddingEntity
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.model.MediaEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [PersonDao] 合影组合两条查询的真实 SQL 测试（Robolectric + Room 内存库）：
 * - [PersonDao.observeGroupPhotoFaceRows]：只含 ≥2 个已识别人物的照片，两列投影不含 null personId。
 * - [PersonDao.getExactComboMediaIds]：恰好集合语义——排斥集合外人物（无第三者），
 *   未聚类成功的脸（personId null）不算第三者，同一人多张脸不重复计数。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PersonDaoGroupPhotoTest {

    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `exact combo returns only photos with exactly that person set`() = runTest {
        val dao = db.personDao()
        val a = dao.insertPerson(PersonEntity(name = "A"))
        val b = dao.insertPerson(PersonEntity(name = "B"))
        val c = dao.insertPerson(PersonEntity(name = "C"))
        val pair1 = insertPhoto(a, b)                 // 恰好二人 → 命中
        val pair2 = insertPhoto(a, b)                 // 恰好二人 → 命中
        insertPhoto(a, b, c)                          // 三人 → 排除
        insertPhoto(a)                                // 单人 → 排除
        insertPhoto(b)                                // 单人 → 排除

        val ids = dao.getExactComboMediaIds(listOf(a, b), size = 2)
        assertEquals(setOf(pair1, pair2), ids.toSet())
    }

    @Test
    fun `exact combo ignores unassigned faces as third person`() = runTest {
        val dao = db.personDao()
        val a = dao.insertPerson(PersonEntity(name = "A"))
        val b = dao.insertPerson(PersonEntity(name = "B"))
        val mediaId = insertPhoto(a, b)
        // 第三张脸未聚类成功（personId null）→ 仍是二人组合
        dao.insertEmbedding(FaceEmbeddingEntity(mediaId = mediaId, personId = null, embedding = byteArrayOf(0)))

        assertEquals(listOf(mediaId), dao.getExactComboMediaIds(listOf(a, b), size = 2))
    }

    @Test
    fun `exact combo does not count two faces of the same person as two people`() = runTest {
        val dao = db.personDao()
        val a = dao.insertPerson(PersonEntity(name = "A"))
        val samePersonTwice = insertPhoto(a, a)       // 同一人两张脸 → 单人物照片
        val b = dao.insertPerson(PersonEntity(name = "B"))
        val realPair = insertPhoto(a, b)

        // 二人组合只含真正的二人照；同一人两张脸的照片恰好是 {A} 单人物集合
        assertEquals(listOf(realPair), dao.getExactComboMediaIds(listOf(a, b), size = 2))
        assertEquals(listOf(samePersonTwice), dao.getExactComboMediaIds(listOf(a), size = 1))
    }

    @Test
    fun `exact combo for three people matches only the triple`() = runTest {
        val dao = db.personDao()
        val a = dao.insertPerson(PersonEntity(name = "A"))
        val b = dao.insertPerson(PersonEntity(name = "B"))
        val c = dao.insertPerson(PersonEntity(name = "C"))
        val triple = insertPhoto(a, b, c)
        insertPhoto(a, b)

        assertEquals(listOf(triple), dao.getExactComboMediaIds(listOf(c, a, b), size = 3))
    }

    @Test
    fun `face rows flow emits only multi-person photos without null person rows`() = runTest {
        val dao = db.personDao()
        val a = dao.insertPerson(PersonEntity(name = "A"))
        val b = dao.insertPerson(PersonEntity(name = "B"))
        val pair = insertPhoto(a, b)
        val solo = insertPhoto(a)
        // 单人照 + 一张未分配脸 → 已识别人物仍只有 1 个，不算合影
        dao.insertEmbedding(FaceEmbeddingEntity(mediaId = solo, personId = null, embedding = byteArrayOf(0)))
        // 合影上的未分配脸不出现在投影里
        dao.insertEmbedding(FaceEmbeddingEntity(mediaId = pair, personId = null, embedding = byteArrayOf(0)))

        val rows = dao.observeGroupPhotoFaceRows().first()
        assertEquals(setOf(pair), rows.map { it.mediaId }.toSet())
        assertEquals(setOf(a, b), rows.map { it.personId }.toSet())
        assertEquals(2, rows.size)
    }

    /** 插一张照片（返回 mediaId）并逐人写 embedding 行。 */
    private suspend fun insertPhoto(vararg personIds: Long): Long {
        val mediaId = db.mediaDao().insertMedia(
            MediaEntity(
                uri = "content://media/${System.nanoTime()}",
                type = MediaType.PHOTO,
                captureDate = 1L,
                fileName = "photo.jpg",
                hasFace = personIds.isNotEmpty(),
            )
        )
        personIds.forEach { personId ->
            db.personDao().insertEmbedding(
                FaceEmbeddingEntity(mediaId = mediaId, personId = personId, embedding = byteArrayOf(0))
            )
        }
        return mediaId
    }
}
