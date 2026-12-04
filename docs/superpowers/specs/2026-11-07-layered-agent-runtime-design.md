# 分层 Agent Runtime（One Agent, Two Runtimes）设计 spec

> **日期**：2026-11-07
> **状态**：在途活跃 spec（M1/M1.5/M2 已合 main；M3~M6 未开始）
> **分支**：M1 = `feat/layered-agent-runtime`（已合）；M1.5/M2 = `feat/layered-runtime-m2`（已合）
> **修订（2026-11-24）**：§3 决策 1（L7 产出协议不合线）已被 spec《2026-11-24-local-turn-openui-unification-design.md》正式翻案——L7 合线为 turn-native 唯一产出协议，本文相关表述以修订后口径为准。
> **起因**：用户要求统一本地 Agent 与远程（云端）Agent 的代码——「出于成本考虑仍在端上跑 Agent，但差异仅在一个开关；从原理上同构，仅仅是 runtime 在云上或端上的区别」。用户补充关键修正：**Agent 架构是分层的，开关控制各层跑在端上还是服务端**（不是整体两态）。

---

## 1. 目标模型：分层 × 逐层放置开关

Agent 栈拆为七层。每一层有**端/云两个实现**（或天然同构一份代码），部署形态由「各层放哪」组合而成——本地 Agent = 全部层在端；云端 Agent = 推理/记忆在云、工具执行按 locality 分布、产出协议两端各自渲染。**同一份代码、同一套协议，只有 runtime 落点不同。**

| 层 | 职责 | 端侧实现现状 | 云端实现现状 | 同构路径 |
|----|------|------------|------------|---------|
| **L1 契约层** | 工具名/参数/错误前缀/截断/投影承诺 | shared `CloudAgentToolContract`（SSOT） | server `DeviceToolService` **字面量副本** | **M1**：server 真引用 shared 常量 |
| **L2 策略层** | ReAct 图结构（节点/边/纠正回环） | shared `poLangSingleRunStrategy` | server `cloudAgentStrategy` **移植副本**（+流式+ProgramGuard） | **M1**：shared 参数化策略工厂，两端各传配置 |
| **L3 执行层** | LLM 执行器组装（capabilities/钳制/thinking/路径） | shared `RemoteModelFactory` | server `AgentExecutorFactory` **规则副本**（+CF_AIG/chatCompletionsPath） | **M1**：shared 工厂参数化，server 变适配器 |
| **L4 工具层** | 工具集 + locality 声明 + 执行桥 | `ChatToolService` / `CloudAgentToolCatalog`（LOCAL/CLOUD 已声明） | `DeviceToolService`（端工具云桥）+ `ServerTools` | **M2**：locality 泛化——同一目录声明工具跑在端/云，开关即「哪个 runtime 持有 executor」 |
| **L5 记忆层** | 会话记忆组装/压缩/投影 | shared `KoogMessageMemory`（DataStore store） | server 事件溯源 `agent_event` + `AgentProjection` | **M3**：`MemoryStore` 接口两侧实现，组装/压缩算法已在 shared 共用 |
| **L6 流式协议层** | 事件→parts 的流式下行 | `ChatStreamEvent`→`TurnStreamEvent`（端内 Flow） | SSE 事件帧（`AgentEvent`） | **M4**：事件模型合一，端内 Flow 与 SSE 只是同一事件的两种传输 |
| **L7 产出协议层** | 卡片/GenUI 产出形态 | turn-native OpenUI（终结回复即程序；工具产物卡 Chart/HtmlCard/任务卡保留） | OpenUI 回合原生（turn-native only） | 原拍板「不合线为一份形态、下沉产出 Profile 配置」已于 **2026-11-24 翻案**：合线为 turn-native 唯一产出协议（见 §3 决策 1） |

三个注入点（差异全部收敛于此）：

1. **LlmChannel**：端 `RemoteModelFactory`（网关/BYOK 直连）↔ 云 `AgentLlmTarget`（渠道托管密钥/BYOK 透传）。M1 后共用同一工厂。
2. **ToolLocality**：`CloudAgentToolCatalog` 已有 LOCAL/CLOUD 声明；M2 泛化为「同一工具目录，executor 按 runtime 解析」。
3. **MemoryStore**：端 DataStore 实现 ↔ 云 `agent_event` 事件溯源实现。M3 抽象。

**开关的物理形态**：不是 if/else 撒满代码，而是 **TurnRunner 的选择**——`LocalTurnRunner`（全端层）vs `CloudTurnRunner`（云推理+记忆、端工具经工具桥）。各层内部不出现「云端特判」，差异只在组合根注入哪个实现。

