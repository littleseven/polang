package com.mamba.picme.server

import com.mamba.picme.agent.core.platform.logging.Logger as AgentCoreLogger
import com.mamba.picme.server.admin.adminRoute
import com.mamba.picme.server.agent.AgentBridgeRegistry
import com.mamba.picme.server.agent.AgentExecutorFactory
import com.mamba.picme.server.agent.AgentRoundGate
import com.mamba.picme.server.agent.AgentRunner
import com.mamba.picme.server.agent.ServerToolDispatcher
import com.mamba.picme.server.agent.SkillCenter
import com.mamba.picme.server.agent.agentRoute
import com.mamba.picme.server.agent.hybrid.HybridLeaseRegistry
import com.mamba.picme.server.agent.hybrid.hybridControlRoute
import com.mamba.picme.server.agent.hybrid.hybridTurnRoute
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.auth.APP_CHANNEL_HEADER
import com.mamba.picme.server.auth.APP_TOKEN_HEADER
import com.mamba.picme.server.auth.DEVICE_ID_HEADER
import com.mamba.picme.server.auth.EmailService
import com.mamba.picme.server.byok.ByokCatalogCenter
import com.mamba.picme.server.auth.PLATFORM_HEADER
import com.mamba.picme.server.config.AppConfig
import com.mamba.picme.server.config.SettingsService
import com.mamba.picme.server.cos.CosService
import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.Migrations
import com.mamba.picme.server.issue.GitHubIssueClient
import com.mamba.picme.server.issue.IssueReportService
import com.mamba.picme.server.llm.LlmProxy
import com.mamba.picme.server.llm.ChannelRegistry
import com.mamba.picme.server.llm.ChannelBalanceService
import com.mamba.picme.server.llm.llmRoute
import com.mamba.picme.server.websearch.WebSearchService
import com.mamba.picme.server.ratelimit.RateLimiter
import com.mamba.picme.server.routes.DebugQuotaBypassKey
import com.mamba.picme.server.routes.DeviceIdKey
import com.mamba.picme.server.routes.EmailKey
import com.mamba.picme.server.routes.PlatformKey
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.routes.accountDeletionRoute
import com.mamba.picme.server.routes.appLatestRoute
import com.mamba.picme.server.routes.guestDeletionRoute
import com.mamba.picme.server.routes.authRoute
import com.mamba.picme.server.routes.byokCatalogRoute
import com.mamba.picme.server.routes.skillRoute
import com.mamba.picme.server.routes.claudeChatRoute
import com.mamba.picme.server.routes.claudeDeliverRoute
import com.mamba.picme.server.routes.claudeEngineerAvailabilityRoute
import com.mamba.picme.server.routes.claudeToolResultRoute
import com.mamba.picme.server.routes.issueReportRoute
import com.mamba.picme.server.routes.downloadRoute
import com.mamba.picme.server.routes.healthzRoute
import com.mamba.picme.server.routes.iosDownloadRoute
import com.mamba.picme.server.routes.quotaRoute
import com.mamba.picme.server.routes.webSearchRoute
import com.mamba.picme.server.routes.recommendRoute
import com.mamba.picme.server.routes.telemetryRoute
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

private val logger = LoggerFactory.getLogger("picme-server")

/**
 * shared [AgentCoreLogger] 的 slf4j delegate：U1 上提后 shared 侧 openui 校验栈
 * （OpenUiLayoutNormalizer/OpenUiTurnNativeContract）日志走 companion 的 println
 * 兜底，旁路 logback（无时间戳/级别路由）。logger 名 = tag，与上提前 server 侧
 * `LoggerFactory.getLogger("picme-agent")` 形态对齐；级别过滤交 slf4j 各调用点，
 * isLogEnabled 恒 true 不做前置门控。
 */
internal class Slf4jAgentCoreLogger : AgentCoreLogger {
    override fun d(tag: String, message: String) = LoggerFactory.getLogger(tag).debug(message)
    override fun i(tag: String, message: String) = LoggerFactory.getLogger(tag).info(message)
    override fun w(tag: String, message: String) = LoggerFactory.getLogger(tag).warn(message)
    override fun w(tag: String, message: String, throwable: Throwable) = LoggerFactory.getLogger(tag).warn(message, throwable)
    override fun e(tag: String, message: String, throwable: Throwable?) = LoggerFactory.getLogger(tag).error(message, throwable)
    override fun isLogEnabled(tag: String): Boolean = true
}

