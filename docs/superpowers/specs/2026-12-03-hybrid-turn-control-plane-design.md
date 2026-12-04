# HYBRID 回合控制面设计（推理主体所有权移交的底层能力）

> **状态**：已定稿（设计方向 2026-11-29 会话与用户对齐，2026-12-03 用户指示执行「先建设底层推理主体的转换控制能力」；同日追加 H3-min 端云接力回合 §11）
> **范围**：H2-core——shared 纯控制面核心 + server 权威仲裁托管 + HTTP 协议面；**H3-min**（§11）——`/handoffs/{id}/start` 云端段续跑 + Android 端云接力回合（本地 1 轮预算 → 安全点移交 → 云端续跑）。**不含**可恢复推理段（H1）、Cloud→Local 回交、自动协同策略（H4）、租约持久化、iOS。
> **上位约束**：分层 runtime spec《2026-11-07-layered-agent-runtime-design》§3 决策 2「开关硬两态、不漂移」——本 spec 按其「勿重开」条款作**显式翻案**（同 2026-11-24 决策 1 翻案先例）：翻案为「三种显式模式 `LOCAL / CLOUD / HYBRID`；HYBRID 内允许经审计的安全点移交，禁止无控制的双 Owner 漂移」。决策 2 的精神（避免运行时无控制漂移）由本 spec 的单 Owner 租约 + epoch fencing 兑现，而非放弃。
> **隐私**：[PRIVACY] 红线——检查点出端前经 `CloudContextProjectionGate` fail-closed 投影；媒体字节永不进入检查点。

---

## 1. 背景与目标

PoLang 现有两条推理路径：端侧本地回合（Koog in-process）与云端回合（server Koog + 设备工具桥）。二者是**硬两态**：由设置开关整回合二选一，云端回合中云端始终是 Owner（端侧只执行工具）。

目标能力：**同一逻辑回合内，端和云可以分别承担一段 ReAct 推理，并在安全点显式移交控制权**；任意时刻只有一个 Owner。本批只建底层控制面——「谁能推理、何时允许换人、换人时交接什么、旧 Owner 的迟到事件如何拒绝」——不接真实推理段。

验收口径（本批）：

1. 端云任一方发起移交，另一方确认后所有权切换，`epoch` 严格 +1；
2. 旧 epoch / 旧 Owner 的 `close` 请求被拒绝（fencing 可判定、可测试）；
3. 不满足安全点不变式的检查点（挂起 tool_call、无配对 result、预算耗尽、epoch/turn 不匹配）被拒绝，且带结构化原因；
4. 同一 handoff 重试幂等：已处于 TRANSFERRING 的同一 (turn, target, checkpointHash) 重复请求返回同一 handoffId，不产生第二个移交；
5. 检查点语义相等则哈希相等（与 JSON 键序/空白无关），语义不等则哈希不等；
6. 含禁出模式（`content://`、`/storage/` 等）的检查点被 `CloudContextProjectionGate` 拒绝，server 侧二次校验同口径；
7. TRANSFERRING 超时自动回退原 Owner（epoch 不变），原 Owner 立即恢复可推理。

---

## 2. 备选方案

| 方案 | 描述 | 取舍 |
|---|---|---|
| **A. shared 纯仲裁器 + server 权威托管（选）** | 状态机是 commonMain 纯类（`OwnershipArbiter`），server 按 session 持有实例并以 HTTP 暴露；端侧未来用同一类做镜像/fencing 判定 | 端云同构（端云同源策略的既有路线）；纯逻辑 commonTest 全覆盖；server 只是薄托管。缺点：server 不可用时无法移交——但 HYBRID 的云段本就依赖 server，可接受 |
| B. 端侧权威仲裁 | 端侧持状态机，server 只被动接收 | 云段无法主动发起回交（Cloud→Local）除非端在线轮询；且端侧可被篡改，审计弱。否决 |
| C. 直接在 AgentRoundGate 上扩 | 复用 per-user 并发租约加 owner 字段 | AgentRoundGate 是用户级并发闸（无 TTL、无 epoch、无检查点），语义不同；混用会把「并发=1」与「所有权」耦合。否决，二者并存各管一事（11-29 结论） |

持久化取舍：本批租约 **内存态**（`AgentRoundGate` 同款约束：单实例、重启即清）。理由：在真实推理段（H3）接入前没有可恢复的执行状态，持久化只会保存一份无人消费的检查点；`run_lease` / `handoff_record` 两表随 H3「断线恢复」一并落地（ADR-018 事件溯源表同库）。

---

## 3. 组件与职责

### 3.1 shared（`domain/chat/hybrid/`，纯 commonMain，仅依赖 kotlin.*/kotlinx-serialization）

