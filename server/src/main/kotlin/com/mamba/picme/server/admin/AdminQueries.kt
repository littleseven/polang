package com.mamba.picme.server.admin

import com.mamba.picme.server.agent.AgentEventPayload
import com.mamba.picme.server.agent.AgentEventPayloadCodec
import com.mamba.picme.server.agent.AgentEvents
import com.mamba.picme.server.agent.AgentSessions
import com.mamba.picme.server.analytics.Price
import com.mamba.picme.server.analytics.defaultPrices
import com.mamba.picme.server.db.AnonymousDevices
import com.mamba.picme.server.db.AccountTokens
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.ApkUploads
import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.IosUdidRegistrations
import com.mamba.picme.server.db.LlmCallLogs
import com.mamba.picme.server.db.TelemetryEvents
import com.mamba.picme.server.routes.TELEMETRY_TYPE_GALLERY_SCAN
import com.mamba.picme.server.routes.TELEMETRY_TYPE_MODELS_READY
import com.mamba.picme.server.routes.TELEMETRY_TYPE_MODEL_DOWNLOAD
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.JoinType
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.count
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNotNull
import org.jetbrains.exposed.sql.max
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import java.time.Instant
import java.time.ZoneOffset

// ── DTO ──────────────────────────────────────────────

data class OverviewRow(
    // 今日
    val totalUsers: Long,
    val newUsersToday: Long,
    val callsToday: Long,
    val tokensToday: Long,
    val costToday: Double,
    val bytesToday: Long,
    val blockedToday: Long,
    // 累计（新增）
    val totalDevices: Long,
    val totalCalls: Long,
    val totalTokens: Long,
    val totalCost: Double,
    // 新增：今日 error + 今日/昨日新增设备 + 昨日环比
    val errorsToday: Long = 0,
    val newDevicesToday: Long = 0,
    val callsYest: Long = 0,
    val tokensYest: Long = 0,
    val costYest: Double = 0.0,
    val blockedYest: Long = 0,
    val errorsYest: Long = 0,
    val newUsersYest: Long = 0,
    val newDevicesYest: Long = 0,
)

data class DayBucket(
    val day: String, // YYYY-MM-DD (UTC)
    val calls: Long,
    val blocked: Long,
    val promptTokens: Long,
    val completionTokens: Long,
    val totalTokens: Long,
    val cost: Double,
    val bytes: Long,
    val errors: Long = 0,
    // 用户维度（仅 rangeStats 填充；合计行的 activeUsers 为整窗去重数而非逐日求和）
    val newUsers: Long = 0,
    val activeUsers: Long = 0,
)

data class UserRow(
    val id: Int,
    val email: String,
    val status: String,
    val createdAt: Long,
    val calls: Long,
    val totalTokens: Long,
    val cost: Double,
    val lastActive: Long?,
    val apiTokenMasked: String,
    val hasToken: Boolean,
    val deviceIdMasked: String,
    val lastPlatform: String,
)

data class UserDetail(
    val id: Int,
    val email: String,
    val status: String,
    val createdAt: Long,
    val llmCallsUsed: Int,
    val llmCallsLimit: Int,
    val calls: Long,
    val totalTokens: Long,
    val cost: Double,
    val blocked: Long,
    val bytes: Long,
    val lastActive: Long?,
)

data class CallRow(
    val id: Long,
    val model: String,
    val provider: String,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
    val cachedTokens: Int?,
    val costCny: Double,
    val respBytes: Int,
    val status: String,
    val latencyMs: Int?,
    val createdAt: Long,
)

/** M2 管理后台推理追溯：llm_call_log 全量流水行（含账号维度，跨用户列表用）。 */
data class LlmCallListRow(
    val id: Long,
    val accountId: Int,
    val emailMasked: String?, // null = 账号已注销
    val model: String,
    val provider: String,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val cachedTokens: Int?,
    val costCny: Double,
    val status: String,
    val latencyMs: Int?,
    val platform: String?,
    val createdAt: Long,
)

/** 技能调试合成会话 model 标记（AdminRoutes 建会话 / AdminQueries 历史查询同源）。 */
internal const val SKILL_DEBUG_MODEL = "skill-debug"

/** 技能调试历史行（0.9.32）：会话摘要 + 首条测试消息 + 首个 load_skill 技能名 + 终态/耗时。 */
data class SkillDebugHistoryRow(
    val session: AgentSessionRow,
    val testMessage: String?,     // 首条 user message 原文（截断归视图层）
    val skillName: String?,       // 首个 load_skill 调用的 name 参数（未触发 = null）
    val finishReason: String?,    // null = 运行中
    val elapsedMs: Long?,         // finish - 首条 user message（与结果页同口径）
    val hasFinalProgram: Boolean, // 有最终 assistant 消息 = final-program 端点可取数（扫码预览门控）
)

/** M2 管理后台 Agent 会话列表行。stalled 判定（lastEventAt >30min）归视图层。 */
data class AgentSessionRow(
    val id: String,                 // 对外 uuid
    val userLabel: String,          // 脱敏邮箱；无关联账号（含已注销）= tokenHash 前 8 位
    val status: String,
    val channelKind: String,
    val model: String,
    val eventCount: Long,
    val lastEventAt: Long?,         // stalled 判定用（视图层 >30min）
    val createdAt: Long,
    val updatedAt: Long,
    val seq: Long,                  // before_seq 分页游标（路由取末行 seq）
)

/** M2 管理后台 Agent 事件回放行。payload decode 失败 = null（视图降级显示截断原文，此时 payloadRaw 带原文）。 */
data class AgentEventRow(
    val id: Long,
    val type: String,
    val source: String,
    val role: String,
    val parentId: Long?,
    val payload: AgentEventPayload?,
    /** 仅 decode 失败时填原始 payloadJson（成功时保持 null，不复制大文本——html_card 可达 128k 字符）。 */
    val payloadRaw: String? = null,
    val createdAt: Long,
)

data class DeviceRow(
    val id: Int,
    val deviceIdMasked: String,
    val llmCallsUsed: Int,
    val createdAt: Long,
    val lastSeenAt: Long,
    val platform: String?,
)

data class ChannelUsage(
    val provider: String,
    val calls: Long,
    val tokens: Long,
    val cost: Double,
)

data class DimStat(val key: String, val calls: Long, val tokens: Long, val cost: Double)

data class TopStat(val id: Int, val label: String, val calls: Long, val tokens: Long, val cost: Double)

data class LatencyStats(val count: Int, val p50: Int, val p95: Int)

data class CostSplit(val promptCost: Double, val completionCost: Double)

/**
 * 概览页用户看板。活跃口径：窗口内有 LLM 调用（llm_call_log 任意状态）或云端 Agent 会话
 * （agent_session 按 token_hash 回查账号）；已注销账号不计入活跃，保证 活跃 ≤ 注册。
 * 窗口均按 UTC+8 自然日：今日 / 近 7 日（含今日）/ 近 30 日（含今日）。
 */
data class UserOverview(
    val activeAccounts: Long,
    val revokedAccounts: Long,
    val deletedAccounts: Long,
    val quotaExhausted: Long,           // active 且 limit>0 且 used>=limit（撞到付费墙的用户）
    val dau: Long,
    val dauYest: Long,
    val wau: Long,
    val mau: Long,
    val returning7d: Long,              // wau 中注册早于 7 日窗口起点的（回访而非新用户）
    val platformUsers: Map<String, Long>,   // key ∈ PLATFORM_KEYS（android | ios | unknown）
    val platformDevices: Map<String, Long>,
    val activeDevices7d: Long,          // anonymous_device.last_seen_at 或 llm_call_log.device_id 落在近 7 日
) {
    /** 注册用户 = active + revoked（与 [OverviewRow.totalUsers] 同口径，不含已注销）。 */
    val totalAccounts: Long get() = activeAccounts + revokedAccounts
}

