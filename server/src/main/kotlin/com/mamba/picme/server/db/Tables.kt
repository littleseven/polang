package com.mamba.picme.server.db

import org.jetbrains.exposed.dao.id.IntIdTable
import org.jetbrains.exposed.sql.Table

object Rules : Table("rule") {
    val id = integer("id").autoIncrement()
    val scene = varchar("scene", 64)       // night/portrait/food/...
    val locale = varchar("locale", 16)     // zh/en/...
    val conditionJson = text("condition_json").nullable()
    val paramsJson = text("params_json")   // 推荐参数包
    val version = integer("version")
    val enabled = integer("enabled").default(1)
    override val primaryKey = PrimaryKey(id)

    init {
        // (scene, locale, version) 唯一：让 seed 的 INSERT OR IGNORE 真正幂等，重启不重复；
        // version 进键，仍允许同一 (scene, locale) 新版本热更（RuleEngine 取 version DESC）。
        uniqueIndex(scene, locale, version)
    }
}

object Assets : Table("asset") {
    val key = varchar("key", 128)
    val kind = varchar("kind", 32)         // model/filter/preset
    val version = integer("version")
    val size = long("size").nullable()
    val md5 = varchar("md5", 64).nullable()
    val cosBucket = varchar("cos_bucket", 128)
    val cosKey = varchar("cos_key", 256)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(key)
}

object TelemetryEvents : Table("telemetry_event") {
    val id = long("id").autoIncrement()
    val type = varchar("type", 64)
    val payloadJson = text("payload_json").nullable()
    /** 访客设备标识（X-Device-Id）：转化漏斗按设备串事件用；payload 内不含，只在此列 */
    val deviceId = varchar("device_id", 128).nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object LlmDailyCounters : Table("llm_daily_counter") {
    val day = varchar("day", 16)           // '2026-07-12'
    val tokens = long("tokens").default(0L)
    val costCny = double("cost_cny").default(0.0)
    val blocked = integer("blocked").default(0)
    override val primaryKey = PrimaryKey(day)
}

// ── 邮箱注册 + 试用额度 ──────────────────────────────────

object Accounts : Table("account") {
    val id = integer("id").autoIncrement()
    val email = varchar("email", 256)
    val tokenHash = varchar("token_hash", 64)          // SHA-256(token)
    val tokenPlain = varchar("token_plain", 128).default("") // 明文（管理员后台可见）；老用户为空
    val status = varchar("status", 16).default("active") // active | revoked
    val llmCallsUsed = integer("llm_calls_used").default(0)
    val llmCallsLimit = integer("llm_calls_limit").default(100) // 试用额度（次）
    val createdAt = long("created_at")
    val deletedAt = long("deleted_at").nullable()   // 软删除时间戳；NULL=未删除
    val lastPlatform = varchar("last_platform", 16).nullable() // 最近一次请求 X-Platform（android | ios | null=未见）；认证拦截器自愈更新
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(email)
        uniqueIndex(tokenHash)
    }
}

/**
 * 设备级登录 token（多设备同时在线，2026-12-04）。
 * 一次邮箱验证登录签发一行；同账号多设备各行其是、互不踢出。
 * 额度仍计在 account.llm_calls_used（账号级共享），本表只管「谁能证明自己是这个账号」。
 * account.token_hash/token_plain 保留为「最近签发」的展示位（后台用户列表掩码/复制），
 * 鉴权一律以本表为准（join account 判 status）。
 */
object AccountTokens : Table("account_token") {
    val id = integer("id").autoIncrement()
    val accountId = integer("account_id")
    val tokenHash = varchar("token_hash", 64)          // SHA-256(token)
    val tokenPlain = varchar("token_plain", 128).default("") // 明文（管理员后台可见）
    val deviceId = varchar("device_id", 128).default("") // 签发时 X-Device-Id；空=老客户端未上报
    val platform = varchar("platform", 16).nullable()  // android | ios | null
    val createdAt = long("created_at")
    val lastSeenAt = long("last_seen_at")
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(tokenHash)
        index(isUnique = false, accountId)
    }
}

object EmailVerifications : Table("email_verification") {
    val id = integer("id").autoIncrement()
    val email = varchar("email", 256)
    val code = varchar("code", 6)
    val status = varchar("status", 16).default("pending") // pending | used | expired
    val expiresAt = long("expires_at")
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

// ── 设备级匿名试用额度（未注册访客）─────────────────────────
object AnonymousDevices : Table("anonymous_device") {
    val id = integer("id").autoIncrement()
    val deviceId = varchar("device_id", 128)
    val llmCallsUsed = integer("llm_calls_used").default(0)
    val createdAt = long("created_at")
    val lastSeenAt = long("last_seen_at")
    val platform = varchar("platform", 16).nullable() // android | ios | null（老数据）
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(deviceId)
    }
}