## 2. 里程碑

| 里程碑 | 内容 | 状态 |
|--------|------|------|
| **M1** | server 经 composite build 依赖 `:shared` jvm 变体；消灭 L1/L2/L3 三份双写（契约字面量/策略移植/执行器规则） | ✅ 已合 main（`40eafd36e`） |
| **M1.5** | OpenUI 白名单/prompt 资产（组件/Icon 名/动作词表/fragment 闭集/ICON_NAMES_TEXT）server↔shared 字面量副本收口为真引用 | ✅ 已交付（plan `2026-11-07-layered-agent-runtime-m15-m2.md`） |
| **M2** | 工具 locality 泛化：目录驱动 executor 解析，端云工具同一声明源（`CloudAgentToolCatalog` 五声明 + descriptor 生成；server 工具桥 @Tool 反射退役改 `CatalogBridgeTool`，双端 executor 参数目录化；**裁定**：server_time 纯服务端本地工具不入目录，目录保持「端云边界工具」单一语义） | ✅ 已交付（同 M1.5 plan） |
| M3 | MemoryStore 抽象：记忆组装/压缩（已在 shared）两侧复用，store 实现各端自理 | 未开始（排期见 §6） |
| M4 | 流式协议合一：`ChatStreamEvent`/`TurnStreamEvent` 与 SSE 事件帧同源 | 未开始（排期见 §6） |
| M5 | ViewModel/TurnRunner 合一：端侧开关选择 Local/Cloud TurnRunner | 未开始（排期见 §6） |
| M6 | iOS 经 SKIE 消费同一 AgentCore | 未开始（排期见 §6） |

## 3. 已拍板决策（与用户对齐，勿重开）

1. **产出协议（L7）**（原拍板 2026-11-07「不合为一份形态、收敛为产出 Profile 配置」；**2026-11-24 正式翻案**，翻案 spec《2026-11-24-local-turn-openui-unification-design.md》）：**L7 合线为「turn-native OpenUI 唯一产出协议」**——本地回合终结回复与云端同一形态（整颗 OpenUI Lang 1.0 程序，纯对话也写 `root = Markdown("…")`），流式预览/策略层纠正回环/engine 层兜底/`data_genui_program` 落库全链路与云端同口径；契约/校验/守卫资产自 server 上提 shared 同一声明源。runtime 落点继续是部署差异（端侧 Koog 保留，见决策 2），产出协议不再是差异。「产出 Profile」配置机制随之退役——L7 不再是配置点；端侧灰度期经回滚闸（DataStore 开关，默认开）可整体退回纯文本路径，闸收编后移除。工具产物卡（Chart/HtmlCard/任务卡/直播卡）不属于终结回复通道，两端照旧保留。
2. **开关硬两态、不漂移**：TurnRunner 只有 Local/Cloud 两档，不做运行时按请求动态分流（避免三态漂移）。**修订（2026-12-03）**：按本条款「勿重开」作显式翻案——三种显式模式 `LOCAL / CLOUD / HYBRID`；HYBRID 内允许经审计的安全点移交（单 Owner 租约 + epoch fencing），禁止无控制的双 Owner 漂移（决策精神由 fencing 兑现而非放弃）；控制面协议见 spec《2026-12-03-hybrid-turn-control-plane-design》。
3. **会话归属创建它的 runtime**：云端会话（`agent_session` 事件溯源）与端侧会话（Room）有意独立（ADR-018），状态层不统一。
4. **Koog 版本两端锁死 1.3.0**：server 直接依赖与 shared `libs.versions.toml` 手工对齐（双构建不共享版本目录，注释互链）。

## 4. M1 详细范围

### 4.1 构建接线（前提）

- `shared/build.gradle.kts`：设 `group = "com.mamba.picme"`、`version = "1.0.0"`（composite build 模块替换坐标；project 依赖消费方 androidApp/engines 不受影响）。
- `server/settings.gradle.kts`：`includeBuild("..")` 挂 monorepo 根构建（server 未被根 include，无环）。
- `server/build.gradle.kts`：`implementation("com.mamba.picme:shared:1.0.0")`——kotlin("jvm") 消费方经 Gradle Module Metadata 自动选中 jvm 变体。
- **连带约束（记入 server/AGENTS.md）**：构建 server 自此需要本机 Android SDK（:shared 配置含 android target）；部署构建本就在开发机执行（`deploy.sh` 开发机构建→rsync），VPS 只跑 jar，不受影响。