| 文件 | 职责 |
|---|---|
| `RuntimeOwner` / `ControlState` / `HandoffReason` | 枚举闭集。`RuntimeOwner = LOCAL \| CLOUD`；`ControlState = ACTIVE \| TRANSFERRING \| CLOSED`；`HandoffReason` 见 §4.4 |
| `RunLease` | 回合租约：`sessionId, turnId, epoch, owner, state, transferringTo?, handoffId?, since`；派生 `runId = "$turnId:$epoch"`；**fencing 判定** `accepts(owner, epoch) = state==ACTIVE && owner==this.owner && epoch==this.epoch` |
| `TurnBudget` | 跨段预算：`maxSteps, stepsUsed, maxElapsedMs, elapsedMs`；`exhausted` 派生。避免每次移交重置步数/时长（12-02 熔断/硬顶的教训） |
| `CheckpointMessage` / `CheckpointToolCall` / `CheckpointRole` | 规范模型历史的最小结构（SYSTEM/USER/ASSISTANT/TOOL；assistant 携 `toolCalls`、tool 携 `toolCallId`）。**不是** Room UI 消息、不是 Koog 内部类型 |
| `HandoffCheckpoint` | 检查点信封（§4.2）+ `validate(lease)` 结构不变式 + `canonicalJson()` + `hash()` |
| `ControlEvent` | 密封事件族：`LeaseOpened / HandoffRequested / HandoffCommitted / HandoffAborted / LeaseClosed`——每次成功转移产出一条，可审计、可回放 |
| `ControlReject` | 拒绝码常量闭集（端云共用，HTTP error 字段同源） |
| `OwnershipArbiter` | 单 session 的纯状态机（§4.1），每次调用返回 `Transition.Applied(lease, events)` 或 `Transition.Rejected(code, detail)`（幂等命中 = `Applied` 且 `events` 为空）；保留最近 64 条事件 |
| `HandoffCheckpointCodec` | kotlinx JSON 编解码（`encodeDefaults=true`，未知键拒绝）；`decode` 失败抛 `SerializationException` 由调用方映射 |
| `Sha256` | 纯 Kotlin SHA-256（commonMain 无现成实现，不新增依赖）；测试钉标准向量 |
| `CloudContextProjectionGate` | 检查点出端闸（§4.5） |

接线：`agent/core/inference/remote/tool/CloudToolProjectionGate` 抽出 `forbiddenHit(text): Regex?`（`gate()` 改为调用它，行为零变化），`CloudContextProjectionGate` 复用同一 `FORBIDDEN` 模式表——[PRIVACY] 机器可校验面单一来源。

### 3.2 server（`agent/hybrid/`）

| 文件 | 职责 |
|---|---|
| `HybridLeaseRegistry` | 按 sessionId 持有 `OwnershipArbiter`（`ConcurrentHashMap` + per-entry `synchronized`）；`open / current / requestHandoff / confirmReady / abort / close`；handoffId→session 索引（`/ready` `/abort` 按 handoffId 寻址）；注入时钟 `() -> Long`；每次访问先 `expireIfStale()` |
| `HybridControlRoutes.kt` | `fun Route.hybridControlRoute(registry)`，§5 端点；鉴权复用 `/agent/**` 拦截器（`TokenHashKey`）+ `findOwned` 同口径（他人会话 404 不泄露存在性） |

`Application.kt` 在 `agentRoute(...)` 之后挂 `hybridControlRoute(HybridLeaseRegistry())`。

---

## 4. 协议

### 4.1 租约状态机（`OwnershipArbiter`）

```text
(open) ──→ ACTIVE(owner₀, epoch=1)
ACTIVE ──requestHandoff(target, checkpoint)──→ TRANSFERRING(owner₀, epoch=1 → target, nextEpoch=2)
TRANSFERRING ──confirmReady(hash✓)──→ ACTIVE(owner=target, epoch=2)
TRANSFERRING ──abort / TTL 超时──→ ACTIVE(owner₀, epoch=1)        ← 原 Owner 恢复，epoch 不变
ACTIVE ──close(owner✓, epoch✓)──→ CLOSED                            ← 只有当前 Owner 的有效 epoch 能终结
CLOSED ──open(newTurn)──→ ACTIVE(owner, epoch=1)                    ← 下一回合
```

不变式：
- 任一时刻最多一个 ACTIVE/TRANSFERRING 回合租约 per session；`open` 遇非 CLOSED 的另一 turnId → `turn_in_flight`；同 turnId 重复 `open` → `turn_already_open`；
- `requestHandoff` 前置：`state==ACTIVE`、`target != owner`、检查点通过 §4.3 全部校验；
- `confirmReady` 前置：`state==TRANSFERRING` 且 `hash == 挂起检查点哈希`；
- `close` 前置：`accepts(owner, epoch)`，否则 `stale_epoch`；
- 幂等：TRANSFERRING 中收到同 (turn, target, checkpointHash) 的重复 `requestHandoff` → 返回**同一 handoffId**（`Applied` 不产新事件）；不同 hash → `handoff_in_progress`（一次只允许一个挂起移交）。

### 4.2 检查点结构（`HandoffCheckpoint`）