/** 组合根注入（main 最早执行，先于任何 agent 跑轮触发 shared 日志）。 */
internal fun installSharedLoggerDelegate() {
    AgentCoreLogger.setDelegate(Slf4jAgentCoreLogger())
}

val appJson = Json { prettyPrint = false; ignoreUnknownKeys = true; encodeDefaults = true }

fun main() {
    installSharedLoggerDelegate()
    val config = AppConfig.load()
    Db.init(config.dbPath)
    Migrations.run(config)
    runBlocking { ChannelRegistry.reload() }
    runBlocking { SettingsService.load() }
    runBlocking {
        val purged = AccountService.purgeExpiredDeleted(AccountService.RETENTION_MS)
        logger.info("Purged $purged expired deleted accounts (retention=${AccountService.RETENTION_MS}ms)")
    }
    embeddedServer(CIO, port = config.port, host = config.host) {
        module(config)
    }.start(wait = true)
}

// Public routes that don't require token auth
private val publicRoutes = setOf(
    "/healthz",
    "/auth/email/send",
    "/auth/email/verify",
    "/api/app/latest",
    "/v1/byok/catalog",
    "/download",
    "/download/ios",
    "/download/ios/manifest.plist",
    "/download/ios/udid",
    "/guest/device",
)

fun Application.module(config: AppConfig) {
    install(CallLogging) { level = Level.INFO }
    install(DefaultHeaders)
    install(ContentNegotiation) { json(appJson) }
    install(StatusPages) {
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "bad_request", "message" to "malformed request body"))
        }
        exception<IllegalArgumentException> { call, cause ->
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "bad_request", "message" to (cause.message ?: "invalid argument")))
        }
        exception<Throwable> { call, cause ->
            logger.error("Unhandled exception in request", cause)
            call.respond(HttpStatusCode.InternalServerError, mapOf("error" to "internal_error", "message" to (cause.message ?: "internal error")))
        }
    }

    // --- Auth interceptor ---
    intercept(ApplicationCallPipeline.Plugins) {
        val uri = call.request.local.uri.substringBefore("?")
        // /admin/** 由 admin 路由组自己的 cookie 拦截认证，不走 app-token
        if (uri in publicRoutes || uri == "/admin" || uri.startsWith("/admin/")) return@intercept

        val rawToken = call.request.headers[APP_TOKEN_HEADER]
        val platform = call.request.headers[PLATFORM_HEADER]?.takeIf { it.isNotBlank() }
        platform?.let { call.attributes.put(PlatformKey, it) }
        // debug 包额度豁免：env 总闸 + X-App-Channel: debug 头双满足才打标（头可伪造，env 默认关兜底）；
        // 须在 token/访客分支之前打标，访客 LLM 路径同样受益
        if (config.debugQuotaBypass && call.request.headers[APP_CHANNEL_HEADER] == "debug") {
            call.attributes.put(DebugQuotaBypassKey, true)
        }
        val authResult = rawToken?.let { AccountService.validateToken(it) }
        if (authResult?.valid == true) {
            // 有效账号 token → 存 hash + email 供下游额度校验与白名单判定
            authResult.tokenHash?.let { call.attributes.put(TokenHashKey, it) }
            authResult.email?.let { call.attributes.put(EmailKey, it) }
            // 账号维度「最后所见平台」自愈更新（值变化才落库）：云端 Agent 路径不写 llm_call_log，
            // 后台用户列表平台列无法从调用流水推导，故在此全局收口点维护
            if (platform != null && authResult.tokenHash != null) {
                AccountService.touchLastPlatform(authResult.tokenHash, platform)
            }
            // 注册用户请求若带 X-Device-Id,亦存 DeviceIdKey 供后台 device 维度展示(device_id 列)
            call.request.headers[DEVICE_ID_HEADER]?.takeIf { it.isNotBlank() }?.let {
                call.attributes.put(DeviceIdKey, it)
            }
            return@intercept
        }

        // 带了 X-App-Token 但校验失败（被多设备重登替换/注销/软删）：
        // 不再静默落访客通道烧访客额度（单槽时代旧设备表现为「已登录却 403 guest quota used up」），
        // 直接 401 invalid_token，客户端据此清登录态并引导重新登录
        if (!rawToken.isNullOrBlank()) {
            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "invalid_token"))
            finish()
            return@intercept
        }

        // 无有效账号 token → 仅在 LLM 代理路径上允许设备级访客试用
        // （/v1/web-search 是主聊天 web_search 工具的上游，与聊天同口径放行访客；
        //  /v1/skills 是端侧 load_skill 执行器的资产源（0.9.44 放行）——skill 是全局公共资产
        //  （SkillRoute 无 per-user 判定），不放行则未登录端侧技能同步恒 401 = 技能面整体降级，
        //  2026-11-08 iOS 真机实证访客 load_skill 恒 unknown_skill；与 Android SkillClient
        //  「LLM 系路径放行访客」注释的设计意图对齐；
        //  /telemetry（2026-11-22 放行）：模型下载遥测（分地区成功率）的多数事件发生在
        //  首启模型下载阶段——用户此刻尚未注册，不放行则统计系统性丢失新装样本；
        //  事件体不含任何用户内容，X-Device-Id 仅作滥用闸门不落库）
        val isLlmPath = uri == "/chat/completions" || uri == "/v1/chat/completions" || uri == "/v1/web-search" ||
            uri == "/v1/skills" || uri.startsWith("/v1/skills/") || uri == "/telemetry"
        val deviceId = call.request.headers[DEVICE_ID_HEADER]
        if (isLlmPath && !deviceId.isNullOrBlank()) {
            call.attributes.put(DeviceIdKey, deviceId)
            return@intercept
        }

        // debug 包免登录（云端 Agent 调试页真机遛狗）：复用 DEBUG_QUOTA_BYPASS 双闸——
        // env 总闸 + X-App-Channel: debug 头 + X-Device-Id 三满足才合成访客身份（稳定 hash，
        // 同设备同 hash → 会话/并发闸/审计按设备维度收敛）；env 默认关 = 生产全封。
        // 访客 hash = sha256("debug-guest:" + deviceId)，64 hex 与真实账号 token_hash 同形；
        // 输入域隔离（真实 token 为 picme_at_* 格式）保证零碰撞，绝不落 account 表。
        val isDebugChannel = call.attributes.getOrNull(DebugQuotaBypassKey) != null
        if (isDebugChannel && !deviceId.isNullOrBlank()) {
            call.attributes.put(DeviceIdKey, deviceId)
            call.attributes.put(TokenHashKey, debugGuestTokenHash(deviceId))
            return@intercept
        }

        call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
        finish()
        return@intercept
    }

    // --- HttpClient (shared by LLM proxy + email) ---
    val httpClient = HttpClient(io.ktor.client.engine.cio.CIO) {
        engine { requestTimeout = 60_000 }
    }
    // claude-tunnel 反代用：SSE 流式长连接（GLM 推理 + 多轮可能数分钟），不限 requestTimeout，
    // 靠 KimiClaw 网关 CT_PHASE_TIMEOUT（300s）兜底。
    val claudeClient = HttpClient(io.ktor.client.engine.cio.CIO) {
        engine { requestTimeout = 0 }
    }

    val llmProxy = LlmProxy(
        httpClient = httpClient,
        maxTokensCap = config.maxTokensCap,
    )
    val rateLimiter = if (config.rateLimitPerMin > 0) RateLimiter(config.rateLimitPerMin) else null
    val emailService = EmailService(httpClient, config.resendApiKey, config.emailFrom)

    val cosService = CosService(config)
    val balanceService = ChannelBalanceService(httpClient)
    val githubIssueClient = GitHubIssueClient(httpClient, config.githubToken, config.githubIssueRepo)
    val issueReportService = IssueReportService(githubIssueClient)
    // 每账号每天最多 10 条问题上报
    val issueReportRateLimiter = RateLimiter(10, 24 * 60 * 60_000L)

    // DeepSeek 网页搜索（主聊天 web_search 工具上游；未配置 key 时路由 503 降级）
    val webSearchService = config.deepseekSearchApiKey.takeIf { it.isNotBlank() }?.let {
        WebSearchService(httpClient, it, config.deepseekSearchBaseUrl)
    }

    // Skill 中心（spike 2026-11-07）：磁盘技能资产（POLANG_SKILLS_DIR，缺省 skills/），
    // 云端 Agent 直读、端侧经 /v1/skills 下载；改 skill 无需重新部署（热更新）
    val skillCenter = SkillCenter.fromEnv()
    // 云端 Agent 运行器（ADR-018）：Koog JVM loop + 事件溯源落流 + BYOK 透传（零留存）
    // GenUI 唯一化（2026-11-06）：恒 turn-native，无 actionGate/argsTransformer 接线
    val agentRunner = AgentRunner(
        executorFactory = AgentExecutorFactory(),
        dispatcher = ServerToolDispatcher.default(skillCenter = skillCenter),
    )
    // 工具桥挂起表（M2）：设备工具 requestId → Deferred；/agent 路由与 tool-results 上行共享
    val agentBridge = AgentBridgeRegistry()
    // per-user 跑轮并发闸（M2.6）：有在跑轮时 messages 回 409 round_in_flight
    val agentRoundGate = AgentRoundGate()
    // HYBRID 回合控制面（H2-core/H3-min）：租约注册表由控制端点与续跑端点共享同一实例
    val hybridLeaseRegistry = HybridLeaseRegistry()

    routing {
        // Public
        downloadRoute(cosService)
        iosDownloadRoute(cosService)
        appLatestRoute(cosService)
        healthzRoute()
        byokCatalogRoute(ByokCatalogCenter(File("byok-catalog.json")))
        authRoute(emailService, config.playReviewEmail, config.playReviewCode)

        // Protected (auth interceptor above enforces token)
        recommendRoute(appJson)
        telemetryRoute()
        quotaRoute()
        accountDeletionRoute()
        guestDeletionRoute()
        llmRoute(llmProxy, rateLimiter, config.llmPrices)
        webSearchRoute(webSearchService, rateLimiter)
        claudeEngineerAvailabilityRoute()
        claudeChatRoute(claudeClient, rateLimiter)
        claudeDeliverRoute(claudeClient, rateLimiter)
        claudeToolResultRoute(claudeClient, rateLimiter)
        issueReportRoute(issueReportService, issueReportRateLimiter)
        // 云端 Agent 会话域（ADR-017/018）：/agent/** 走上方 app-token 拦截器，M1 仅注册账号
        agentRoute(agentRunner, agentBridge, roundGate = agentRoundGate, skillCenter = skillCenter)
        // HYBRID 回合控制面（H2-core + H3-min，spec《2026-12-03-hybrid-turn-control-plane-design》）：推理所有权租约 + 移交协议面 + 云端段续跑
        hybridControlRoute(hybridLeaseRegistry)
        hybridTurnRoute(hybridLeaseRegistry, agentRunner, agentBridge, roundGate = agentRoundGate, skillCenter = skillCenter)
        // Skill 中心下载端点（spike）：端侧 Agent 的 skill 资产来源
        skillRoute(skillCenter)
        // 管理后台（/admin/**，独立 cookie 认证）
        // 技能调试 playground 需要 agentRunner（跑轮）与 agentBridge（设备工具降级注册）
        adminRoute(
            config.adminToken, cosService, balanceService, config.llmPrices, issueReportService,
            skillCenter = skillCenter, agentRunner = agentRunner, agentBridge = agentBridge,
        )
    }
}

/**
 * debug 包访客身份合成：同设备稳定 hash = sha256("debug-guest:" + deviceId)，
 * 64 hex 与真实账号 token_hash 同形同宽（VARCHAR(64) 可落）；
 * 输入域隔离（真实 token 为 picme_at_* 格式）保证零碰撞；
 * 仅 DEBUG_QUOTA_BYPASS 双闸内使用。
 */
internal fun debugGuestTokenHash(deviceId: String): String =
    AccountService.sha256("debug-guest:$deviceId")