/** 平台维度键闭集（账号 last_platform / 设备 platform 归一化；未知值归 unknown）。 */
internal val PLATFORM_KEYS = listOf("android", "ios", "unknown")

internal fun platformKey(raw: String?): String = when (raw?.lowercase()) {
    "android" -> "android"; "ios" -> "ios"; else -> "unknown"
}

data class RangeStats(
    val days: List<DayBucket>,
    val byModel: List<DimStat>,
    val byProvider: List<DimStat>,
    val topUsers: List<TopStat>,
    val topDevices: List<TopStat>,
    val latency: LatencyStats,
    val totals: DayBucket,
    val costSplit: CostSplit = CostSplit(0.0, 0.0),
)

// ── 模型下载遥测（分地区成功率，2026-11-22）─────────────────────

/** 一条 model_download 遥测事件的解析结果（payload 契约见 TelemetryRoute/客户端 DownloadTelemetryReporter） */
data class ModelDownloadEvent(
    val modelId: String,
    val outcome: String,          // completed | failed | cancelled
    val errorClass: String?,      // integrity | http | io | unknown（failed 时）
    val bytes: Long,
    val durationMs: Long,
    val networkType: String,      // wifi | cellular | other
    val region: String,           // 端侧 Locale.country（网络出口地区的代理指标）
    val appVersion: String,
    val channel: String,
    val source: String?,          // modelscope | hf-mirror（客户端 0.9.53+ 上报；旧事件为 null）
)

/** 分地区聚合行：successRate 只按 completed/failed 计，cancelled（用户主动）单列不计入分母 */
data class DownloadRegionStatRow(
    val region: String,
    val completed: Long,
    val failed: Long,
    val cancelled: Long,
    val integrityFailed: Long,
    val avgSpeedKbps: Double,     // 仅 completed 事件的 bytes/durationMs 均值；无样本为 0
) {
    val successRate: Double
        get() = if (completed + failed == 0L) 0.0 else completed.toDouble() / (completed + failed)
}

/** 转化漏斗一级：到达设备数 + 相对上一级的转化率（第一级为 null） */
data class FunnelRow(
    val stage: String,
    val label: String,
    val devices: Long,
    val conversionFromPrev: Double?,
)

/** 漏斗阶段全集（顺序即漏斗顺序）；钻取路由的 stage 白名单同源 */
internal val FUNNEL_STAGES = listOf("download", "ready", "scan_started", "scan_completed")
internal val FUNNEL_STAGE_LABELS = listOf("开始下载模型", "必备模型就绪", "扫描启动", "扫描完成")

/** 漏斗下钻页：某级转化摘要 + 分地区明细 + 设备清单（第一级=到达设备，其余=相对上级的流失设备） */
data class FunnelDrillRow(
    val stage: String,
    val label: String,
    val prevStage: String?,          // null = 第一级（无上级转化语义）
    val prevLabel: String?,
    val reachedPrev: Long,           // 第一级时等于 reachedThis
    val reachedThis: Long,
    val byRegion: List<FunnelDrillRegionRow>,
    val devices: List<FunnelDrillDeviceRow>,
    val devicesTruncated: Boolean,   // 设备清单超过上限被截断
) {
    /** 级间转化率；第一级或上级为 0 时 null */
    val conversion: Double?
        get() = if (prevStage == null || reachedPrev == 0L) null else reachedThis.toDouble() / reachedPrev
}

/** 下钻分地区行：地区 = 设备最近一次 model_download 事件的 region；无 download 事件归 unknown */
data class FunnelDrillRegionRow(
    val region: String,
    val reachedPrev: Long,
    val reachedThis: Long,
) {
    val conversionFromPrev: Double?
        get() = if (reachedPrev == 0L) null else reachedThis.toDouble() / reachedPrev
    val dropped: Long get() = reachedPrev - reachedThis
}

/** 下钻设备行（device_id 已脱敏）；models = 窗口内观测到的下载模型集合 */
data class FunnelDrillDeviceRow(
    val deviceIdMasked: String,
    val region: String,
    val models: List<String>,
    val appVersion: String,
    val lastEventAt: Long,
)

/** 分地区×分模型聚合行（2026-11-22）：定位「哪个模型在哪个地区卡下载」 */
data class DownloadModelStatRow(
    val modelId: String,
    val region: String,
    val completed: Long,
    val failed: Long,
    val cancelled: Long,
    val avgDurationMs: Long,    // 仅 completed 事件均值；无样本为 0
    val avgSpeedKbps: Double,   // 仅 completed 事件均值；无样本为 0
    val sizeBytes: Long,        // 模型体积：全事件 bytes 最大值（终态事件上报的是模型总大小）；无样本为 0
    val sources: List<String>,  // 观测到的下载源（modelscope / hf-mirror）；旧客户端事件无 source 时为空
) {
    val successRate: Double
        get() = if (completed + failed == 0L) 0.0 else completed.toDouble() / (completed + failed)
}