```kotlin
data class HandoffCheckpoint(
    val protocolVersion: Int,                 // PROTOCOL_VERSION = 1；不等 → checkpoint_invalid
    val sessionId: String,
    val turnId: String,
    val nextEpoch: Long,                      // 必须 == lease.epoch + 1
    val stepIndex: Int,                       // 已完成策略步数（审计/恢复定位）
    val modelMessages: List<CheckpointMessage>,
    val lastCommittedEventSeq: Long,          // 接收方从此序号之后继续产生 UI 事件
    val completedToolCallIds: List<String>,   // 接收方据此幂等去重，防写工具重放
    val budget: TurnBudget,
    val openUiCorrectionsUsed: Int,           // 防反复切换绕过程序纠正上限
    val committedProgramText: String? = null, // 仅已提交终稿/工具产物程序；半截程序不进检查点
)
```

**修正 11-29 稿**：`checkpointHash` 不再是检查点字段（字段自哈希循环），改为派生 `hash()`；`pendingToolCalls` / `streamingLlmCall` 两个布尔标志改为**从 `modelMessages` 结构推导**，不信任发送方自报。

### 4.3 安全点不变式（`validate(lease)`，全部满足才可移交）

| 规则 | 违例码 |
|---|---|
| `protocolVersion == 1` | `unsupported_protocol` |
| `sessionId`/`turnId` 与租约一致 | `session_mismatch` / `turn_mismatch` |
| `nextEpoch == lease.epoch + 1` | `epoch_mismatch` |
| tool_call ↔ tool_result 严格配对：每个 assistant `toolCalls.id` 恰有一条 `toolCallId` 相同的 TOOL 消息；每条 TOOL 消息必有先前的配对调用；**尾部无未配对调用**（= `pendingToolCalls = ∅`） | `pending_tool_calls` / `orphan_tool_result` / `duplicate_tool_call_id` |
| 消息序列合法：首条 SYSTEM（若有）→ … → 不以 SYSTEM 结尾；`content` 非全空 | `empty_history` / `invalid_order` |
| `completedToolCallIds ⊇` 历史中全部 tool call id | `completed_ids_incomplete` |
| `!budget.exhausted` 且 `budget.stepsUsed <= maxSteps`、`elapsedMs <= maxElapsedMs`、`openUiCorrectionsUsed >= 0` | `budget_exhausted` / `budget_invalid` |
| 规范 JSON 长度 ≤ `MAX_CANONICAL_BYTES`（1 MiB） | 独立于 `validate()`：registry 在校验前先判，超限直接拒绝（HTTP 413），不进 violations 列表 |

### 4.4 移交原因（`HandoffReason`，闭集）

`USER_REQUEST`（用户显式切换）· `ESCALATE_COMPLEXITY`（本地升级云端规划）· `RETURN_LOCAL_EXECUTION`（云端回交端侧执行/验证）· `LOCALITY_REQUIRED`（工具须在另一侧执行）· `PRIVACY`（后续上下文不宜出端/入云）· `NETWORK`（网络变化）· `FAILURE`（当前 Owner 失败回退）· `TIMEOUT`（移交超时自动回退，系统产生）。原因只用于审计与 UI 提示，不参与授权判定。

### 4.5 出端投影闸（`CloudContextProjectionGate`）

`evaluate(checkpoint): ProjectionResult`，扫描全部文本面：每条 `CheckpointMessage.content`、`toolCalls[].argsJson`、`committedProgramText`。命中 `CloudToolProjectionGate.FORBIDDEN` 任一模式 → `Blocked(reasons)`，否则 `Ok`。fail-closed：命中即整份检查点不得出端（不做逐字段脱敏替换——检查点是推理状态，局部替换会破坏语义；发送方应先按投影契约重写上下文再移交）。

执行点：**端侧**在 Local→Cloud 发起前调用（H3 接线）；**server** 在 `/handoff` 收到检查点后对两个方向都再跑一次（纵深防御，方向对称、无副作用）。

### 4.6 哈希与编解码

- `canonicalJson()`：kotlinx `Json { encodeDefaults = true; prettyPrint = false }`，属性按声明序——与发送方 JSON 键序/空白无关；
- `hash()` = `Sha256.hex(canonicalJson())`；接收方对**解码后对象**重新 `hash()` 比对，`/ready` 携带的 `checkpoint_hash` 必须等于 server 侧哈希；
- `HandoffCheckpointCodec.decode`：`ignoreUnknownKeys = false`（协议演进须 bump `protocolVersion`），失败抛 `SerializationException`。

---

## 5. Server HTTP 协议

全部 `/agent/**`（X-App-Token 拦截器 + owner 校验）。响应 `lease` 对象 = `RunLease` 线格式（`session_id, turn_id, epoch, owner, state, transferring_to?, handoff_id?, since, run_id`）。