### 4.2 L1 契约：DeviceToolService 真引用 shared 常量

- shared `CloudAgentToolContract` 新增「云端 LLM 可见描述 SSOT」区：3 个工具级 `@LLMDescription` 全文 + 10 个参数级描述，自 server `DeviceToolService` **逐字**迁入为 `const val`。
- server `DeviceToolService`：`@Tool(customName = …)` 与 `@LLMDescription(…)` 全部改引用 shared const（Kotlin const 跨模块可作注解实参）；`"error:"` 字面量改 `CloudAgentToolContract.ERROR_PREFIX` 组合。删除 KDoc 中「字面量副本/双向同步」表述。
- shared `CloudAgentToolContract`/`CloudAgentToolCatalog` KDoc 同步改写（三方消费 → server 真引用）。

### 4.3 L2 策略：参数化策略工厂

- shared `KoogReActStrategy.kt`：
  - 新增 `FinalOutputCorrector` 接口（`invalidOutputError(text): String?` / `markCorrected()` / `correctionPrompt(error): String`，每轮新实例、有状态计数）。
  - 新增 `PoLangReActStrategyConfig`（`name` / `streaming` / `finalOutputCorrector` / `onStreamingFallback`）。
  - `poLangSingleRunStrategy(config)` 提升 public。**默认路径（非流式+无纠正）保持现行内建节点逐字节一致**（端侧 chat 零行为变化）；非默认路径 = server `cloudAgentStrategy` 现行图结构（流式节点 + 可选纠正节点/边，纠正边声明序先于 finish 边）。
- server `CloudAgentStrategy.kt`：`cloudAgentStrategy(programGuard)` 变一行调用（`streaming=true` + `programGuard.asCorrector()` + slf4j fallback 回调）；删本地 `requestLLMStreamingOrOnce`；`cloudAgentPrompt` 保留本地（`ProjectedMessage` 是 server 类型）。
- `ProgramGuard` 增 `asCorrector(): FinalOutputCorrector` 适配。

### 4.4 L3 执行器：工厂参数化 + server 变适配器

- shared `RemoteModelConfig`：增 `chatCompletionsPath: String = ""`（空 = Koog 客户端默认 `v1/chat/completions`，端侧存量行为不变）。
- shared `RemoteModelFactory.createKoogExecutor`：
  - 增参 `httpClientFactory: KoogHttpClient.Factory? = null`——非空优先（server 传 CF_AIG 包装或裸 Ktor 工厂；端侧不传走原 `createKoogHttpClientFactory(extraHeaders)` 路径）。
  - OpenAI 分支：`chatCompletionsPath` 非空时显式传入 `OpenAIClientSettings`。
  - thinking-disabled 规则改**并集**：`providerId 为空（旧配置历史行为保留）‖ providerId ∈ 白名单 ‖ baseUrl 含 tokenhub/moonshot/deepseek`。端侧全部存量路径行为逐一同口径（空 providerId 或白名单恒注入；openai-official/anthropic 不注入）；server 适配层传非空 providerId（`"server-cloud-agent"`），由其原 host 子串规则精确接管。
- server `AgentExecutorFactory.create`：映射 `AgentLlmTarget → RemoteModelConfig`（authStyle 只决定 httpClientFactory 包装），调 shared 工厂，`BuiltExecutor` 外形不变（AgentRunner 无感）。删 `clampTemperature`/`THINKING_DISABLED_HOSTS`/`MAX_TOKENS` 三份副本；`CfAigKoogHttpClientFactory` 保留 server 侧（CF_AIG 是云端渠道关切）。

### 4.5 非目标（M1 明确不做）

- 不改端侧 chat 策略形态（不引入流式节点/纠正节点）。
- 不动 L4-L7（工具 locality 泛化/记忆抽象/流式协议/产出 Profile）。
- 不动 `AgentRunner`/`AgentRoutes`/`AgentProjection`/`ProgramGuard` 语义。
- 不做 Koog 版本目录跨构建共享（手工对齐 + 注释互链）。
- server jar 行为零变化，**无需生产部署**（但 `deploy.sh` 链路下次部署自然携带）。

### 4.6 验收

1. `JITPACK=true ./gradlew :shared:jvmTest` 绿（含新增：thinking 注入矩阵 / chatCompletionsPath 透传 / 策略配置）。
2. `JITPACK=true ./gradlew :shared:assemble` 绿（裸 @Volatile 类坑只此暴露）。
3. `./gradlew -p server build` 绿（server 全部存量测试 + composite build 生效）。
4. `./gradlew :androidApp:compileDebugKotlinAndroid`（或等价任务）绿（shared API 变化为纯增量）。
5. 行为钉住：server 三处双写删除后，注解文本/策略图/执行器参数与原逐字一致（测试断言）。