/** 解析 model_download 事件 payload；缺 modelId/outcome 或 JSON 非法返回 null（坏事件静默跳过，不拖垮整页统计） */
internal fun parseModelDownloadEvent(payloadJson: String?): ModelDownloadEvent? {
    if (payloadJson.isNullOrBlank()) return null
    val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(payloadJson) as? JsonObject }
        .getOrNull() ?: return null
    fun str(key: String): String? = (obj[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    fun num(key: String): Long = (obj[key] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
    val modelId = str("modelId") ?: return null
    val outcome = str("outcome") ?: return null
    return ModelDownloadEvent(
        modelId = modelId,
        outcome = outcome,
        errorClass = str("errorClass"),
        bytes = num("bytes"),
        durationMs = num("durationMs"),
        networkType = str("networkType") ?: "other",
        region = str("region") ?: "unknown",
        appVersion = str("appVersion") ?: "",
        channel = str("channel") ?: "",
        source = str("source"),
    )
}

// ── Queries（自然日按 UTC+8；内部后台够用。聚合在内存做，trial 规模毫秒级）──

object AdminQueries {
    private const val DAY_MS = 86_400_000L

    private val CN = ZoneOffset.ofHours(8)

    private fun startOfDayMs(ms: Long): Long =
        Instant.ofEpochMilli(ms).atZone(CN).toLocalDate().atStartOfDay(CN).toInstant().toEpochMilli()

    private fun startOfTodayMs(now: Long): Long = startOfDayMs(now)

    private fun epochDay(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(CN).toLocalDate().toString()

    suspend fun overview(now: Long): OverviewRow = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val startToday = startOfTodayMs(now)
        val startYest = startToday - DAY_MS
        val totalUsers = Accounts.selectAll().where {
            (Accounts.status eq "active") or (Accounts.status eq "revoked")
        }.count()
        val totalDevices = AnonymousDevices.selectAll().count()
        val newToday = Accounts.selectAll().where { Accounts.createdAt greaterEq startToday }.count()
        val newYest = Accounts.selectAll().where { Accounts.createdAt greaterEq startYest }.count() - newToday
        val newDevicesToday = AnonymousDevices.selectAll().where { AnonymousDevices.createdAt greaterEq startToday }.count()
        val newDevicesYest =
            AnonymousDevices.selectAll().where { AnonymousDevices.createdAt greaterEq startYest }.count() - newDevicesToday

        // 今日 + 昨日（UTC+8 自然日）；tokens/cost/bytes 跨所有行累加（与原逻辑一致）
        var callsToday = 0L
        var blockedToday = 0L
        var errorsToday = 0L
        var tokensToday = 0L
        var costToday = 0.0
        var bytesToday = 0L
        var callsYest = 0L
        var blockedYest = 0L
        var errorsYest = 0L
        var tokensYest = 0L
        var costYest = 0.0
        LlmCallLogs.selectAll().where { LlmCallLogs.createdAt greaterEq startYest }.forEach { r ->
            val s = r[LlmCallLogs.status]
            val isToday = r[LlmCallLogs.createdAt] >= startToday
            val tokens = r[LlmCallLogs.totalTokens]?.toLong() ?: 0L
            val cost = r[LlmCallLogs.costCny]
            if (isToday) {
                if (s == "ok") callsToday += 1
                if (s.startsWith("blocked_")) blockedToday += 1
                if (s == "upstream_error") errorsToday += 1
                tokensToday += tokens
                costToday += cost
                bytesToday += r[LlmCallLogs.respBytes].toLong()
            } else {
                if (s == "ok") callsYest += 1
                if (s.startsWith("blocked_")) blockedYest += 1
                if (s == "upstream_error") errorsYest += 1
                tokensYest += tokens
                costYest += cost
            }
        }

        // 累计（仅 ok 行，全量）
        var totalCalls = 0L
        var totalTokens = 0L
        var totalCost = 0.0
        LlmCallLogs.selectAll().where { LlmCallLogs.status eq "ok" }.forEach { r ->
            totalCalls += 1
            totalTokens += r[LlmCallLogs.totalTokens]?.toLong() ?: 0L
            totalCost += r[LlmCallLogs.costCny]
        }

        OverviewRow(
            totalUsers = totalUsers,
            newUsersToday = newToday,
            callsToday = callsToday,
            tokensToday = tokensToday,
            costToday = costToday,
            bytesToday = bytesToday,
            blockedToday = blockedToday,
            totalDevices = totalDevices,
            totalCalls = totalCalls,
            totalTokens = totalTokens,
            totalCost = totalCost,
            errorsToday = errorsToday,
            newDevicesToday = newDevicesToday,
            callsYest = callsYest,
            tokensYest = tokensYest,
            costYest = costYest,
            blockedYest = blockedYest,
            errorsYest = errorsYest,
            newUsersYest = newYest,
            newDevicesYest = newDevicesYest,
        )
    }

    /** 概览页用户看板：账号状态/额度/平台、DAU/WAU/MAU、回访、活跃设备。单事务四次扫描（trial 规模毫秒级）。 */
    suspend fun userOverview(now: Long): UserOverview = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val startToday = startOfTodayMs(now)
        val startYest = startToday - DAY_MS
        val since7 = startToday - 6 * DAY_MS
        val since30 = startToday - 29 * DAY_MS

        var active = 0L
        var revoked = 0L
        var deleted = 0L
        var exhausted = 0L
        val createdAtById = HashMap<Int, Long>()
        val liveIds = HashSet<Int>()
        val idByTokenHash = HashMap<String, Int>()
        val platformUsers = HashMap<String, Long>()
        Accounts.selectAll().forEach { a ->
            val id = a[Accounts.id]
            when (a[Accounts.status]) {
                "active" -> { active++; liveIds += id }
                "revoked" -> { revoked++; liveIds += id }
                else -> deleted++
            }
            val limit = a[Accounts.llmCallsLimit]
            if (a[Accounts.status] == "active" && limit > 0 && a[Accounts.llmCallsUsed] >= limit) exhausted++
            createdAtById[id] = a[Accounts.createdAt]
            idByTokenHash[a[Accounts.tokenHash]] = id
            if (id in liveIds) platformUsers.bump(platformKey(a[Accounts.lastPlatform]))
        }
        // 多设备（2026-12-04）：agent_session.token_hash 可能命中任一设备 token，并集回查
        AccountTokens.selectAll().forEach { t ->
            idByTokenHash[t[AccountTokens.tokenHash]] = t[AccountTokens.accountId]
        }

        val todaySet = HashSet<Int>()
        val yestSet = HashSet<Int>()
        val w7Set = HashSet<Int>()
        val m30Set = HashSet<Int>()
        val dev7 = HashSet<String>()
        fun mark(id: Int, t: Long) {
            if (id !in liveIds) return
            if (t >= since30) m30Set += id
            if (t >= since7) w7Set += id
            if (t >= startToday) todaySet += id else if (t >= startYest) yestSet += id
        }
        LlmCallLogs.selectAll().where { LlmCallLogs.createdAt greaterEq since30 }.forEach { r ->
            val t = r[LlmCallLogs.createdAt]
            mark(r[LlmCallLogs.accountId], t)
            if (t >= since7) r[LlmCallLogs.deviceId]?.let { dev7 += it }
        }
        // 云端 Agent 路径不写 llm_call_log：会话按 token_hash 回查账号；活动时间取创建/最近状态变更的较晚者
        AgentSessions.selectAll().where { AgentSessions.updatedAt greaterEq since30 }.forEach { s ->
            val id = idByTokenHash[s[AgentSessions.tokenHash]] ?: return@forEach
            mark(id, maxOf(s[AgentSessions.createdAt], s[AgentSessions.updatedAt]))
        }

        val platformDevices = HashMap<String, Long>()
        AnonymousDevices.selectAll().forEach { d ->
            platformDevices.bump(platformKey(d[AnonymousDevices.platform]))
            if (d[AnonymousDevices.lastSeenAt] >= since7) dev7 += d[AnonymousDevices.deviceId]
        }

        UserOverview(
            activeAccounts = active,
            revokedAccounts = revoked,
            deletedAccounts = deleted,
            quotaExhausted = exhausted,
            dau = todaySet.size.toLong(),
            dauYest = yestSet.size.toLong(),
            wau = w7Set.size.toLong(),
            mau = m30Set.size.toLong(),
            returning7d = w7Set.count { (createdAtById[it] ?: 0L) < since7 }.toLong(),
            platformUsers = PLATFORM_KEYS.associateWith { platformUsers[it] ?: 0L },
            platformDevices = PLATFORM_KEYS.associateWith { platformDevices[it] ?: 0L },
            activeDevices7d = dev7.size.toLong(),
        )
    }

    /** 按 provider 聚合成功调用消耗（全量）。供渠道页展示。 */
    suspend fun channelUsage(): Map<String, ChannelUsage> = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val acc = HashMap<String, ChannelUsage>()
        LlmCallLogs.selectAll().where { LlmCallLogs.status eq "ok" }.forEach { r ->
            val p = r[LlmCallLogs.provider]
            val tokens = r[LlmCallLogs.totalTokens]?.toLong() ?: 0L
            val cost = r[LlmCallLogs.costCny]
            val cur = acc[p]
            acc[p] = if (cur == null) ChannelUsage(p, 1, tokens, cost)
            else ChannelUsage(p, cur.calls + 1, cur.tokens + tokens, cur.cost + cost)
        }
        acc
    }

    suspend fun dailySeries(days: Int, now: Long): List<DayBucket> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val startToday = startOfTodayMs(now)
            val since = startToday - (days - 1) * DAY_MS
            val acc = LinkedHashMap<String, DayAcc>()
            for (i in 0 until days) {
                val dayStart = startToday - (days - 1 - i) * DAY_MS
                acc[epochDay(dayStart)] = DayAcc()
            }
            LlmCallLogs.selectAll().where { LlmCallLogs.createdAt greaterEq since }.forEach { r ->
                val a = acc[epochDay(r[LlmCallLogs.createdAt])] ?: return@forEach
                val status = r[LlmCallLogs.status]
                if (status == "ok") a.calls += 1L
                if (status.startsWith("blocked_")) a.blocked += 1L
                if (status == "upstream_error") a.errors += 1L
                a.promptTokens += r[LlmCallLogs.promptTokens]?.toLong() ?: 0L
                a.completionTokens += r[LlmCallLogs.completionTokens]?.toLong() ?: 0L
                a.totalTokens += r[LlmCallLogs.totalTokens]?.toLong() ?: 0L
                a.cost += r[LlmCallLogs.costCny]
                a.bytes += r[LlmCallLogs.respBytes].toLong()
            }
            acc.map { (day, a) ->
                DayBucket(day, a.calls, a.blocked, a.promptTokens, a.completionTokens, a.totalTokens, a.cost, a.bytes, a.errors)
            }
        }

    /** 对所选天数范围单次扫描，内存扇出每日序列（含新增/活跃用户）+ 模型/渠道分布 + Top 用户/设备 + 延迟分位 + 合计。 */
    suspend fun rangeStats(days: Int, now: Long, prices: Map<String, Price> = defaultPrices()): RangeStats = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val startToday = startOfTodayMs(now)
        val since = startToday - (days - 1) * DAY_MS
        val dayAcc = LinkedHashMap<String, DayAcc>()
        for (i in 0 until days) {
            val ds = startToday - (days - 1 - i) * DAY_MS
            dayAcc[epochDay(ds)] = DayAcc()
        }
        val byModel = HashMap<String, DimAcc>()
        val byProvider = HashMap<String, DimAcc>()
        val userAcc = HashMap<Int, DimAcc>()
        val devAcc = HashMap<String, DimAcc>()
        val latencies = ArrayList<Int>()
        var promptCost = 0.0
        var completionCost = 0.0
        // 用户维度（活跃口径与 userOverview 一致：已注销不计；Agent 会话经 token_hash 回查账号）
        val liveIds = HashSet<Int>()
        val idByTokenHash = HashMap<String, Int>()
        Accounts.selectAll().forEach { a ->
            val id = a[Accounts.id]
            if (a[Accounts.status] == "active" || a[Accounts.status] == "revoked") liveIds += id
            idByTokenHash[a[Accounts.tokenHash]] = id
            dayAcc[epochDay(a[Accounts.createdAt])]?.let { it.newUsers += 1L }
        }
        // 多设备（2026-12-04）：agent_session.token_hash 可能命中任一设备 token，并集回查
        AccountTokens.selectAll().forEach { t ->
            idByTokenHash[t[AccountTokens.tokenHash]] = t[AccountTokens.accountId]
        }
        LlmCallLogs.selectAll().where { LlmCallLogs.createdAt greaterEq since }.forEach { r ->
            val t = r[LlmCallLogs.createdAt]
            val status = r[LlmCallLogs.status]
            val tokens = r[LlmCallLogs.totalTokens]?.toLong() ?: 0L
            val cost = r[LlmCallLogs.costCny]
            val bytes = r[LlmCallLogs.respBytes].toLong()
            dayAcc[epochDay(t)]?.let { a ->
                if (status == "ok") a.calls += 1L
                if (status.startsWith("blocked_")) a.blocked += 1L
                if (status == "upstream_error") a.errors += 1L
                a.promptTokens += r[LlmCallLogs.promptTokens]?.toLong() ?: 0L
                a.completionTokens += r[LlmCallLogs.completionTokens]?.toLong() ?: 0L
                a.totalTokens += tokens
                a.cost += cost
                a.bytes += bytes
                r[LlmCallLogs.accountId].takeIf { it in liveIds }?.let { a.activeIds += it }
            }
            if (status == "ok") {
                byModel.acc(r[LlmCallLogs.model]).add(1, tokens, cost)
                byProvider.acc(r[LlmCallLogs.provider]).add(1, tokens, cost)
                userAcc.acc(r[LlmCallLogs.accountId]).add(1, tokens, cost)
                r[LlmCallLogs.deviceId]?.let { devAcc.acc(it).add(1, tokens, cost) }
                r[LlmCallLogs.latencyMs]?.let { latencies.add(it) }
                prices[r[LlmCallLogs.model]]?.let { p ->
                    promptCost += (r[LlmCallLogs.promptTokens] ?: 0) / 1_000_000.0 * p.inPerMillion
                    completionCost += (r[LlmCallLogs.completionTokens] ?: 0) / 1_000_000.0 * p.outPerMillion
                }
            }
        }
        AgentSessions.selectAll().where { AgentSessions.updatedAt greaterEq since }.forEach { s ->
            val id = idByTokenHash[s[AgentSessions.tokenHash]]?.takeIf { it in liveIds } ?: return@forEach
            val t = maxOf(s[AgentSessions.createdAt], s[AgentSessions.updatedAt])
            dayAcc[epochDay(t)]?.let { it.activeIds += id }
        }
        val dayBuckets = dayAcc.map { (day, a) ->
            DayBucket(day, a.calls, a.blocked, a.promptTokens, a.completionTokens, a.totalTokens, a.cost, a.bytes, a.errors, a.newUsers, a.activeIds.size.toLong())
        }
        val ta = DayAcc()
        dayAcc.values.forEach { a ->
            ta.calls += a.calls; ta.blocked += a.blocked; ta.errors += a.errors
            ta.promptTokens += a.promptTokens; ta.completionTokens += a.completionTokens
            ta.totalTokens += a.totalTokens; ta.cost += a.cost; ta.bytes += a.bytes
            ta.newUsers += a.newUsers; ta.activeIds += a.activeIds
        }
        val totals = DayBucket("合计", ta.calls, ta.blocked, ta.promptTokens, ta.completionTokens, ta.totalTokens, ta.cost, ta.bytes, ta.errors, ta.newUsers, ta.activeIds.size.toLong())
        val topUserEntries = userAcc.entries.sortedByDescending { it.value.calls }.take(5)
        val emailById = if (topUserEntries.isEmpty()) emptyMap()
        else Accounts.selectAll().where { Accounts.id inList topUserEntries.map { it.key } }
            .associate { it[Accounts.id] to it[Accounts.email] }
        val topUsers = topUserEntries.map { e ->
            TopStat(e.key, maskEmail(emailById[e.key] ?: "#${e.key}"), e.value.calls, e.value.tokens, e.value.cost)
        }
        val topDevices = devAcc.entries.sortedByDescending { it.value.calls }.take(5)
            .map { e -> TopStat(0, maskDeviceId(e.key), e.value.calls, e.value.tokens, e.value.cost) }
        val lat = if (latencies.isEmpty()) LatencyStats(0, 0, 0)
        else { latencies.sort(); val n = latencies.size; LatencyStats(n, latencies[(0.50 * (n - 1)).toInt()], latencies[(0.95 * (n - 1)).toInt()]) }
        RangeStats(
            days = dayBuckets,
            byModel = byModel.map { DimStat(it.key, it.value.calls, it.value.tokens, it.value.cost) },
            byProvider = byProvider.map { DimStat(it.key, it.value.calls, it.value.tokens, it.value.cost) },
            topUsers = topUsers,
            topDevices = topDevices,
            latency = lat,
            totals = totals,
            costSplit = CostSplit(promptCost, completionCost),
        )
    }

    suspend fun usersList(): List<UserRow> = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val calls = HashMap<Int, Long>()
        val tokens = HashMap<Int, Long>()
        val cost = HashMap<Int, Double>()
        val lastDevTime = HashMap<Int, Long>()
        val lastDeviceId = HashMap<Int, String>()
        val lastPlatform = HashMap<Int, String>()
        LlmCallLogs.selectAll().where { LlmCallLogs.status eq "ok" }.forEach { r ->
            val id = r[LlmCallLogs.accountId]
            calls[id] = (calls[id] ?: 0L) + 1
            tokens[id] = (tokens[id] ?: 0L) + (r[LlmCallLogs.totalTokens]?.toLong() ?: 0L)
            cost[id] = (cost[id] ?: 0.0) + r[LlmCallLogs.costCny]
            val dev = r[LlmCallLogs.deviceId]
            if (dev != null) {
                val t = r[LlmCallLogs.createdAt]
                if (lastDevTime[id]?.let { t > it } != false) {
                    lastDevTime[id] = t
                    lastDeviceId[id] = dev
                }
            }
            r[LlmCallLogs.platform]?.let { p -> lastPlatform[id] = p }
        }
        val lastActive = HashMap<Int, Long>()
        LlmCallLogs.selectAll().forEach { r ->
            val id = r[LlmCallLogs.accountId]
            val t = r[LlmCallLogs.createdAt]
            val cur = lastActive[id]
            if (cur == null || t > cur) lastActive[id] = t
        }
        Accounts.selectAll().orderBy(Accounts.createdAt to SortOrder.DESC).map { a ->
            val id = a[Accounts.id]
            UserRow(
                id = id,
                email = a[Accounts.email],
                status = a[Accounts.status],
                createdAt = a[Accounts.createdAt],
                calls = calls[id] ?: 0L,
                totalTokens = tokens[id] ?: 0L,
                cost = cost[id] ?: 0.0,
                lastActive = lastActive[id],
                apiTokenMasked = maskToken(a[Accounts.tokenPlain]),
                hasToken = a[Accounts.tokenPlain].isNotEmpty(),
                deviceIdMasked = lastDeviceId[id]?.let { maskDeviceId(it) } ?: "—",
                // 优先账号维度「最后所见平台」（覆盖云端 Agent 用户——该路径不写 llm_call_log）；
                // llm_call_log 推导值作未迁移老数据的兜底
                lastPlatform = a[Accounts.lastPlatform] ?: lastPlatform[id] ?: "—",
            )
        }
    }

    suspend fun userDetail(id: Int): UserDetail? = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val acc = Accounts.selectAll().where { Accounts.id eq id }.firstOrNull()
            ?: return@newSuspendedTransaction null
        var calls = 0L
        var blocked = 0L
        var tokens = 0L
        var cost = 0.0
        var bytes = 0L
        var lastActive: Long? = null
        LlmCallLogs.selectAll().where { LlmCallLogs.accountId eq id }.forEach { r ->
            val s = r[LlmCallLogs.status]
            if (s == "ok") calls += 1
            if (s.startsWith("blocked_")) blocked += 1
            tokens += r[LlmCallLogs.totalTokens]?.toLong() ?: 0L
            cost += r[LlmCallLogs.costCny]
            bytes += r[LlmCallLogs.respBytes].toLong()
            val t = r[LlmCallLogs.createdAt]
            if (lastActive == null || t > lastActive!!) lastActive = t
        }
        UserDetail(
            id = id,
            email = acc[Accounts.email],
            status = acc[Accounts.status],
            createdAt = acc[Accounts.createdAt],
            llmCallsUsed = acc[Accounts.llmCallsUsed],
            llmCallsLimit = acc[Accounts.llmCallsLimit],
            calls = calls,
            totalTokens = tokens,
            cost = cost,
            blocked = blocked,
            bytes = bytes,
            lastActive = lastActive,
        )
    }

    suspend fun recentCalls(accountId: Int, limit: Int): List<CallRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            LlmCallLogs.selectAll().where { LlmCallLogs.accountId eq accountId }
                .orderBy(LlmCallLogs.createdAt to SortOrder.DESC)
                .limit(limit)
                .map { r ->
                    CallRow(
                        id = r[LlmCallLogs.id],
                        model = r[LlmCallLogs.model],
                        provider = r[LlmCallLogs.provider],
                        promptTokens = r[LlmCallLogs.promptTokens],
                        completionTokens = r[LlmCallLogs.completionTokens],
                        totalTokens = r[LlmCallLogs.totalTokens],
                        cachedTokens = r[LlmCallLogs.cachedTokens],
                        costCny = r[LlmCallLogs.costCny],
                        respBytes = r[LlmCallLogs.respBytes],
                        status = r[LlmCallLogs.status],
                        latencyMs = r[LlmCallLogs.latencyMs],
                        createdAt = r[LlmCallLogs.createdAt],
                    )
                }
        }

    suspend fun devicesList(limit: Int = 1000, platform: String? = null): List<DeviceRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val query = if (!platform.isNullOrBlank()) {
                AnonymousDevices.selectAll().where { AnonymousDevices.platform eq platform }
            } else {
                AnonymousDevices.selectAll()
            }
            query
                .orderBy(AnonymousDevices.lastSeenAt to SortOrder.DESC)
                .limit(limit)
                .map { r ->
                    DeviceRow(
                        id = r[AnonymousDevices.id],
                        deviceIdMasked = maskDeviceId(r[AnonymousDevices.deviceId]),
                        llmCallsUsed = r[AnonymousDevices.llmCallsUsed],
                        createdAt = r[AnonymousDevices.createdAt],
                        lastSeenAt = r[AnonymousDevices.lastSeenAt],
                        platform = r[AnonymousDevices.platform],
                    )
                }
        }

    suspend fun deviceRawId(id: Int): String? = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        AnonymousDevices.selectAll().where { AnonymousDevices.id eq id }
            .firstOrNull()?.get(AnonymousDevices.deviceId)
    }

    suspend fun usersCount(): Long = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        Accounts.selectAll().count()
    }

    suspend fun devicesCount(): Long = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        AnonymousDevices.selectAll().count()
    }

    /**
     * 模型下载遥测聚合：读 [TelemetryEvents] 中 type=model_download 的行，内存解析 payload 分组。
     * 不走 SQL json_extract：事件量小（每模型每次下载一行），内存聚合换来 payload 契约解析的
     * 类型安全与可测性；days 限定窗口防表无限增长后的慢查询。
     */
    suspend fun modelDownloadStats(days: Int = 30, now: Long = System.currentTimeMillis()): List<DownloadRegionStatRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val since = now - days * DAY_MS
            val acc = linkedMapOf<String, RegionAcc>()
            TelemetryEvents.selectAll()
                .where { (TelemetryEvents.type eq TELEMETRY_TYPE_MODEL_DOWNLOAD) and (TelemetryEvents.createdAt greaterEq since) }
                .forEach { row ->
                    val ev = parseModelDownloadEvent(row[TelemetryEvents.payloadJson]) ?: return@forEach
                    val a = acc.getOrPut(ev.region) { RegionAcc() }
                    when (ev.outcome) {
                        "completed" -> {
                            a.completed++
                            if (ev.durationMs > 0 && ev.bytes > 0) {
                                a.speedSumKbps += ev.bytes / 1024.0 / (ev.durationMs / 1000.0)
                                a.speedSamples++
                            }
                        }
                        "failed" -> {
                            a.failed++
                            if (ev.errorClass == "integrity") a.integrityFailed++
                        }
                        "cancelled" -> a.cancelled++
                    }
                }
            acc.map { (region, a) ->
                DownloadRegionStatRow(
                    region = region,
                    completed = a.completed,
                    failed = a.failed,
                    cancelled = a.cancelled,
                    integrityFailed = a.integrityFailed,
                    avgSpeedKbps = if (a.speedSamples == 0L) 0.0 else a.speedSumKbps / a.speedSamples,
                )
            }.sortedByDescending { it.completed + it.failed }
        }

    private class RegionAcc {
        var completed = 0L
        var failed = 0L
        var cancelled = 0L
        var integrityFailed = 0L
        var speedSumKbps = 0.0
        var speedSamples = 0L
    }

    /**
     * 分地区×分模型聚合（2026-11-22）：与 [modelDownloadStats] 同数据源同口径，
     * 分组键多一维 modelId，回答「哪个模型在哪个地区成功率低/耗时长」。
     */
    suspend fun modelDownloadStatsByModel(days: Int = 30, now: Long = System.currentTimeMillis()): List<DownloadModelStatRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val since = now - days * DAY_MS
            val acc = linkedMapOf<Pair<String, String>, ModelAcc>()
            TelemetryEvents.selectAll()
                .where { (TelemetryEvents.type eq TELEMETRY_TYPE_MODEL_DOWNLOAD) and (TelemetryEvents.createdAt greaterEq since) }
                .forEach { row ->
                    val ev = parseModelDownloadEvent(row[TelemetryEvents.payloadJson]) ?: return@forEach
                    val a = acc.getOrPut(ev.modelId to ev.region) { ModelAcc() }
                    if (ev.bytes > 0) a.sizeBytes = maxOf(a.sizeBytes, ev.bytes)
                    ev.source?.let { a.sources += it }
                    when (ev.outcome) {
                        "completed" -> {
                            a.completed++
                            if (ev.durationMs > 0) {
                                a.durationSumMs += ev.durationMs
                                a.durationSamples++
                            }
                            if (ev.durationMs > 0 && ev.bytes > 0) {
                                a.speedSumKbps += ev.bytes / 1024.0 / (ev.durationMs / 1000.0)
                                a.speedSamples++
                            }
                        }
                        "failed" -> a.failed++
                        "cancelled" -> a.cancelled++
                    }
                }
            acc.map { (key, a) ->
                DownloadModelStatRow(
                    modelId = key.first,
                    region = key.second,
                    completed = a.completed,
                    failed = a.failed,
                    cancelled = a.cancelled,
                    avgDurationMs = if (a.durationSamples == 0L) 0L else a.durationSumMs / a.durationSamples,
                    avgSpeedKbps = if (a.speedSamples == 0L) 0.0 else a.speedSumKbps / a.speedSamples,
                    sizeBytes = a.sizeBytes,
                    sources = a.sources.toList(),
                )
            }.sortedWith(compareBy({ it.modelId }, { -(it.completed + it.failed) }, { it.region }))
        }

    private class ModelAcc {
        var completed = 0L
        var failed = 0L
        var cancelled = 0L
        var durationSumMs = 0L
        var durationSamples = 0L
        var speedSumKbps = 0.0
        var speedSamples = 0L
        var sizeBytes = 0L
        val sources = sortedSetOf<String>()
    }

    /**
     * 转化漏斗（2026-11-28 起累计口径）：装机后「模型下载 → 必备模型就绪 → 扫描启动 → 扫描完成」
     * 的按设备到达数——用户里程碑语义「多少人达成过该级」，统计全部时间，不受 days 窗口影响
     * （窗口口径下老设备的就绪事件落在窗口外，级间转化会出现 >100% 倒挂，与里程碑语义不符）。
     * 设备串联靠 telemetry_event.device_id（X-Device-Id）；无 deviceId 的历史行不参与。
     * 漏斗读数口径：到达过该级即计入（不严格按时序——events 按设备聚合后时序噪声不影响级间差值结论）。
     */
    suspend fun telemetryFunnel(): List<FunnelRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val deviceStages = mutableMapOf<String, MutableSet<String>>()
            TelemetryEvents.selectAll()
                .where {
                    (TelemetryEvents.type inList listOf(
                        TELEMETRY_TYPE_MODEL_DOWNLOAD, TELEMETRY_TYPE_MODELS_READY, TELEMETRY_TYPE_GALLERY_SCAN,
                    )) and (TelemetryEvents.deviceId.isNotNull())
                }
                .forEach { row ->
                    val device = row[TelemetryEvents.deviceId] ?: return@forEach
                    val stages = deviceStages.getOrPut(device) { mutableSetOf() }
                    when (row[TelemetryEvents.type]) {
                        TELEMETRY_TYPE_MODEL_DOWNLOAD -> stages.add("download")
                        TELEMETRY_TYPE_MODELS_READY -> stages.add("ready")
                        TELEMETRY_TYPE_GALLERY_SCAN -> {
                            val phase = scanPhaseOf(row[TelemetryEvents.payloadJson])
                            if (phase == "started") stages.add("scan_started")
                            if (phase == "completed") stages.add("scan_completed")
                        }
                    }
                }
            val counts = FUNNEL_STAGES
                .map { stage -> deviceStages.values.count { stage in it }.toLong() }
            counts.mapIndexed { i, n ->
                FunnelRow(
                    stage = FUNNEL_STAGES[i],
                    label = FUNNEL_STAGE_LABELS[i],
                    devices = n,
                    conversionFromPrev = if (i == 0 || counts[i - 1] == 0L) null else n.toDouble() / counts[i - 1],
                )
            }
        }

    /**
     * 漏斗下钻（2026-11-28）：某级的分地区转化明细 + 设备清单。与 [telemetryFunnel] 同累计口径
     * （全部时间、到达过即计入、不严格按时序）。
     * 第一级（download）设备清单 = 到达设备；其余级 = 到达上级但未到达本级的流失设备。
     * 地区/App 版本归因：设备最近一次 model_download 事件的 region/appVersion；无 download 事件归 unknown/空。
     * stage 非法返回 null（路由层 404）。
     */
    suspend fun telemetryFunnelDrill(
        stage: String,
        deviceLimit: Int = 200,
    ): FunnelDrillRow? = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        val stageIdx = FUNNEL_STAGES.indexOf(stage)
        if (stageIdx < 0) return@newSuspendedTransaction null
        val prevStage = FUNNEL_STAGES.getOrNull(stageIdx - 1)

        val devices = mutableMapOf<String, DeviceFunnelAcc>()
        TelemetryEvents.selectAll()
            .where {
                (TelemetryEvents.type inList listOf(
                    TELEMETRY_TYPE_MODEL_DOWNLOAD, TELEMETRY_TYPE_MODELS_READY, TELEMETRY_TYPE_GALLERY_SCAN,
                )) and (TelemetryEvents.deviceId.isNotNull())
            }
            .forEach { row ->
                val deviceId = row[TelemetryEvents.deviceId] ?: return@forEach
                val acc = devices.getOrPut(deviceId) { DeviceFunnelAcc() }
                val at = row[TelemetryEvents.createdAt]
                if (at > acc.lastEventAt) acc.lastEventAt = at
                when (row[TelemetryEvents.type]) {
                    TELEMETRY_TYPE_MODEL_DOWNLOAD -> {
                        acc.stages.add("download")
                        parseModelDownloadEvent(row[TelemetryEvents.payloadJson])?.let { ev ->
                            acc.models.add(ev.modelId)
                            if (at >= acc.attributedAt) {
                                acc.attributedAt = at
                                acc.region = ev.region
                                acc.appVersion = ev.appVersion
                            }
                        }
                    }
                    TELEMETRY_TYPE_MODELS_READY -> acc.stages.add("ready")
                    TELEMETRY_TYPE_GALLERY_SCAN -> {
                        when (scanPhaseOf(row[TelemetryEvents.payloadJson])) {
                            "started" -> acc.stages.add("scan_started")
                            "completed" -> acc.stages.add("scan_completed")
                        }
                    }
                }
            }

        fun reached(s: String, d: DeviceFunnelAcc) = s in d.stages
        val reachedThis = devices.values.count { reached(stage, it) }.toLong()
        val reachedPrev = prevStage?.let { p -> devices.values.count { reached(p, it) }.toLong() } ?: reachedThis

        // 分地区：到达上级（第一级=到达本级）的设备按归因地区聚合两级到达数
        data class RegionAcc(var prev: Long = 0L, var cur: Long = 0L)
        val byRegionAcc = mutableMapOf<String, RegionAcc>()
        devices.values.forEach { d ->
            val inScope = if (prevStage == null) reached(stage, d) else reached(prevStage, d)
            if (!inScope) return@forEach
            val acc = byRegionAcc.getOrPut(d.region ?: "unknown") { RegionAcc() }
            acc.prev++
            if (reached(stage, d)) acc.cur++
        }
        val byRegion = byRegionAcc.entries
            .map { (region, a) -> FunnelDrillRegionRow(region, a.prev, a.cur) }
            .sortedByDescending { it.reachedPrev }

        // 设备清单：第一级=到达本级；其余=到达上级未达本级（流失）。按最后事件倒序截断
        val drilled = devices.entries
            .filter { (_, d) ->
                if (prevStage == null) reached(stage, d) else reached(prevStage, d) && !reached(stage, d)
            }
            .sortedByDescending { it.value.lastEventAt }
        val deviceRows = drilled.take(deviceLimit).map { (id, d) ->
            FunnelDrillDeviceRow(
                deviceIdMasked = maskDeviceId(id),
                region = d.region ?: "unknown",
                models = d.models.toList(),
                appVersion = d.appVersion,
                lastEventAt = d.lastEventAt,
            )
        }

        FunnelDrillRow(
            stage = stage,
            label = FUNNEL_STAGE_LABELS[stageIdx],
            prevStage = prevStage,
            prevLabel = prevStage?.let { FUNNEL_STAGE_LABELS[stageIdx - 1] },
            reachedPrev = reachedPrev,
            reachedThis = reachedThis,
            byRegion = byRegion,
            devices = deviceRows,
            devicesTruncated = drilled.size > deviceLimit,
        )
    }

    /** 漏斗下钻的设备侧累积器：阶段集合 + 最近一次 download 事件的归因（地区/版本）+ 模型集合 */
    private class DeviceFunnelAcc {
        val stages = mutableSetOf<String>()
        val models = sortedSetOf<String>()
        var region: String? = null
        var appVersion: String = ""
        var attributedAt = -1L
        var lastEventAt = 0L
    }

    /** 提取 gallery_scan 事件的 phase 字段；坏事件返回 null */
    private fun scanPhaseOf(payloadJson: String?): String? {
        if (payloadJson.isNullOrBlank()) return null
        val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(payloadJson) as? JsonObject }
            .getOrNull() ?: return null
        return (obj["phase"] as? JsonPrimitive)?.content
    }

    private class DayAcc {
        var calls = 0L
        var blocked = 0L
        var promptTokens = 0L
        var completionTokens = 0L
        var totalTokens = 0L
        var cost = 0.0
        var bytes = 0L
        var errors = 0L
        var newUsers = 0L
        val activeIds = HashSet<Int>()
    }

    private class DimAcc {
        var calls = 0L
        var tokens = 0L
        var cost = 0.0
        fun add(c: Long, t: Long, co: Double) {
            calls += c; tokens += t; cost += co
        }
    }

    private fun <K> HashMap<K, DimAcc>.acc(key: K): DimAcc = get(key) ?: DimAcc().also { put(key, it) }

    private fun MutableMap<String, Long>.bump(key: String, by: Long = 1L) {
        this[key] = (this[key] ?: 0L) + by
    }

    private fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        return if (at <= 1) email else email.substring(0, 1) + "***" + email.substring(at)
    }

    data class ApkUploadRow(
        val id: Int,
        val channel: String,
        val version: String,
        val fileName: String,
        val fileSize: Long,
        val status: String,
        val message: String?,
        val createdAt: Long,
    )

    suspend fun apkUploadHistory(limit: Int = 50): List<ApkUploadRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            ApkUploads.selectAll()
                .orderBy(ApkUploads.createdAt to SortOrder.DESC)
                .limit(limit)
                .map { r ->
                    ApkUploadRow(
                        id = r[ApkUploads.id],
                        channel = r[ApkUploads.channel],
                        version = r[ApkUploads.version],
                        fileName = r[ApkUploads.fileName],
                        fileSize = r[ApkUploads.fileSize],
                        status = r[ApkUploads.status],
                        message = r[ApkUploads.message],
                        createdAt = r[ApkUploads.createdAt],
                    )
                }
        }

    data class IosUdidRow(
        val id: Int,
        val udid: String,
        val nickname: String?,
        val createdAt: Long,
        val status: String,
    )

    suspend fun iosUdidList(): List<IosUdidRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            IosUdidRegistrations.selectAll()
                .orderBy(IosUdidRegistrations.createdAt to SortOrder.DESC)
                .map { r ->
                    IosUdidRow(
                        id = r[IosUdidRegistrations.id],
                        udid = r[IosUdidRegistrations.udid],
                        nickname = r[IosUdidRegistrations.nickname],
                        createdAt = r[IosUdidRegistrations.createdAt],
                        status = r[IosUdidRegistrations.status],
                    )
                }
        }

    /** 与 ChannelRepository.maskToken 同形：前4+••••+后4 便于辨认；空 → 「—」。 */
    private fun maskToken(token: String): String = when {
        token.isEmpty() -> "—"
        token.length <= 8 -> "••••" + token.takeLast(4)
        else -> token.take(4) + "••••" + token.takeLast(4)
    }

    /** device_id 掩码:前 6 + •••• + 后 4;长度 ≤ 10 时只露后 4。与 [maskToken] 同形。 */
    private fun maskDeviceId(deviceId: String): String = when {
        deviceId.length <= 10 -> "••••" + deviceId.takeLast(4)
        else -> deviceId.take(6) + "••••" + deviceId.takeLast(4)
    }

    // ── M2: 管理后台推理追溯 ──────────────────────────────────

    /**
     * llm_call_log 全量流水，id 倒序游标分页（before = 严格小于；传 null 取最新页）。
     * 筛选均可空；leftJoin account 取邮箱脱敏，账号已注销（deletedAt 非空）或 join 未命中 → emailMasked = null（「已注销」由视图层渲染）。
     */
    suspend fun llmCalls(
        before: Long?,
        limit: Int = 50,
        status: String? = null,
        provider: String? = null,
        model: String? = null,
        accountId: Int? = null,
    ): List<LlmCallListRow> = newSuspendedTransaction(Dispatchers.IO, Db.instance) {
        LlmCallLogs
            .join(Accounts, JoinType.LEFT, onColumn = LlmCallLogs.accountId, otherColumn = Accounts.id)
            .selectAll()
            .where {
                var cond: Op<Boolean> = Op.TRUE
                before?.let { cond = cond and (LlmCallLogs.id less it) }
                status?.let { cond = cond and (LlmCallLogs.status eq it) }
                provider?.let { cond = cond and (LlmCallLogs.provider eq it) }
                model?.let { cond = cond and (LlmCallLogs.model eq it) }
                accountId?.let { cond = cond and (LlmCallLogs.accountId eq it) }
                cond
            }
            .orderBy(LlmCallLogs.id to SortOrder.DESC)
            .limit(limit)
            .map { r ->
                val deleted = r.getOrNull(Accounts.deletedAt) != null
                LlmCallListRow(
                    id = r[LlmCallLogs.id],
                    accountId = r[LlmCallLogs.accountId],
                    emailMasked = if (deleted) null else r.getOrNull(Accounts.email)?.let { maskEmail(it) },
                    model = r[LlmCallLogs.model],
                    provider = r[LlmCallLogs.provider],
                    promptTokens = r[LlmCallLogs.promptTokens],
                    completionTokens = r[LlmCallLogs.completionTokens],
                    cachedTokens = r[LlmCallLogs.cachedTokens],
                    costCny = r[LlmCallLogs.costCny],
                    status = r[LlmCallLogs.status],
                    latencyMs = r[LlmCallLogs.latencyMs],
                    platform = r[LlmCallLogs.platform],
                    createdAt = r[LlmCallLogs.createdAt],
                )
            }
    }

    /**
     * Agent 会话列表，seq 倒序游标分页（beforeSeq = 严格小于；传 null 取最新页）。
     * accountId 经该账号全部 tokenHash 过滤（多设备：account_token 全量 + Accounts.tokenHash 展示位并集；
     * 账号不存在 → 空列表）。
     * userLabel：tokenHash 能关联到未注销账号 → 脱敏邮箱，否则 tokenHash 前 8 位。
     */
    suspend fun agentSessions(beforeSeq: Long?, limit: Int = 50, accountId: Int? = null): List<AgentSessionRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val tokenHashFilter: List<String>? = if (accountId != null) {
                val accountRow = Accounts.selectAll().where { Accounts.id eq accountId }.firstOrNull()
                    ?: return@newSuspendedTransaction emptyList()
                val hashes = AccountTokens.selectAll().where { AccountTokens.accountId eq accountId }
                    .map { it[AccountTokens.tokenHash] }.toMutableSet()
                hashes += accountRow[Accounts.tokenHash]
                hashes.toList()
            } else null
            val rows = AgentSessions.selectAll()
                .where {
                    var cond: Op<Boolean> = Op.TRUE
                    beforeSeq?.let { cond = cond and (AgentSessions.seq less it) }
                    tokenHashFilter?.let { cond = cond and (AgentSessions.tokenHash inList it) }
                    cond
                }
                .orderBy(AgentSessions.seq to SortOrder.DESC)
                .limit(limit)
                .toList()
            buildSessionRows(rows)
        }

    /**
     * 技能调试历史（0.9.32）：model=skill-debug 合成会话 seq 倒序留底。
     * 每行聚合首条测试消息 / 首个 load_skill 技能名 / 终态耗时——事件列只取小 payload
     * 类型（message/action/finish；observation 正文、html_card 大文档不进本查询）。
     */
    suspend fun skillDebugHistory(limit: Int = 20): List<SkillDebugHistoryRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val rows = AgentSessions.selectAll()
                .where { AgentSessions.model eq SKILL_DEBUG_MODEL }
                .orderBy(AgentSessions.seq to SortOrder.DESC)
                .limit(limit)
                .toList()
            val sessions = buildSessionRows(rows)
            if (sessions.isEmpty()) return@newSuspendedTransaction emptyList()
            val events = AgentEvents.selectAll()
                .where {
                    (AgentEvents.sessionId inList sessions.map { it.id }) and
                        (AgentEvents.type inList listOf("message", "action", "finish"))
                }
                .orderBy(AgentEvents.id to SortOrder.ASC)
                .map { r ->
                    DebugEv(
                        sessionId = r[AgentEvents.sessionId],
                        role = r[AgentEvents.role],
                        payload = runCatching { AgentEventPayloadCodec.decode(r[AgentEvents.payloadJson]) }.getOrNull(),
                        createdAt = r[AgentEvents.createdAt],
                    )
                }
                .groupBy { it.sessionId }
            // 扫码预览门控（0.9.38）：有最终 assistant 消息的会话才可被 final-program 端点
            // 取数（与 AgentRoutes final-program 判定同口径 type=message & role=assistant）。
            // 只取 sessionId 不取 payload，保持本查询轻量。
            val finalProgramSessionIds = AgentEvents.select(AgentEvents.sessionId)
                .where {
                    (AgentEvents.sessionId inList sessions.map { it.id }) and
                        (AgentEvents.type inList listOf("message", "artifact")) and
                        (AgentEvents.role eq "assistant")
                }
                .withDistinct()
                .map { it[AgentEvents.sessionId] }
                .toSet()
            sessions.map { s ->
                val evs = events[s.id].orEmpty()
                val userMsg = evs.firstOrNull { it.role == "user" && it.payload is AgentEventPayload.Message }
                val loadSkillArgs = evs.mapNotNull { it.payload as? AgentEventPayload.Action }
                    .firstOrNull { it.tool == "load_skill" }?.argsJson
                val finish = evs.lastOrNull { it.payload is AgentEventPayload.Finish }
                SkillDebugHistoryRow(
                    session = s,
                    testMessage = (userMsg?.payload as? AgentEventPayload.Message)?.content,
                    skillName = loadSkillArgs?.let { SKILL_NAME_IN_ARGS.find(it)?.groupValues?.get(1) },
                    finishReason = (finish?.payload as? AgentEventPayload.Finish)?.reason,
                    elapsedMs = if (finish != null && userMsg != null) finish.createdAt - userMsg.createdAt else null,
                    hasFinalProgram = s.id in finalProgramSessionIds,
                )
            }
        }

    /** load_skill argsJson（`{"name":"html-card"}`）的技能名提取。 */
    private val SKILL_NAME_IN_ARGS = Regex(""""name"\s*:\s*"([^"]+)"""")

    private data class DebugEv(
        val sessionId: String,
        val role: String,
        val payload: AgentEventPayload?,
        val createdAt: Long,
    )

    /** 单会话摘要（详情页头部）；未知 sessionId → null。 */
    suspend fun agentSessionSummary(sessionId: String): AgentSessionRow? =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            val row = AgentSessions.selectAll().where { AgentSessions.id eq sessionId }.firstOrNull()
                ?: return@newSuspendedTransaction null
            buildSessionRows(listOf(row)).single()
        }

    /**
     * 会话事件回放，id 升序（after = 严格大于），limit 上限 200。
     * 全量保留：孤儿 observation（actionEventId=0 门控拦截痕迹）不过滤。
     * payload 逐行 runCatching decode，失败 → null（视图降级显示截断原文）。
     */
    suspend fun agentSessionEvents(sessionId: String, after: Long = 0, limit: Int = 200): List<AgentEventRow> =
        newSuspendedTransaction(Dispatchers.IO, Db.instance) {
            AgentEvents.selectAll()
                .where { (AgentEvents.sessionId eq sessionId) and (AgentEvents.id greater after) }
                .orderBy(AgentEvents.id to SortOrder.ASC)
                .limit(limit.coerceIn(1, 200))
                .map { r ->
                    val raw = r[AgentEvents.payloadJson]
                    val decoded = runCatching { AgentEventPayloadCodec.decode(raw) }.getOrNull()
                    AgentEventRow(
                        id = r[AgentEvents.id],
                        type = r[AgentEvents.type],
                        source = r[AgentEvents.eventSource],
                        role = r[AgentEvents.role],
                        parentId = r[AgentEvents.parentId],
                        payload = decoded,
                        payloadRaw = if (decoded == null) raw else null,
                        createdAt = r[AgentEvents.createdAt],
                    )
                }
        }

    /**
     * 会话行组装：eventCount/lastEventAt 走一次按 sessionId 分组的聚合查询
     * （DB 端 group by，不物化 payload_json——html_card 载荷可达 128k 字符，2G 盒子红线）；
     * userLabel 走一次 tokenHash inList 批量查账号。
     */
    private fun buildSessionRows(rows: List<ResultRow>): List<AgentSessionRow> {
        if (rows.isEmpty()) return emptyList()
        val sessionIds = rows.map { it[AgentSessions.id] }
        val eventCountExpr = AgentEvents.id.count()
        val lastEventExpr = AgentEvents.createdAt.max()
        val stats = AgentEvents
            .select(AgentEvents.sessionId, eventCountExpr, lastEventExpr)
            .where { AgentEvents.sessionId inList sessionIds }
            .groupBy(AgentEvents.sessionId)
            .associate { it[AgentEvents.sessionId] to (it[eventCountExpr] to it[lastEventExpr]) }
        val hashes = rows.map { it[AgentSessions.tokenHash] }.distinct()
        // 多设备（2026-12-04）：tokenHash 可能命中 Accounts 展示位或任一 account_token 设备行
        val accountsByHash = HashMap<String, Pair<String, Long?>>()
        Accounts.selectAll()
            .where { Accounts.tokenHash inList hashes }
            .forEach { accountsByHash[it[Accounts.tokenHash]] = it[Accounts.email] to it[Accounts.deletedAt] }
        AccountTokens
            .join(Accounts, JoinType.INNER, additionalConstraint = { AccountTokens.accountId eq Accounts.id })
            .selectAll()
            .where { AccountTokens.tokenHash inList hashes }
            .forEach { accountsByHash[it[AccountTokens.tokenHash]] = it[Accounts.email] to it[Accounts.deletedAt] }
        return rows.map { r ->
            val uuid = r[AgentSessions.id]
            val hash = r[AgentSessions.tokenHash]
            val account = accountsByHash[hash]
            // 已注销账号（deletedAt 非空）按未关联处理，回落 tokenHash 前 8
            val label = if (account != null && account.second == null) maskEmail(account.first) else hash.take(8)
            val (eventCount, lastEventAt) = stats[uuid] ?: (0L to null)
            AgentSessionRow(
                id = uuid,
                userLabel = label,
                status = r[AgentSessions.status],
                channelKind = r[AgentSessions.channelKind],
                model = r[AgentSessions.model],
                eventCount = eventCount,
                lastEventAt = lastEventAt,
                createdAt = r[AgentSessions.createdAt],
                updatedAt = r[AgentSessions.updatedAt],
                seq = r[AgentSessions.seq],
            )
        }
    }
}