| 方法 | 路径 | 请求体 | 成功 | 失败 |
|---|---|---|---|---|
| POST | `/agent/sessions/{id}/lease` | `{turn_id, owner}` | `200 {lease}`（epoch=1，ACTIVE） | 404 `session_not_found`；409 `session_terminal` / `turn_in_flight` / `turn_already_open` |
| GET | `/agent/sessions/{id}/lease?turn_id=` | — | `200 {lease, events:[…最近 64 条]}` | 404 `session_not_found` / `lease_not_found` |
| POST | `/agent/sessions/{id}/lease/close` | `{turn_id, owner, epoch, reason?}` | `200 {lease}`（CLOSED） | 404 同上；409 `stale_epoch` |
| POST | `/agent/sessions/{id}/handoff` | `{turn_id, target, reason, checkpoint}` | `200 {handoff_id, lease(TRANSFERRING), checkpoint_hash}` | 400 `checkpoint_malformed`；413 `checkpoint_too_large`；409 §4.1/§4.3 各码 + `projection_rejected` + `session_terminal` |
| POST | `/agent/handoffs/{handoffId}/ready` | `{checkpoint_hash}` | `200 {lease}`（ACTIVE，新 Owner） | 404 `handoff_not_found`；409 `handoff_not_pending` / `checkpoint_hash_mismatch` |
| POST | `/agent/handoffs/{handoffId}/abort` | `{reason?}` | `200 {lease}`（ACTIVE，原 Owner） | 404 `handoff_not_found`；409 `handoff_not_pending` |

通用：400 `content_required`（缺 `turn_id`/`owner`/`target`）；`owner`/`target` 非闭集 → 400 `invalid_owner`。409 响应体统一 `{"error": <code>, "detail"?: string}`。

调用方模型：HTTP 面的客户端恒为**端侧**（Local→Cloud 由端发起；Cloud→Local 在 H3 由 server 内进程直接调 `registry.requestHandoff`，再经 AG-UI `CUSTOM(HANDOFF_REQUESTED)` 通知端侧，端仍经 `/ready` 确认）——因此 `/handoff` 只校验「当前 Owner 发起」，不区分调用方物理位置；真正的物理身份校验属 H3 的段执行接线。

### 5.1 超时与清扫

- `HANDOFF_TTL_MS = 30_000`：TRANSFERRING 超时 → 自动 `abort(TIMEOUT)` 回原 Owner；之后该 handoffId 的 `/ready` → 409 `handoff_not_pending`；
- `LEASE_IDLE_TTL_MS = 30 * 60_000`：ACTIVE 超过 30 分钟无任何转移 → 自动 `close(expired)`（防内存泄漏；合法单段远短于此）；
- 清扫在每次访问该 session 的 registry 入口惰性执行（`expireIfStale()`），不启后台线程；时钟注入，测试用假时钟。

### 5.2 与既有机制的关系

- `AgentRoundGate`（用户级并发=1）不变、并存：本批端点不占跑轮租约（不跑 LLM）；H3 的云段仍在 `messages` 路由内受并发闸约束；
- 终态会话（`FINISHED/ERROR`）拒绝 `open`/`handoff`（409 `session_terminal`，与 `messages` 同口径）；`close`/`GET`/`abort` 放行（收尾与查询不应被终态卡死——呼应 2026-12-03 `session_terminal` 端侧自愈修复）；
- `AgentBridgeRegistry` 挂起项、`AgentEvent` 落流、SSE 帧的 epoch 校验接线 = H3（本批非目标）。

---

## 6. 错误处理边界

| 场景 | 行为 |
|---|---|
| 端在 TRANSFERRING 中途断线 | TTL 到期自动回退原 Owner；原 Owner 下次 `GET lease` 看到 `HandoffAborted(TIMEOUT)` |
| 新 Owner `/ready` 带错 hash | 409 `checkpoint_hash_mismatch`，仍 TRANSFERRING（可重发正确 hash 或 abort） |
| 并发：`/ready` 与 `/abort` 同时到达 | per-entry `synchronized` 串行化；后到者见 `handoff_not_pending` |
| 同一 turn 重复 `open` | 409 `turn_already_open`（幂等查询用 `GET lease`） |
| 旧 Owner 迟到 `close` | 409 `stale_epoch`——不会误关新 Owner 的回合 |
| 检查点解码失败 / 未知键 | 400 `checkpoint_malformed`，不改状态 |

---

## 7. 测试策略

- shared `commonTest`（`JITPACK=true ./gradlew :shared:jvmTest`）：
  - `Sha256Test`：`""`/`"abc"`/长串三向量；
  - `HandoffCheckpointTest`：每条安全点规则一例正反；哈希与键序/空白无关、与内容相关；
  - `OwnershipArbiterTest`：LOCAL→CLOUD→LOCAL 往返、epoch 单调、幂等重试同 handoffId、不同 hash `handoff_in_progress`、TTL 回退 epoch 不变、`close` fencing、idle 过期、事件史；
  - `HandoffCheckpointCodecTest`：往返、未知键拒绝、`encodeDefaults` 全字段；
  - `CloudContextProjectionGateTest`：每个文本面各一例命中 + 干净放行；
  - `CloudToolProjectionGateTest` 补 `forbiddenHit` 一例（行为零变化回归）。
