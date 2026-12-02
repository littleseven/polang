package com.mamba.picme.server.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 云端 Agent 跑轮 per-user 并发闸（M2.6 加固）：内存态，重启即清。
 *
 * 消除两类事故形态：
 * 1. 同会话并发跑轮——两轮事件按落库时间交错追加、投影互不可见，且任一轮抛错
 *    把整个会话置 ERROR 连坐另一轮（原 M1 已知边界）；
 * 2. 失控/恶意客户端并发开 N 条 SSE 长轮，把上游 LLM 并发与 2C2G 单机打满。
 *
 * 不变式：租约只在 messages 路由严格配对释放（SSE body finally 为主、handler finally 幂等兜底），
 * **Gate 本身不做 TTL 清扫**——一轮理论最长驻留 8 轮 LLM 迭代（maxIterations 24 步，2026-12-02 收紧）×（LLM 延迟 + 120s 工具挂起），
 * Gate 层 TTL 可能在合法长轮上提前放行形成双轮；进程崩溃则内存表随之消失，无需兜底。
 * 端断线/卡死防护（M2.7）：路由层以 withTimeoutOrNull(ROUND_TIMEOUT_MS) 包裹 Koog loop，
 * 确保最坏情况下协程被取消、finally 必然执行——不依赖 Koog loop 的取消传递
 * （EventHandler 同步钩子 runBlocking 会阻断，2026-10-22 生产事故）。
 * 显式取消（M2.8）：租约经 [Lease.attach] 持有真正承载 runTurn 的协程 Job（SSE body 与路由
 * handler 可能分属不同协程——测试宿主异步写 body，附着 handler Job 取消不到 loop）；
 * `POST /agent/round/cancel` 经 [cancel] 取消该 Job、[awaitReleased] 等待配对释放——端侧
 * 「停止」只断本地 SSE，服务端轮次与租约并不随之终止（断线取消传递链不可靠，M2.7 事故形态），
 * 必须显式终止；409 抢占重发同走此路。取消先于 attach 到达时挂起取消意图，attach 即补取消。
 * 与 RateLimiter / BrowserConcurrencyRegistry 同约束：单实例语义，多实例需外置。
 */
class AgentRoundGate {

    /** 一次占用的租约：[attach] 注册在跑轮承载协程；[released] 在配对释放时完成（取消方等待用）。 */
    class Lease internal constructor(job: Job?) {
        @Volatile private var job: Job? = job
        @Volatile private var cancelRequested = false
        internal val released = CompletableDeferred<Unit>()

        /** 注册承载本轮的协程（SSE body 入口调用）；若取消意图先到，注册即补取消，关闭竞态窗。 */
        fun attach(job: Job) {
            this.job = job
            if (cancelRequested) job.cancel(CancellationException("round_cancelled"))
        }

        internal fun requestCancel() {
            cancelRequested = true
            job?.cancel(CancellationException("round_cancelled"))
        }
    }

    private val inFlight = ConcurrentHashMap<String, Lease>()

    /**
     * 占用成功返回租约（调用方须在 SSE body finally 配对 [release]）；该用户已有在跑轮返回 null
     * （调用方回 409 round_in_flight）。[job] 可直接给承载协程，或随后经 [Lease.attach] 注册。
     */
    fun tryAcquire(tokenHash: String, job: Job? = null): Lease? {
        val lease = Lease(job)
        return if (inFlight.putIfAbsent(tokenHash, lease) == null) lease else null
    }

    /** 配对释放：仅当仍是同一租约才摘除（旧轮迟到的 finally 不得误删后继轮占用），并唤醒 [awaitReleased] 等待方。 */
    fun release(tokenHash: String, lease: Lease) {
        if (inFlight.remove(tokenHash, lease)) lease.released.complete(Unit)
    }

    /** 显式取消该用户在跑轮（取消意图落租约，已 attach 的承载 Job 立即取消）。@return 是否有在跑轮。 */
    fun cancel(tokenHash: String): Boolean {
        val lease = inFlight[tokenHash] ?: return false
        lease.requestCancel()
        return true
    }

    /**
     * 等待该用户租约释放（[cancel] 后调用，给客户端「取消即可重发」的确定性，不靠 retry_after 盲等）。
     * @return 超时内已释放（或本就无在跑轮）为 true。
     */
    suspend fun awaitReleased(tokenHash: String, timeoutMs: Long): Boolean {
        val lease = inFlight[tokenHash] ?: return true
        return withTimeoutOrNull(timeoutMs) { lease.released.await(); true } ?: false
    }

    fun activeCount(): Int = inFlight.size
}
