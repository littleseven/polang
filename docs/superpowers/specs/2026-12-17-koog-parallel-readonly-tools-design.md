# Koog 只读工具受控并行执行设计

- **日期**：2026-12-17
- **状态**：自动执行模式，按用户“继续其他修改”实施
- **分支**：`feat/koog-parallel-readonly-tools`

## 目标

在 Chat ReAct 中，对一轮内多个相互独立且明确只读的工具调用使用 Koog 原生 `nodeExecuteTools(parallel = true)`；其他调用保持现有顺序执行。默认配置不启用并行，相机、飞书和 server 行为不变。

## 路由设计

策略图新增可选并行节点，并在所有能产生工具调用的 LLM 节点之后按以下顺序声明：

1. `onToolCalls` + 条件：调用数 ≥2 且全部工具名命中白名单 → 并行节点；
2. `onToolCalls` → 现有顺序节点。

白名单仅含：`get_gallery_summary`、`recall_memory`、`recall_chat_history`、`list_person_relations`、`query_tag_scan_status`、`get_storage_story`、`web_search`。

明确排除搜索/细化（共享搜索基数）、写操作、清理、浏览器、脚本、技能加载、导航、设置和外部 MCP 工具。

并行与顺序节点共用同一组出边：ToolLoopGuard、HYBRID 安全点、工具结果回灌，不允许并行路径绕过现有控制面。

## 配置与兼容

- `PoLangReActStrategyConfig` 新增 `parallelReadOnlyTools: Set<String> = emptySet()`。
- `chatReActStrategyConfig` 三种形态统一传入 Chat 白名单。
- 其他调用方不传，图结构保持原状。
- 不修改工具 schema、提示词、持久化、权限或 UI 协议，不新增依赖。

## 测试与验收

- 纯函数测试：单调用、空调用、白名单多调用、混合写调用、未知工具、MCP 工具。
- 图结构测试：三种策略形态均在顺序边之前声明并行边；默认图无并行边；并行节点仍挂熔断/回灌出边。
- 运行 shared 全量 JVM、全 target 组装和 iOS 测试。
- 同步 `shared/AGENTS.md`，交付时删除本 spec 与配套 plan。