- server `./gradlew -p server test`：`HybridLeaseRegistryTest`（假时钟 TTL、handoffId 寻址、并发串行化）；`HybridControlRoutesTest`（Ktor `testApplication`，复刻 `AgentRoutesBridgeTest` 鉴权最小行为）：全端点正路 + 404 他人会话 + 409 全码 + 413 + 400 + 终态会话口径。
- 编译门槛：`JITPACK=true ./gradlew :shared:assemble`（commonMain 坑位只有这里能暴露）+ `./gradlew -p server build`。

---

## 8. 假设与开放问题（auto 模式自行落定，可翻）

1. **仲裁权威在 server**（方案 A）；端侧镜像/fencing 判定在 H3 接线，本批只提供 `RunLease.accepts()` 纯函数。
2. **内存态租约**，持久化随 H3 落 `run_lease`/`handoff_record`。
3. `CheckpointMessage` 是**最小结构**，Koog `Message` ↔ 检查点的映射（含流式 partial、reasoning content）属 H1 的 codec 适配层，本批定义信封与不变式。
4. 出端闸沿用现有 `FORBIDDEN` 七模式，**本批不扩模式表**（`media://` 等是否纳入另行决策）。
5. `/handoff` 不区分调用方物理位置（§5 调用方模型），物理身份校验属 H3。
6. 端点未接任何 UI / TurnRunner；`TurnExecutionMode` 枚举随 M5 TurnRunner 合一落地（H0），本批不引入未消费的枚举。

---

### 11.8 H4 第一刀：意图预判——只有云端擅长的产出物才进协同（2026-12-04）

**问题**：机械规则「开关开 → 每条消息都进协同」让简单浏览（「找去年夏天的照片」，`VIEW_PHOTOS`）也被推上云端——本地 OpenUI 本可直接出 PhotoGrid，白白多一次租约 + 移交 + 云端回合。

**策略（代码管策略，ADR-015 口径）**：`ChatRoutingPolicy.RouteDecision.FullAgentLoop` 新增 `deliverables`（主 + 次要产出物，非 LLM 判定路径为空）；`ChatIntentContract.CLOUD_FAVORED_DELIVERABLES = {RENDER_RICH_HTML, DRAW_CHART}`，`isCloudFavoredDeliverable()` 判定。预判为真（或 `!hybrid ` 强制前缀）才进协同；否则**走正常本地流程**（意图子集 / 契约 / 120s 超时原样，卡片照常落库），零租约开销。

**落点**：`RemoteChatEngine.hybridAppliesTo(input, agentContext)` 复用 `routeTurn` 的 30s 缓存（peek + 正式回合同一输入不二次调路由 LLM）；`ChatViewModel.sendMessage` 在 `agentContext` 建好后判定，进协同则 `pacingController.finish()` 后 `runHybridTurn`。协同本地段的硬超时改在引擎层（`processChatReAct timeoutMs = HYBRID_LOCAL_SEGMENT_TIMEOUT_MS = 25s`），`onHybridActive` 回调告知协调器——只有本回合确实进入协同时，「处理超时」失败才按移交处理（普通本地回合超时仍是错误）。

**配套修正（同批真机回归）**：① 协同回合内「本地直接结束」改走 `insertAssistantFinalMessage`（程序落 OpenUI 卡而非纯文本——此前把含 `local://` 的程序文本漏进文本历史，导致后续移交被出端闸整份拒绝 `projection_blocked`）；② `HandoffCheckpointFactory` 对历史文本 / 工具参数里的禁出模式改为**替换**（`OMITTED_HISTORY_TEXT` / `OMITTED_ARGS`），无结果的孤儿 tool call 剔除——历史里的本地引用不再永久封死该会话的移交，出端闸仍作最后防线。

**真机（v1.0.122，同一会话）**：「找去年夏天的照片」→ `hybrid=false`，无租约，本地出「去年夏天 · 精选 · 60 张」卡；紧接「帮我做一份去年旅行精选相册」→ `hybrid=true`，租约 → 1.9s 移交 → 4.5s 出「去年旅行精选 · 27 张」卡，云端零桥调用。

**后续**：`CLOUD_FAVORED_DELIVERABLES` 是闭集起点（富卡片 / 图表），按三模式 A/B 数据（本地独立完成率、熔断率、每任务成本）再扩；LLM 显式 `request_handoff` 工具作为第二信号待评估。

## 9. 后续里程碑（门禁）

| 期 | 内容 | 前置 |
|---|---|---|
| **H2-core（本批）** | 上述 shared 核心 + server 托管 + 协议面 + 测试 | 无 |
| H1 可恢复 Segment | shared ReAct 策略在工具结果后的安全点暴露 `runSegment(request, checkpoint?, control): Completed \| HandoffRequested`；Koog `Message` ↔ `CheckpointMessage` 适配 | OpenUI 提取 M1 落地（typealias 稳定）或显式协调 |
| H3 最小闭环 | 手工 Local→Cloud→Local：云段恢复、`completedToolCallIds` 幂等、AG-UI `CUSTOM(HANDOFF_*)` 下行、租约/检查点持久化、`session_terminal` 对云段失败的语义 | H1 |
| H4 自动协同策略 | 端侧置信度 / 复杂度 / 成本 / 网络 / 电量触发 | H3 数据 |

