package com.mamba.picme.server.util

import com.mamba.picme.server.db.AccountTokens
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.Db
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files

/**
 * 测试用临时 SQLite：每次 init 建独立临时文件并建表，避免测试间共享状态。
 * Db 是单例（多次 init 替换 instance）；Gradle 测试默认串行，安全。
 */
object TestDb {
    fun init(vararg tables: Table) {
        val file = Files.createTempFile("picme-test-", ".db").toAbsolutePath().toString()
        Db.init(file)
        // account_token 是 account 的多设备伴随表（2026-12-04）：AccountService 签发/校验/删除全链路
        // 都会访问它，凡带 Accounts 的测试自动带上，避免漏配报 no such table
        val all: Array<Table> = if (tables.any { it == Accounts } && tables.none { it == AccountTokens }) {
            arrayOf(*tables, AccountTokens)
        } else {
            arrayOf(*tables)
        }
        transaction(Db.instance) {
            SchemaUtils.create(*all)
        }
    }
}