## 5. 风险与对策

| 风险 | 对策 |
|------|------|
| composite build 使 server 构建依赖 Android SDK/全插件链 | 部署构建在开发机（有 SDK）；server/AGENTS.md 显式记录 |
| shared jvm 变体解析错配（拿到 metadata 而非 jar） | kotlin("jvm") 消费方自带 platform.type=jvm 属性；构建验证步骤 3 钉住 |
| thinking 并集规则改变某条端侧存量路径 | 逐路径比对（§4.4 表），矩阵测试钉住 |
| 策略默认路径重构漂移 | 默认分支保留原内建节点实现原样，不随手「顺手统一」 |
| Koog `KoogHttpClient.Factory` 的 common expect 与 JVM actual 参数名差异 | 按位置映射（同型 8 参），server 工厂实例传给 shared 函数仅作透传，无语义跨越 |

## 6. M3~M6 排期路线图（2026-11-12 批次定）

> 定位：M1/M1.5/M2 已交付后的后半程排期。顺序依据 = 依赖关系 + 风险递增；每期独立分支、独立可回退，与前半程同规约。

| 序 | 期 | 内容与验收要点 | 依赖 | 预估规模 |
|---|----|--------------|------|---------|
| 1 | **M3 MemoryStore 抽象** | shared 立 `MemoryStore` 接口（load/append/replace/clear + 摘要），端侧 DataStore 实现与云侧 `agent_event`+`AgentProjection` 实现各理其身；组装/压缩算法（`KoogMessageMemory` 四步管线）保持 shared 单源。验收：两端行为零变化（既有记忆测试全绿 + server 回放测试绿），接口测试钉住契约 | 无（纯接口抽取，风险最低，先行铺路） | 中 |
| 2 | **M4 流式协议合一** | 事件模型同源：端内 `ChatStreamEvent`/`TurnStreamEvent` 与 SSE `CloudFrame`/`AgentEvent` 收敛为同一 shared 事件族，传输（Flow vs SSE）只是封装差异；**纳入 2026-11-11 批次新增面**：`openui_delta`、done 帧 `usage/elapsed_ms/lang_version` 进同一事件模型。验收：双端消费方只换传输层不改事件语义；iOS 云端回合（feat/ios-cloud-turn-openui 批次）已把 CloudFrame 消费面铺到双端，合一的第二个消费端已就绪。演进注记（2026-11-12 组合方案吸收）：目录协商（客户端经握手/首帧播报本端组件集，A2UI supportedCatalogIds 同构）为 LANG_VERSION 粗粒度版本协商的下一站，纳入 M4 事件模型设计考量——事件族预留 catalog 播报/差异应答槽位，避免合一后再开第二刀 | M3（记忆事件与流事件同轮改造可共用接缝）；iOS 云端回合批次 | 大 |
| 3 | **M5 TurnRunner 合一** | `LocalTurnRunner`/`CloudTurnRunner` 同一接口 + 组合根开关（硬两态，决策 2 不变）——「一个开关」愿景兑现点；ViewModel 只面对 TurnRunner。验收：开关切换双态行为与现两条链路逐一对等（回灌/落库/错误降级矩阵测试） | M3 + M4 | 大 |
| 4 | **M6 iOS SKIE 消费 AgentCore** | iOS 经 SKIE 直接消费 shared AgentCore（Flow→AsyncStream 等互操作铁律见 kmp-ios-interop skill）；前置：iOS 云端链路稳定运行一版 | M4 + iOS 云端回合批次实机验证 | 中 |

**排期原则**：
- M3 先行的理由：接口抽取不动行为、随时可合，且为 M5 的「记忆层注入差异」准备好接缝。
- M4 前置 iOS 云端回合批次的理由：合一事件模型需要两个真实消费端校验语义，只改造不新增消费面等于盲改。
- ~~L7 产出 Profile 维持决策 1（不合线），M5 落地时以组合根配置注入，不在 TurnRunner 内分支。~~ 已随 2026-11-24 翻案失效（见 §3 决策 1）：L7 合线为 turn-native 唯一产出协议，M5 TurnRunner 合一时无产出 Profile 配置点；灰度期回滚闸（DataStore 开关）承担退路，闸收编后移除。
- 每期开工前重估：若 Koog 升级（如 reasoning 透出/usage 字段补全）改变 L3/L6 前提，M4 的事件族设计先吸收再动工。