---

## 10. 文档落位（交付时同步）

- 分层 runtime spec §3 决策 2 加修订注记（翻案口径，同决策 1 先例）；
- ADR-018 §6 加一行：HYBRID 控制面协议面（内存态租约，持久化随 H3）；
- `CHAT_PROTOCOL_TECH_SPEC.md` 新增 §2.11「HYBRID 回合控制面」；
- `shared/AGENTS.md` §2 登记 `domain/chat/hybrid/` 与 `CloudToolProjectionGate.forbiddenHit`；`server/AGENTS.md` §1/§2/§3 登记 `agent/hybrid/` 与端点；
- `docs/superpowers/README.md` §6 补录本 spec + 实施计划。

---

## 11. H3-min 实施设计：端云接力回合（2026-12-03 追加，用户要求「测试端云配合完成一个任务」）

> 目标：**一个用户可见回合内，端侧 harness 真跑一段 ReAct，在安全点把控制权交给云端，云端续跑并由端侧执行工具，用户看到同一个回合的最终结果。** Android only，设置开关 `hybrid_turn_enabled`（默认关）；iOS 跟随另批。

### 11.1 本地段 = 「显式安全点边」，在首个工具结果处移交

- **原设计（已废弃）**：本地段以 `maxLlmRounds = 1` 运行，依赖 Koog 步数硬顶异常作为安全点。2026-12-04 真机 + 图级测试证伪：流式变体下 LLM 节点多吃一次迭代计数，硬顶在 `nodeExecuteTool` 完成后立刻触发、先于一切出边处理——挂在边上的结果采集一无所获（检查点只能带占位，云端被迫重取）；注册表级 Tool 包装则被 Koog 反射工具的参数反序列化绕开。
- **现行**：`PoLangReActStrategyConfig.hybridHandoff` 在三条策略变体的 `nodeExecuteTool → nodeFinish` 上挂一条条件边（声明在熔断边之前），**首个工具结果出来后**先把 `ReceivedToolResults` 经 `ToolResultTap` 旁路、再携 `HANDOFF_SENTINEL` 落终点；`runChat` 识别哨兵抛类型化 `AgentHandoffRequestedException`（`isHandoffSafePoint` 首选它，步数硬顶形态仅作兜底）。本地段预算 2 轮（流式变体 1 轮 = 3 步会让硬顶抢在边之前）。
- 端侧 LLM（远程模型；「本地」指 agent 循环在端侧）若一轮内直接给出文本答复（无工具调用）→ 回合在本地正常结束，不移交——「简单任务本地结束」是 HYBRID 的合法结果，不是失败。
- 显式触发：消息前缀 `!hybrid ` → 零步移交（不调端侧 LLM，检查点 = 历史 + 用户消息），用于确定性测试控制面与云端续跑。
- **本地段工具面**：`ChatIntentContract.HYBRID_LOCAL_SEGMENT_TOOLS`（只读检索四件套）覆盖意图路由子集——写操作与 `load_skill` 不进本地段（技能正文含 `local://` 进不了检查点、云端有自己的 skill；2026-12-04 真机 `load_skill` 在本地段挂起过，工具面收窄同时规避——该挂起是本地路径独立 bug，待单独排查）。

### 11.2 检查点构造（端侧，`HandoffCheckpointFactory`）

- `modelMessages` = 本地会话历史（Room `ChatMessage.toModelInput()` → `ModelInputItem` 映射：`TextMessage` → USER/ASSISTANT `CheckpointMessage`；`ToolCall/ToolResult` 对 → ASSISTANT.toolCalls + TOOL；孤儿 tool result 与开头非 USER 消息剔除）+ 本回合用户消息 + 本回合本地段的工具调用（`ToolCallStarted(name,args)`）**及其真实结果**（`ToolCallFinished(name,result)`，2026-12-04 改进：§11.1 的安全点边在首个工具结果后经 `ToolResultTap` 发出 `ReceivedToolResults.output`，`runChat(onToolResult)` → `RemoteChatEngine` → `ChatStreamEvent.ToolCallFinished`，VM 按顺序回填到本地调用）。结果经 `CloudToolProjectionGate.forbiddenHits` 清洗：命中禁出模式回退占位文本，超过 2000 字截断——云端不再需要为拿端侧发现而重取设备工具（实现 `shared/domain/chat/hybrid/HandoffCheckpointFactory.kt`）。
- **不含本地 system prompt**：云端用自家 `OpenUiTurnNative` 契约 prompt，接收方只接对话史。
- `completedToolCallIds` = 历史与本回合全部 toolCallId；`budget` = `TurnBudget(maxSteps = 24, stepsUsed = 本地段步数(3), maxElapsedMs = 600_000, elapsedMs = 本地段耗时)`；`nextEpoch = 2`；`lastCommittedEventSeq = 0`（本批不接事件游标）。
- 出端前过 `CloudContextProjectionGate`：命中禁出模式（本地工具 observation 常含 `local://` 句柄/路径）→ **不出端**，回退为本地继续（原 `AgentLoopStuckException` 错误路径不变）；测试场景应选云端安全的工具（`get_gallery_summary` 计数、`search_media` 的 observation 形态）或用 `!hybrid` 前缀绕开本地工具。

