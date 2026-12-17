# 滚动摘要接入 Koog Structured Output 设计

- **日期**：2026-12-17
- **状态**：自动执行模式，按用户“继续其他改造工作”批准实施
- **分支**：`feat/koog-structured-compaction`

## 目标

端侧 `SessionCompactor` 与 server `AgentCondenser` 共用 `SummaryGenerator`。将该接口从返回自由文本改为直接返回 `CompactionSlots`，生产实现统一使用 Koog 1.3.0 `executeStructured<CompactionSlots>`，消除手写 JSON 解码和自由文本降级进入结构化记忆的通路。

## 方案

1. `SummaryGenerator.generate(promptText)` 返回 `CompactionSlots`。
2. `SummaryGeneratorViaExecutor` 与 `SummaryGeneratorViaBuiltExecutor` 使用 Koog Structured Output；保持 temperature=0、maxTokens=512、同源 executor/model 和现有日志边界。
3. `SessionCompactor` / `AgentCondenser` 直接合并结构化槽位；结构化生成失败继续静默跳过本轮压缩，不阻断对话。
4. 删除 `CompactionSlots.parseSlots` 及其专用 Json 配置；为四槽位增加 `@LLMDescription`，由 Koog 生成 Schema。
5. 不启用 `StructureFixingParser`，不新增依赖，不改变已有摘要的持久化格式。历史自由文本摘要仍可由 `AgentProjection.renderSummary` 原样读取。

## 备选方案

- **保留 String 接口，只在生产实现内调用 Structured Output**：改动更小，但仍保留 DTO 外解析和自由文本回退，类型契约不清晰，不采用。
- **替换为 Koog `nodeLLMCompressHistory`**：会改变四槽位、增量合并和持久化语义，不属于等价迁移，不采用。

## 正确性与测试

- 先让现有 FakeSummaryGenerator 和调用方按新类型编译失败，再完成迁移。
- 新增端侧与 server 假 PromptExecutor 测试：验证 Koog Schema 注入、请求参数、合法 DTO 返回及非法输出失败。
- 验证已有增量合并、版本递增、候选保护、失败跳过和历史持久化读取不变。
- 运行 shared 全量 JVM 测试、shared 全 target 组装、iOS 测试和 server 全量测试。

## 文档交付

同步 `shared/AGENTS.md`、`server/AGENTS.md` 与分层记忆 spec 中的旧解析描述。交付时删除本 spec 和配套 plan，并移除过程文档索引。
