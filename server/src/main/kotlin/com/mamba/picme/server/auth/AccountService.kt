package com.mamba.picme.server.auth

import com.mamba.picme.server.db.AccountTokens
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.EmailVerifications
import com.mamba.picme.server.db.LlmCallLogs
import kotlinx.coroutines.Dispatchers
import org.jetbrains.exposed.sql.JoinType
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import org.jetbrains.exposed.sql.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

object AccountService {

    private val random = SecureRandom()

    const val TOKEN_PREFIX = "pl-"
    private const val CODE_EXPIRY_MS = 10 * 60 * 1000L

    fun generateToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return TOKEN_PREFIX + bytes.joinToString("") { "%02x".format(it) }
    }

    fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun isTokenFormat(raw: String): Boolean =
        raw.startsWith(TOKEN_PREFIX) && raw.length > TOKEN_PREFIX.length + 16

    // ── Verification code ──

    suspend fun createVerification(email: String): String {
        val code = String.format("%06d", random.nextInt(1000000))
        val now = Instant.now().toEpochMilli()
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            EmailVerifications.update({
                EmailVerifications.email eq email and (EmailVerifications.status eq "pending")
            }) {
                it[status] = "expired"
            }
            EmailVerifications.insert {
                it[EmailVerifications.email] = email
                it[EmailVerifications.code] = code
                it[EmailVerifications.status] = "pending"
                it[EmailVerifications.expiresAt] = now + CODE_EXPIRY_MS
                it[EmailVerifications.createdAt] = now
            }
        }
        return code
    }

    suspend fun verifyCode(email: String, code: String): Boolean {
        val now = Instant.now().toEpochMilli()
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = EmailVerifications.selectAll()
                .where {
                    EmailVerifications.email eq email and
                        (EmailVerifications.code eq code) and
                        (EmailVerifications.status eq "pending")
                }
                .orderBy(EmailVerifications.createdAt to SortOrder.DESC)
                .firstOrNull() ?: return@newSuspendedTransaction false

            if (row[EmailVerifications.expiresAt] < now) {
                EmailVerifications.update({ EmailVerifications.id eq row[EmailVerifications.id] }) {
                    it[status] = "expired"
                }
                return@newSuspendedTransaction false
            }

            EmailVerifications.update({ EmailVerifications.id eq row[EmailVerifications.id] }) {
                it[status] = "used"
            }
            true
        }
    }

    // ── Account lifecycle ──

    data class AccountInfo(
        val token: String,
        val email: String,
        val llmCallsUsed: Int,
        val llmCallsLimit: Int,
    )

    /**
     * tokenHash → 所属 account 行（事务内）。
     * 优先查 account_token（多设备 SSOT），未命中再兜底 account.token_hash 单槽
     * （兼容回填前的瞬态窗口与直接写单槽的老路径）。
     */
    private fun Transaction.accountRowForTokenHash(tokenHash: String): ResultRow? {
        val joined = AccountTokens
            .join(Accounts, JoinType.INNER, additionalConstraint = { AccountTokens.accountId eq Accounts.id })
            .selectAll()
            .where { AccountTokens.tokenHash eq tokenHash }
            .firstOrNull()
        if (joined != null) return joined
        return Accounts.selectAll().where { Accounts.tokenHash eq tokenHash }.firstOrNull()
    }

    /**
     * 邮箱验证登录：签发设备级 token（多设备并存，2026-12-04）。
     * - 每次登录新插一行 account_token；同设备（X-Device-Id）重登先删旧行再插，每设备至多一条
     * - account.token_hash/token_plain 同步更新为「最近签发」展示位（后台用户列表掩码/复制用）
     * - 重登录**不再重置** llmCallsUsed（单槽时代「重登=刷新额度」是刷额度漏洞），
     *   也不覆盖 llmCallsLimit（保住管理员手工提额；freeQuota 仅首次开户写入）
     * - resetQuota=true 仅用于 Play 审核演示账号（审核员重复登录不可被额度卡死，见 AuthRoute）
     */
    suspend fun createOrRefresh(
        email: String,
        freeQuota: Int,
        deviceId: String = "",
        platform: String? = null,
        resetQuota: Boolean = false,
    ): AccountInfo {
        val token = generateToken()
        val tokenHash = sha256(token)
        val now = Instant.now().toEpochMilli()

        val (used, limit) = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val existing = Accounts.selectAll().where { Accounts.email eq email }.firstOrNull()
            val accountId: Int
            val usedNow: Int
            val limitNow: Int
            if (existing != null) {
                accountId = existing[Accounts.id]
                usedNow = if (resetQuota) 0 else existing[Accounts.llmCallsUsed]
                limitNow = existing[Accounts.llmCallsLimit]
                Accounts.update({ Accounts.id eq accountId }) {
                    it[Accounts.tokenHash] = tokenHash
                    it[Accounts.tokenPlain] = token
                    it[Accounts.status] = "active"
                    if (resetQuota) it[llmCallsUsed] = 0
                }
            } else {
                accountId = Accounts.insert {
                    it[Accounts.email] = email
                    it[Accounts.tokenHash] = tokenHash
                    it[Accounts.tokenPlain] = token
                    it[Accounts.status] = "active"
                    it[llmCallsUsed] = 0
                    it[llmCallsLimit] = freeQuota
                    it[createdAt] = now
                }[Accounts.id]
                usedNow = 0
                limitNow = freeQuota
            }
            if (deviceId.isNotBlank()) {
                AccountTokens.deleteWhere {
                    with(SqlExpressionBuilder) {
                        (AccountTokens.accountId eq accountId) and (AccountTokens.deviceId eq deviceId)
                    }
                }
            }
            AccountTokens.insert {
                it[AccountTokens.accountId] = accountId
                it[AccountTokens.tokenHash] = tokenHash
                it[AccountTokens.tokenPlain] = token
                it[AccountTokens.deviceId] = deviceId
                it[AccountTokens.platform] = platform
                it[AccountTokens.createdAt] = now
                it[AccountTokens.lastSeenAt] = now
            }
            usedNow to limitNow
        }
        return AccountInfo(token, email, used, limit)
    }

    // ── Account deletion（软删除 + 保留期清理）──

    /** 账号软删除后的保留期：90 天，期满由 purgeExpiredDeleted 物理清理。 */
    const val RETENTION_MS = 90L * 24 * 60 * 60 * 1000

    /**
     * 软删除当前 tokenHash 对应的 active 账号：
     * - status -> "deleted"，deleted_at 记录时间
     * - token_plain 清空（明文 token 不再需要）
     * - email 改写为 "deleted_<id>__<原email>"，释放 uniqueIndex(email)，
     *   使同邮箱可重新注册为全新账号
     * 返回是否命中 active 账号（false = tokenHash 无对应 active 账号，幂等）。
     */
    suspend fun softDelete(tokenHash: String): Boolean {
        val now = Instant.now().toEpochMilli()
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = accountRowForTokenHash(tokenHash)
                ?: return@newSuspendedTransaction false
            if (row[Accounts.status] != "active") return@newSuspendedTransaction false
            val id = row[Accounts.id]
            val origEmail = row[Accounts.email]
            Accounts.update({ Accounts.id eq id }) {
                it[status] = "deleted"
                it[deletedAt] = now
                it[tokenPlain] = ""
                it[email] = "deleted_${id}__${origEmail}"
            }
            // 该账号全部设备 token 一并失效（多设备）
            AccountTokens.deleteWhere { with(SqlExpressionBuilder) { AccountTokens.accountId eq id } }
            true
        }
    }

    /**
     * 物理清理超过保留期的已软删账号 + 其 llm_call_log。
     * 在 server 启动时调用一次（见 Application.kt）；返回清理条数。
     */
    suspend fun purgeExpiredDeleted(retentionMs: Long): Int {
        val cutoff = Instant.now().toEpochMilli() - retentionMs
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val ids = Accounts.selectAll().where {
                (Accounts.status eq "deleted") and (Accounts.deletedAt less cutoff)
            }.map { it[Accounts.id] }
            // deleteWhere lambda 内需显式 SqlExpressionBuilder scope（见 ChannelRepository 既有写法）
            ids.forEach { id ->
                LlmCallLogs.deleteWhere { with(SqlExpressionBuilder) { LlmCallLogs.accountId eq id } }
                AccountTokens.deleteWhere { with(SqlExpressionBuilder) { AccountTokens.accountId eq id } }
                Accounts.deleteWhere { with(SqlExpressionBuilder) { Accounts.id eq id } }
            }
            ids.size
        }
    }

    // ── Auth check ──

    data class AuthResult(val valid: Boolean, val tokenHash: String? = null, val email: String? = null)

    suspend fun validateToken(rawToken: String): AuthResult {
        if (!isTokenFormat(rawToken)) return AuthResult(false)
        val hash = sha256(rawToken)
        val row = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            accountRowForTokenHash(hash)
        } ?: return AuthResult(false)
        if (row[Accounts.status] != "active") return AuthResult(false)
        return AuthResult(true, hash, row[Accounts.email])
    }

    /**
     * 记录账号最近一次请求的 X-Platform（认证拦截器逐请求调用，自愈语义：值变化才落库）。
     * 背景：主聊天走云端 Agent 不写 llm_call_log，后台用户列表平台列无法从调用流水推导，
     * 故在账号维度直接维护「最后所见平台」。
     */
    /** token 行 last_seen_at 写频控制：间隔小于该值且 platform 未变化时不落库。 */
    private const val TOKEN_SEEN_WRITE_THROTTLE_MS = 60 * 60 * 1000L

    suspend fun touchLastPlatform(tokenHash: String, platform: String) {
        val now = Instant.now().toEpochMilli()
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            Accounts.update({
                Accounts.tokenHash eq tokenHash and
                    (Accounts.lastPlatform.isNull() or (Accounts.lastPlatform neq platform))
            }) {
                it[Accounts.lastPlatform] = platform
            }
            // 设备 token 行：platform 回填/变化，或 last_seen_at 超写频窗口才写（逐请求调用的热路径）
            AccountTokens.update({
                AccountTokens.tokenHash eq tokenHash and (
                    (AccountTokens.lastSeenAt less (now - TOKEN_SEEN_WRITE_THROTTLE_MS)) or
                        (AccountTokens.platform.isNull() or (AccountTokens.platform neq platform))
                    )
            }) {
                it[AccountTokens.lastSeenAt] = now
                it[AccountTokens.platform] = platform
            }
        }
    }

    /** tokenHash → account.id；用于 llm_call_log 写入归属。 */
    suspend fun idForTokenHash(tokenHash: String): Int? {
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            accountRowForTokenHash(tokenHash)?.let { it[Accounts.id] }
        }
    }

    /** 取账户完整 token（仅供后台用户列表「复制」端点；空明文返回 null）。 */
    suspend fun rawToken(id: Int): String? = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        Accounts.selectAll().where { Accounts.id eq id }.firstOrNull()
            ?.let { it[Accounts.tokenPlain].takeIf { plain -> plain.isNotEmpty() } }
    }

    // ── Admin lifecycle ──

    /**
     * 管理员变更账号状态：active / revoked。
     * 不可用于删除（删除请用 [adminSoftDelete] 或 [purgeAccount]）。
     * 返回是否命中并更新（false = 账号不存在或已是该状态）。
     */
    suspend fun setStatus(id: Int, status: String): Boolean {
        require(status in setOf("active", "revoked")) { "status must be active or revoked" }
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = Accounts.selectAll().where { Accounts.id eq id }.firstOrNull()
                ?: return@newSuspendedTransaction false
            if (row[Accounts.status] == status) return@newSuspendedTransaction false
            Accounts.update({ Accounts.id eq id }) {
                it[Accounts.status] = status
            }
            true
        }
    }

    /**
     * 管理员软删除：按账号 ID 执行与用户自删除相同的匿名化逻辑。
     * 同时删除该账号的 llm_call_log（仅含元数据，但保留 account_id 关联已无意义）。
     * 返回是否命中 active/revoked 账号。
     */
    suspend fun adminSoftDelete(id: Int): Boolean {
        val now = Instant.now().toEpochMilli()
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = Accounts.selectAll().where {
                Accounts.id eq id and ((Accounts.status eq "active") or (Accounts.status eq "revoked"))
            }.firstOrNull() ?: return@newSuspendedTransaction false
            val origEmail = row[Accounts.email]
            LlmCallLogs.deleteWhere { with(SqlExpressionBuilder) { LlmCallLogs.accountId eq id } }
            AccountTokens.deleteWhere { with(SqlExpressionBuilder) { AccountTokens.accountId eq id } }
            Accounts.update({ Accounts.id eq id }) {
                it[status] = "deleted"
                it[deletedAt] = now
                it[tokenPlain] = ""
                it[email] = "deleted_${id}__${origEmail}"
            }
            true
        }
    }

    /**
     * 管理员立即彻底删除账号及其全部调用日志（隐私合规「立即删除」）。
     * 返回是否命中并删除。
     */
    suspend fun purgeAccount(id: Int): Boolean {
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val exists = Accounts.selectAll().where { Accounts.id eq id }.firstOrNull() != null
            if (!exists) return@newSuspendedTransaction false
            LlmCallLogs.deleteWhere { with(SqlExpressionBuilder) { LlmCallLogs.accountId eq id } }
            AccountTokens.deleteWhere { with(SqlExpressionBuilder) { AccountTokens.accountId eq id } }
            Accounts.deleteWhere { with(SqlExpressionBuilder) { Accounts.id eq id } }
            true
        }
    }

    // ── Quota ──

    data class QuotaInfo(val email: String, val llmCallsUsed: Int, val llmCallsLimit: Int)

    suspend fun getQuota(tokenHash: String): QuotaInfo? {
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            accountRowForTokenHash(tokenHash)?.let {
                QuotaInfo(
                    email = it[Accounts.email],
                    llmCallsUsed = it[Accounts.llmCallsUsed],
                    llmCallsLimit = it[Accounts.llmCallsLimit],
                )
            }
        }
    }

    suspend fun checkAndIncrementQuota(tokenHash: String): Boolean {
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = accountRowForTokenHash(tokenHash)
                ?: return@newSuspendedTransaction false
            if (row[Accounts.status] != "active") return@newSuspendedTransaction false

            if (row[Accounts.llmCallsUsed] >= row[Accounts.llmCallsLimit]) {
                return@newSuspendedTransaction false
            }

            Accounts.update({ Accounts.id eq row[Accounts.id] }) {
                with(SqlExpressionBuilder) {
                    it[llmCallsUsed] = llmCallsUsed + 1
                }
            }
            true
        }
    }

    suspend fun revertQuota(tokenHash: String) {
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = accountRowForTokenHash(tokenHash) ?: return@newSuspendedTransaction
            if (row[Accounts.llmCallsUsed] > 0) {
                Accounts.update({ Accounts.id eq row[Accounts.id] }) {
                    with(SqlExpressionBuilder) {
                        it[llmCallsUsed] = llmCallsUsed - 1
                    }
                }
            }
        }
    }

    /**
     * 管理员重置已用额度：仅清零 llm_calls_used，保留 llm_calls_limit 与 llm_call_log 历史。
     * 返回是否命中账号（false = id 不存在）。
     */
    suspend fun resetQuota(id: Int): Boolean {
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = Accounts.selectAll().where { Accounts.id eq id }.firstOrNull()
                ?: return@newSuspendedTransaction false
            Accounts.update({ Accounts.id eq id }) { it[llmCallsUsed] = 0 }
            true
        }
    }

    /**
     * 管理员修改单账号调用上限。limit=0 即「禁用」（checkAndIncrementQuota: used(0) >= limit(0) → 恒拦截），
     * 等价于 revoke 但不失效 token。返回是否命中。
     */
    suspend fun setLimit(id: Int, limit: Int): Boolean {
        require(limit >= 0) { "limit must be >= 0" }
        return newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val rows = Accounts.update({ Accounts.id eq id }) { it[llmCallsLimit] = limit }
            rows > 0
        }
    }
}