### 11.3 Server：`POST /agent/handoffs/{handoffId}/start`（SSE，AG-UI v2）

1. 鉴权同 `/agent/**`；handoffId → session 归属校验（他人 404 `handoff_not_found`）。
2. 服务端即新 Owner：`registry.confirmReady(handoffId, pendingHash)`（epoch+1，Owner=CLOUD）；非 TRANSFERRING → 409 `handoff_not_pending`。
3. **种子落流** `HandoffSeeder.seed(sessionId, checkpoint)`：按序 `AgentEventRepository.append`——USER 文本 → `USER/USER Message`；ASSISTANT 文本 → `AGENT/ASSISTANT Message`；ASSISTANT.toolCalls → `AGENT/ASSISTANT Action(tool,argsJson,reversible=false)`；TOOL → `USER/TOOL? Observation(actionEventId, content)`（角色/来源按 `AgentEvent` 既有枚举取最接近者）。事件溯源即云端会话历史，`AgentProjection` 下一轮自然可见。
4. 续跑输入：`AgentRunner.runTurn(userMessage = CONTINUATION_NOTE)`，`CONTINUATION_NOTE = "[handoff] 端侧运行时已移交控制权，请基于以上上下文继续完成用户任务"`——作为 USER 事件落流（管理后台回放可见）。Koog `run` 需要 input，真正的「无输入续跑」留待 H1 的可恢复 Segment。
5. LLM 目标/配额：GATEWAY 走 `ChannelRegistry.active()` + `AccountService.checkAndIncrementQuota`（debug 豁免同口径，失败回退）；BYOK 走 `X-User-Api-Key` 透传。
6. 出站：`AgUiFrameSink(writer, threadId = sessionId, runId = lease.runId)`（`turnId:epoch`，端侧据此做 epoch fencing）+ 设备工具桥（`DeviceToolService`）同 `messages` 路由；终结/异常后 `registry.close(sessionId, CLOUD, epoch, "finished"|"failed")`（服务端自关，幂等）。

### 11.4 端侧协调（`ChatViewModel.runHybridTurn`）

```text
prepare（登录/通道/云端会话懒建，复用 prepareCloudTurn）
  → api.openLease(cloudSession, turnId, LOCAL)
  → 本地段：remoteChatEngine.streamChat(input, agentContext(maxLlmRounds=1))，采集工具事件，UI 挂步骤「端侧 · <tool>」
      ├─ 成功 → 本地回合正常收尾（不接管），closeLease(LOCAL, 1)
      └─ 安全点异常 / `!hybrid` → HandoffCheckpointFactory + 出端闸
            → api.requestHandoff(cloudSession, turnId, CLOUD, ESCALATE_COMPLEXITY, checkpoint)
            → api.startHandoffSegment(handoffId)  ← 复用 AgUiCloudTurnTranslator + CloudTurnReducer
            → persistCloudTurnMessages + finishCloudTurn（与纯云端回合同口径落库）
            → closeLease 幂等（服务端已自关则忽略 stale_epoch）
```

- 失败回退：openLease/requestHandoff 失败或投影被拒 → 按**纯本地**继续（重跑本地段，`maxLlmRounds` 恢复默认）或上屏既有错误；云端段 RUN_ERROR → 与纯云端同口径（`finishCloudTurn`）。**会话失效自愈（2026-12-03 真机回归补充）**：云端段熔断把会话置终态后同会话 `openLease` 回 409 `session_terminal`——协同路径在开租约处复用 `isCloudSessionInvalid`（本分支同时把该判定扩到 `session_terminal`，纯云端路径同享）：丢弃映射、重建云端会话、重开租约一次；仍失败上屏带服务端 error 码。
- UI：本地段步骤 + 「已移交云端继续」步骤进 `agentSteps`；最终消息由 `CloudTurnProjection` 落 Room（本地段不单独落库，管理后台回放看不到本地段——已知限制）。**回合留痕（2026-12-04 改进）**：步骤时间线在回合结束后消失，用户看不出接力发生过——端侧段步数以 `hybrid_local_steps` 写进回合末条消息的性能 metadata（`LlmPerformance.hybridLocalSteps`），性能行末尾渲染「端云协同 · 端侧 N 步 → 云端」标签（`HybridTraceChip`，五语 `chat_hybrid_trace`）；零步移交记 0，非协同回合无此字段。

### 11.5 开关与范围

- DataStore `hybrid_turn_enabled`（默认关）+ 设置页「远程模型」区开关（五语文案），仅当 `cloud_agent_enabled` 开时生效（复用其登录/通道闸）。
- 本批**不做**：Cloud→Local 回交、AG-UI `CUSTOM(HANDOFF_*)` 下行、事件 epoch 强校验（仅 runId 比对预留）、租约持久化、本地段落库、iOS。

