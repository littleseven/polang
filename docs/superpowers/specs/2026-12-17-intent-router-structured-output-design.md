# IntentRouter 接入 Koog Structured Output 设计

- **日期**：2026-12-17
- **状态**：已获用户批准，待书面复核
- **分支**：`feat/intent-router-koog-structured-output`
- **范围**：仅迁移 IntentRouter 的结构化请求与解析载体；路由语义、策略和降级行为不变

## 1. 目标

以 Koog 1.3.0 `PromptExecutor.executeStructured` 承载意图分类请求，使结构化输出由 Koog 的标准 API 负责，同时保留 polang 对意图闭集、置信度、路由策略和审计的确定性控制。

本任务追求正确性和 Koog 标准能力复用，不以减少 LLM 调用成本为目标。

## 2. 非目标

- 不修改 13 意图闭集、槽位语义、`ChatRoutingPolicy` 或工具子集。
- 不把 IntentRouter 改为独立 Agent、ReAct 图或 Planner。
- 不替换本地门控、浏览器/照片地图/pattern 捷径。
- 不修改主 Chat 的 ReAct 策略、记忆、OpenUI 或 HYBRID 链路。
- 不引入新的 Gradle 依赖或声明未经验证的模型能力。

## 3. 方案比较

### A. 直接调用 `PromptExecutor.executeStructured`（采用）

复用当前同源 executor/model/params，Koog 根据模型能力选择原生结构化输出或 Prompt 引导。改动局限于 IntentRouter，现有超时、重试、审计和降级入口保持原位。

### B. 改为 `nodeLLMRequestStructured` 子图

能得到图节点化能力，但需要引入一次性 AIAgent 生命周期和图执行上下文，放大改动面，对单次闭集分类没有正确性收益，因此不采用。

### C. 保留裸 `execute` + 手写 JSON 截取

现状可靠且已有测试，但不符合本次“通用结构化输出优先使用 Koog 标准抽象”的目标，因此仅作为行为对照，不继续作为生产路径。

## 4. 数据契约

- `RouterOutputDto` 继续作为线格式 DTO，使用 `@Serializable`、`@SerialName` 和必要的 `@LLMDescription` 描述字段。
- Koog 负责 Schema 生成、结构化请求和 DTO 解码；Prompt 继续承载意图定义、槽位规则和少量示例，不再重复维护一整段 JSON 线格式说明。
- DTO 到 `RouterOutput` 的转换仍执行确定性校验：
  - `deliverable` 与 `secondary` 必须属于 `IntentId`；
  - `confidence` 必须存在且位于 `0.0..1.0`；
  - 可选槽位保持当前默认值和 trim/blank 规则；
  - 非法值返回失败，不允许修复成另一个意图。
- 不启用 `StructureFixingParser`。成本可忽略不代表需要额外模型修复；修复可能改变语义，且会扩大超时与审计口径。

## 5. 请求与错误流程

```text
捷径/门控
  → executeStructured<RouterOutputDto>(temperature=0, maxTokens=256)
  → Koog 返回 Result<StructuredResponse<RouterOutputDto>>
  → DTO 确定性校验
  → 低置信度降级 OPEN_QA，否则返回 LLM_ROUTER
```

- 每次尝试继续使用现有 3 秒超时；最多两次尝试。
- 返回失败或 DTO 语义非法：按 schema 失败处理，第二次仍失败则 `DEGRADED_SCHEMA`。
- 请求抛异常：保持 `DEGRADED_NETWORK`；超时保持 `DEGRADED_TIMEOUT`。
- 用户停止产生的外层协程取消继续穿透，不折叠为路由失败。
- 无 executor 时保持 `DEGRADED_NO_EXECUTOR`。
- 所有路径继续写入现有 `routing_audit_log`；LLM 调用继续使用 source=`chat-intent-router`。
- 成功调用的 DEBUG `responseJson` 保留可诊断内容：优先使用 Koog 结构化响应中的原始文本；API 不提供时编码已校验 DTO。release 仍不记录正文。
- wire tap、请求头和网关鉴权不变。

## 6. 测试

先补失败测试，再实现迁移：

1. 合法结构化 DTO 映射为预期 `RouterOutput`，覆盖可选槽位和 `hasFace`。
2. 未知主/次意图、缺失/越界 confidence 均被拒绝。
3. 有效响应返回 `LLM_ROUTER`；连续非法响应返回 `DEGRADED_SCHEMA`。
4. 首次非法、第二次合法时成功；异常、超时、取消和无 executor 的现有语义不变。
5. 请求仍使用 `temperature=0`、`maxTokens=256`、空工具列表，并包含 Koog 生成的结构约束。
6. 现有捷径、门控、低置信降级和审计测试保持通过。

验证命令：

```bash
JITPACK=true ./gradlew :shared:jvmTest --tests '*IntentRouter*'
JITPACK=true ./gradlew :shared:jvmTest
JITPACK=true ./gradlew :shared:assemble
```

如环境支持，再执行 `:shared:iosX64Test`，验证 commonMain API 的 Kotlin/Native 可用性。

## 7. 文档与交付

实现后同步 ADR-015 与 `shared/AGENTS.md` 中“JSON 强校验/裸 execute”相关实现描述。交付时按项目沉淀管线删除本 spec 与配套 plan，并移除 `docs/superpowers/README.md` 的在途索引。

## 8. 验收标准

- 生产路径不再通过裸 `execute` + 手写 JSON 截取完成 IntentRouter 分类。
- 所有意图语义、降级类型、超时、取消和审计行为保持兼容。
- 相关单测、`:shared:jvmTest` 与 `:shared:assemble` 通过。
- 未新增依赖，未改变媒体隐私边界，未引入用户可见文案。
