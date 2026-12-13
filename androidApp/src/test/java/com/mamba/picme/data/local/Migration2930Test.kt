package com.mamba.picme.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.entity.CleanupPlanEntity
import com.mamba.picme.data.model.MediaEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MIGRATION_29_30 端到端测试（Agent 清理 M2：新表 cleanup_plan）。
 * 构造策略同 [Migration2829Test]（exportSchema=false 无 schema JSON）：
 * 1. Room 以 v30 现行 Entity 真建库并灌 media fixture；
 * 2. 裸 SQLite 降回 v29 形态：DROP TABLE cleanup_plan、user_version=29、DROP TABLE room_master_table；
 * 3. 重开挂 MIGRATION_29_30——版本号变更触发 onUpgrade：迁移建表后 Room 即做全库 schema 校验
 *    （迁移 DDL 与 v30 Entity 逐列比对，不一致直接抛 IllegalStateException）并重写身份哈希；
 *    room_master 表已被删掉，这一步额外走到「重建 room_master + 写入新哈希」的身份重写路径；
 * 4. 断言表存在、存量行不变、版本号 30，且新表可经 DAO 往返。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration2930Test {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DB_NAME)
    }

    @After
    fun teardown() {
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun `v29 database upgrades to v30 creating cleanup_plan and keeping rows`() = runTest {
        // ── Step 1：Room 真建 v30 库 + fixture ──
        val created = Room.databaseBuilder(context, AppDatabase::class.java, DB_NAME)
            .allowMainThreadQueries()
            .build()
        created.mediaDao().insertMedia(
            MediaEntity(uri = "content://media/1", type = MediaType.PHOTO, captureDate = 100L, fileName = "sea.jpg"),
        )
        created.close()

        // ── Step 2：降回 v29 形态（去新表 + 版本号 + 身份清空）──
        downgradeToV29Fixture()

        // ── Step 3：重开——执行 MIGRATION_29_30 并做全库 schema 校验（DDL 不匹配即抛）──
        val db = Room.databaseBuilder(context, AppDatabase::class.java, DB_NAME)
            .addMigrations(AppDatabase.MIGRATION_29_30, AppDatabase.MIGRATION_30_31)
            .allowMainThreadQueries()
            .build()
        val raw = db.openHelper.writableDatabase

        // ── Step 4：表存在、存量行不变、版本号 30、新表可往返 ──
        assertEquals(1L, queryLong(raw, "SELECT COUNT(*) FROM `sqlite_master` WHERE `type`='table' AND `name`='cleanup_plan'"))
        assertEquals(1L, queryLong(raw, "SELECT COUNT(*) FROM `media_assets`"))
        assertEquals(31L, queryLong(raw, "PRAGMA user_version"))
        // 批准凭据是一列（不是 payload 里的键）：迁移建出的表必须带它
        val columns = columnNames(raw, "cleanup_plan")
        assertTrue("cleanup_plan columns=$columns", "approvedAt" in columns)

        val dao = db.cleanupPlanDao()
        assertNull(dao.getById("p1"))
        dao.upsert(
            CleanupPlanEntity(
                id = "p1", createdAt = 1L, updatedAt = 2L, status = "DRAFT",
                payloadJson = "{}", executedJson = "[]", completedAt = null,
            ),
        )
        assertEquals("DRAFT", dao.getById("p1")?.status)
        db.close()
    }

    /** 表的列名（PRAGMA table_info）。 */
    private fun columnNames(db: SupportSQLiteDatabase, table: String): List<String> {
        val names = mutableListOf<String>()
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) names += cursor.getString(nameColumn)
        }
        return names
    }

    /** 把 v30 库降回 v29 形态：DROP 新表、版本号 29、DROP room_master 表。 */
    private fun downgradeToV29Fixture() {
        val db = SQLiteDatabase.openDatabase(context.getDatabasePath(DB_NAME).absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        db.use { raw ->
            raw.execSQL("DROP TABLE IF EXISTS `cleanup_plan`")
            raw.execSQL("PRAGMA user_version = 29")
            // 删掉 room_master：schema 校验本就随版本号变更在 onUpgrade 里跑，不靠它触发；
            // 删表额外走到身份重写路径（Room 须重建 room_master_table 再写入新哈希）
            raw.execSQL("DROP TABLE IF EXISTS `room_master_table`")
        }
    }

    private fun queryLong(db: SupportSQLiteDatabase, sql: String): Long {
        db.query(sql).use { cursor ->
            assertTrue(cursor.moveToFirst())
            return cursor.getLong(0)
        }
    }

    private companion object {
        const val DB_NAME = "migration-2930-test.db"
    }
}