// ── LLM 调用日志（管理后台唯一事实源）──────────────────────
// 每次 /v1/chat/completions（含被限流/超额拦截、上游错误）写一行。
// account 表的 llm_calls_used 继续只管「额度计数」，与此处的「分析用量」职责分离。
object LlmCallLogs : Table("llm_call_log") {
    val id = long("id").autoIncrement()
    val accountId = integer("account_id")
    val model = varchar("model", 128)
    val provider = varchar("provider", 32) // CLOUDFLARE | TOKENHUB
    val promptTokens = integer("prompt_tokens").nullable()
    val completionTokens = integer("completion_tokens").nullable()
    val totalTokens = integer("total_tokens").nullable()
    // prompt 前缀缓存命中 token 数（usage.prompt_tokens_details.cached_tokens，2026-10-17）；
    // null = 上游未上报（不可观测），0 = 上报但未命中
    val cachedTokens = integer("cached_tokens").nullable()
    val costCny = double("cost_cny").default(0.0)
    val respBytes = integer("resp_bytes").default(0)
    val status = varchar("status", 24) // ok | upstream_error | blocked_quota | blocked_rate
    val latencyMs = integer("latency_ms").nullable()
    val deviceId = varchar("device_id", 128).nullable()
    val platform = varchar("platform", 16).nullable() // android | ios | null（老数据）
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)

    init {
        index(isUnique = false, accountId, createdAt) // 用户详情按 account_id+时间查
        index(isUnique = false, createdAt)            // 概览/流量按时间聚合
    }
}

// ── LLM 渠道配置（管理后台 /admin/channels 管理，运行时热切换）─────────
object LlmChannels : Table("llm_channel") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 32)                 // 同时写入 llm_call_log.provider，故限 32
    val kind = varchar("kind", 16)                 // gateway | direct
    val baseUrl = varchar("base_url", 512)
    val authStyle = varchar("auth_style", 16)      // bearer | cf_aig
    val apiToken = text("api_token")               // 明文；UI 掩码
    val modelMapJson = text("model_map_json")      // {"请求名":"上游名"}
    val defaultModel = varchar("default_model", 128).default("")  // 兜底：model 不在 map 时回落到此上游模型；空=严格 400
    val balanceUrl = varchar("balance_url", 512).default("")        // 空 = 该渠道无余额 API
    val balanceJson = text("balance_json").default("")              // 上游响应原文（缓存）
    val balanceCheckedAt = long("balance_checked_at").nullable()    // 上次成功刷新时间
    val enabled = integer("enabled").default(1)
    val isActive = integer("is_active").default(0) // 不变量：≤ 一个为 1
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(name)
    }
}

// ── APK 上传历史 ──────────────────────────────────────
object ApkUploads : Table("apk_upload") {
    val id = integer("id").autoIncrement()
    val channel = varchar("channel", 16).default("release") // debug | release
    val version = varchar("version", 64)
    val fileName = varchar("file_name", 256)
    val fileSize = long("file_size")
    val status = varchar("status", 16).default("success") // success | failed
    val message = text("message").nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

// ── 服务端运行时设置（key-value；当前仅额度默认值，env 仅作首次播种）──
object ServerSettings : Table("server_setting") {
    val key = varchar("key", 48)
    val value = integer("value")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(key)
}

// `browser_sessions` 表由 migrations/011_browser_session.sql 创建，自 2026-12-02 云端浏览器网关退役后
// 为孤儿表：代码无读写点、不 DROP（历史数据；SchemaUtils.create 列表不再包含它）。

// ── AI 工程师模式账号白名单（空表 = 可诊断但不可交付代码；命中邮箱才放行写链路）──
object AiEngineerWhitelists : Table("ai_engineer_whitelist") {
    val id = integer("id").autoIncrement()
    val email = varchar("email", 256)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(email)
    }
}

// ── iOS UDID 登记（Ad-Hoc 自测分发：用户手动报 UDID）──
object IosUdidRegistrations : Table("ios_udid_registration") {
    val id = integer("id").autoIncrement()
    val udid = varchar("udid", 64)
    val nickname = varchar("nickname", 128).nullable()
    val createdAt = long("created_at")
    val status = varchar("status", 16).default("pending") // pending | enrolled
    override val primaryKey = PrimaryKey(id)
}

// ── 用户上报问题（关联 GitHub issue，全程脱敏）──
object ReportedIssues : IntIdTable("reported_issue") {
    val accountId = integer("account_id")
    val reporterEmail = varchar("reporter_email", 256)
    val category = varchar("category", 32)
    val title = varchar("title", 256)
    val description = text("description")
    val status = varchar("status", 16).default("open")
    val githubIssueNumber = integer("github_issue_number").nullable()
    val githubIssueUrl = varchar("github_issue_url", 512).default("")
    val sanitized = integer("sanitized").default(1) // 0=false, 1=true
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")

    init {
        index(isUnique = false, status, createdAt)
        index(isUnique = false, accountId, createdAt)
    }
}