### 11.6 测试路径（真机）

1. 开 `cloud_agent_enabled` + `hybrid_turn_enabled`；2. 发「看看我相册里有多少张照片」（本地 `get_gallery_summary` 计数 → 安全点 → 云端续跑出卡）；3. 发 `!hybrid 帮我做一份去年旅行精选相册`（零步移交 → 云端全程规划、端侧执行工具）；4. 发简单闲聊（本地直接答复，不移交）；5. 管理后台 `/admin/agent/sessions/{id}` 应看到种子事件 + continuation + 云端事件。

> 2026-12-03 真机（v1.0.112）四条路径全部通过：零步移交 3.8s 出图集卡 / 本地安全点移交（步骤「正在浏览相册概况」）3.1s 出盘点卡 / 闲聊本地结束（server 仅 lease+close）/ 终态自愈（lease 409 → 145ms 重建 → 200 → handoff → start）。

### 11.7 场景「本地检索 → 云端规划出卡」加固（2026-12-04，用户定为首个做成场景）

**目标**：这是 HYBRID 收益最直接的形态——端侧进程内检索一次算完进检查点，云端只做规划与出卡，桥调用从十几次降到 0–1 次。要让它在模型行为波动下**稳定复现**，两处加固：

1. **端侧段稳定成「检索段」**：引擎新增通用 `streamChat(systemPromptSuffix)`（每回合系统指令，`composeSystemPrompt` 恒最末、进 agent 重建键，与 `maxLlmRoundsOverride` 同一透传链）；HYBRID 本地段注入 `HYBRID_LOCAL_SEGMENT_PROMPT`——「只负责本地检索（search_media / get_gallery_summary），不要直接给最终答复、不生成卡片，检索后由云端接手，不调用写工具」。解决 OPEN_QA 等契约关意图下端侧 LLM 直接文字答复、不走检索的问题（相册类意图 VIEW_PHOTOS / RENDER_RICH_HTML 的工具子集本就含 search_media）。
2. **云端复用端侧发现**：`hybridTurnRoute` 续跑输入自适应——检查点含 TOOL 消息时下发 `HYBRID_CONTINUATION_NOTE_WITH_RESULTS`（「[端侧工具结果] 含可直接绑定的句柄 handle: scan/<id>：直接复用，不要重复调用相同工具；直接规划出卡」），否则沿用通用 note。本地 observation 与云端同一套 `handle: scan/<id>` 线格式（不含 `local://`），原样过出端闸、句柄在端侧已注册可绑定。

**验收指标**：同类任务云端段 ACTION 数（`agent_event`）HYBRID ≤ 1 且不含与端侧相同参数的检索调用；本地段 1 次进程内工具；出卡成功率不低于纯云端。

**真机 A/B（2026-12-04，v1.0.120，测试机 92a0cfb8，同一句「帮我做一份去年旅行精选相册」）**：

| 模式 | 端侧段 | 云端段桥调用 | 总耗时 | 出卡 |
|---|---|---|---|---|
| HYBRID | 1 轮 LLM + 1 次 search_media（进程内，4.3s） | **0** | **≈6s** | 绑定端侧句柄 `local://scan/…#photos`（1141 张，9 张/页翻页），留痕「端云协同 · 端侧 2 步 → 云端」 |
| 纯云端（全新会话） | — | **7**（搜索→细化×3→搜索→细化×2） | **49.7s** | 「从 1141 张挑出 9 张」卡 |

回放确认云端零工具调用、续跑输入命中 `HYBRID_CONTINUATION_NOTE_WITH_RESULTS`。

> **2026-12-04 下午重测修正**：上表的 49.7s → ≈6s 主要来自云端多余的 refine 循环撞上端侧检索慢路径（自由文本检索等 MobileCLIP 语义召回、收窄词不在词表时走 OPUS-MT 翻译回退），而非桥往返成本（实测每次 0.16–0.4s）。同一模型下，纯云端加「只检索一次直接出卡」引导后服务端 6–7s，与协同（端到端 8.5–9.3s）持平。重测还暴露日期参数字符串化静默返回 0、空查询全库加载 120s 超时、工具超时后应用停在运行态等端侧缺陷。数据与归因见评估快照《2026-12-04-hybrid-local-cloud-ab-evaluation》（docs/reviews 在册）。

**真机回归暴露并同批修复的设备侧问题**（与协同机制无关，纯本地路径同样受益）：① `AppContainer.queryMediaAspectRatio` 按片并发 MediaStore 查询（~50 并发）打爆 provider、饿死 IO 池 → 加 `Semaphore(4)`；② 句柄注册 `lookupMedia` 以 `allMedia.first()` 全库（8133 条）全列加载 → 改 `MediaRepository.getMediaByIds`（DAO 分块 IN）；③ 本地段 `load_skill` 在饥饿下挂起 → 本地段工具面收窄为只读检索四件套 + 25s 超时兜底（到点带已采集调用移交，云端仍出卡）；④ `search_media` 时间参数单位说明（端侧模型曾传日期串致检索 0 张）。
