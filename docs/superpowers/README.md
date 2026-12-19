# docs/superpowers/ — AI 协作产物唯一事实来源（SSOT）

> **版本**：1.0
> **生效**：2026-08-01
> **适用工具**：Claude Code · Kimi · AndroidStudio Qwen 插件 · OpenCode（四工具共同遵守）

---

## 1. 为什么需要这个目录

本项目同时使用四个 AI 编码工具，每个工具自带的「superpowers / planning」插件**默认把 plan / spec 写到各自私有目录**（如 `~/.claude/plans/`、`.omo/plans/`），导致：

- 同一个功能的 design 分散在多处，跨工具不可见
- Plan 与 spec 对不上号
- 代码评审、CR 审计无法定位权威文档

**解决方案**：把所有**可分享的协作产物**统一收到本目录（`docs/superpowers/`），入库、版本化、四工具读写同一份。各工具的**私有状态**（会话缓存、brainstorm mockup）仍留在点目录，保持 gitignore。

---

## 2. 目录结构

```
docs/superpowers/
├── README.md            ← 本文件（SSOT 声明）
├── plans/               ← 执行计划（work plans）
│   └── YYYY-MM-DD-<slug>.md
├── specs/               ← 设计规格（design specs）
│   └── YYYY-MM-DD-<slug>-design.md
└── *.md                 ← 阶段性汇总文档（如 nightly-*.md、*-summary.md）
```

> `decisions/`（ADR 风格跨工具决策记录）为可选扩展，目前未启用，需要时新建即可。

### 生命周期（2026-09-28 升级：单向引用 + 沉淀管线；总纲见 AGENTS.md §4.3）

- **本目录只保留两类文档**：① 在途工作的 spec/plan；② 仍被活跃引用的设计 SSOT——以本文件 §6 白名单为准，活文档（AGENTS.md §7 / PRODUCT.md 等）可索引的本目录文档仅限白名单内，交付即摘除索引并删除文档（git 历史即归档：`git log --all -- <path>`）。
- **交付沉淀管线（Definition of Done）**：交付合 main 前按类型落位——决策→ADR、交互→`FEATURES.md`、实现约束→模块 `AGENTS.md` / `AGENT_ARCHITECTURE.md`、技术链路→TECH_SPEC、UI→`08-UI-SPECS`、术语→GLOSSARY；落完 `git rm` 本文档，不留「已随交付清理」过渡标注。
- **引用单向铁律**：本目录文档可引用活文档与互相引用；活文档禁止指向本目录与 `docs/06-QA`（在册快照 `docs/reviews/` 除外，见 AGENTS.md §4.3 三分类）。`scripts/check_doc_sync.py` 第 5/6 项检查强制执行。
- 设计稿内容与代码冲突时以代码为准；本目录文档不是长期事实源，长期事实源是三层文档体系。

---

## 3. 命名规范（强制）

| 类型 | 格式 | 示例 |
|------|------|------|
| **Plan** | `YYYY-MM-DD-<kebab-case-slug>.md` | `2026-08-01-ai-engineer-diag-merge.md` |
| **Spec** | `YYYY-MM-DD-<kebab-case-slug>-design.md` | `2026-07-22-js-engine-jsbridge-design.md` |
| **汇总** | `YYYY-MM-DD-<topic>-summary.md` 或 `nightly-YYYY-MM-DD.md` | `2026-07-20-batch-mlkit-on-demand-summary.md` |

规则：
- 日期取**创建日**，不随后续修改变更
- slug 用英文小写 + 连字符，简洁表意（如 `chat-memory-passive-injection`）
- Spec 文件名一律以 `-design.md` 结尾，便于程序化识别
- 同一主题的 plan 与 spec 通过 slug 对应（如 plan `2026-07-20-batch-mlkit` ↔ spec `2026-07-20-batch-mlkit-on-demand-summary-design.md`）

---

## 4. 四工具写入约定（关键）

| 工具 | 默认位置 | **本项目要求** |
|------|----------|----------------|
| **Claude Code**（superpowers 插件） | `~/.claude/plans/` | ❌ 禁止；plan/spec 一律写 `docs/superpowers/{plans,specs}/` |
| **OpenCode**（ulw-plan / Momus） | `.omo/plans/` | ✅ 已做软链 `.omo/plans → ../docs/superpowers/plans`，写入自动落到公共目录 |
| **Kimi** | 无固定位置 | 直接写 `docs/superpowers/{plans,specs}/` |
| **AndroidStudio Qwen 插件** | 无固定位置 | 直接写 `docs/superpowers/{plans,specs}/` |

**Claude Code 配置提示**：项目级 `.claude/CLAUDE.md` 已声明本约定；若使用 superpowers 插件的 `/writing-plans` 等命令，请在生成后**立即移动**到 `docs/superpowers/plans/` 并按本规范改名。

---

## 5. 公共产物 vs 工具私有状态（边界）

| 类型 | 位置 | 是否入库 | 说明 |
|------|------|----------|------|
| ✅ Plan / Spec / 设计决策 | `docs/superpowers/` | ✅ 入库 | 四工具共享 |
| 🔒 Brainstorm mockup / HTML | `.superpowers/brainstorm/` | ❌ gitignore | 工具私有 UI 草稿 |
| 🔒 会话续接状态 | `.omo/run-continuation/` | ❌ gitignore | OpenCode 会话态 |
| 🔒 个人权限缓存 | `.claude/settings.local.json` | ❌ gitignore | Claude Code 个人配置 |
| 🔒 临时 plan 草稿 | `~/.claude/plans/` | ❌ 用户级 | **建议及时迁移到公共目录** |

**判断准则**：能被另一个工具复用、能被 CR 审计、能被 git 追踪 → 放公共目录。否则留私有。

---

## 6. 索引（在途/活跃 SSOT 白名单 = 活文档可引用本目录文档的唯一许可集）

- **specs（28 篇，均为在途/活跃 SSOT）**：
  - `2026-08-08-face-restoration-ondevice-design.md` — 人脸修复方向（未实施，待排期）
  - `2026-08-10-ios-follow-command-design.md` — /ios-follow 六阶段管线设计 SSOT（AGENTS §7 引用）
  - `2026-08-13-ios-chat-rich-features-design.md` — iOS Chat 富交互（批次③沙盒写操作在途）
  - `2026-08-25-album-dedup-design.md` — 去重 2.0 + 主页面 Pager 结构（FEATURES/模块 AGENTS 引用其 §11）
  - `2026-09-04-model-download-scan-power-optimization-design.md` — 下载/扫描功耗优化评估稿（供排期决策）
  - `2026-09-19-ardot-design-ops-design.md` — Ardot Design Ops skill 设计 SSOT
  - `2026-09-25-engineer-task-card-design.md` — 工程师任务卡（US-4~6 回联待 P2 网关改造）
  - `2026-09-25-intent-routing-contract-design.md` — 意图路由契约（M3 分支化在途）
  - `2026-09-26-approval-three-element-card-design.md` — 审批三要素卡（PRODUCT.md §6.6 任务范式线 P0，无前置依赖）
  - `2026-09-26-html-card-two-tier-design.md`（+ 同名 mockup.html）— HTML 卡双形态 + 任务卡 HTML 化（已定稿待实施）
  - `2026-09-26-user-task-protocol-design.md` — 用户任务协议 + 任务中心双 Tab（M2/M3 在途）
  - `2026-09-26-task-paradigm-positioning-design.md` — 任务范式定位升格（已实施：PRODUCT.md v3.1 定位句 + §6.6 任务线）
  - `2026-09-27-chat-parts-rendering-design.md` — Chat parts 消息模型与渲染架构（ADR-016 实施 spec；M1~M4 已合 main，M5 瞬态 parts 落 Room 待排期）
  - `2026-09-27-chat-agent-layered-memory-design.md` — Chat Agent 分层记忆系统（L1 预算制/L2 滚动摘要/L3 事实库 + M4 主从制；M1/M2/M4 已合 main，M3 跨会话事实库待排期）
  - `2026-09-28-chat-type-taxonomy-design.md` — chat type 分类法（content/tool/data 三分类 + 命名规则 + role 上提；chat-parts 线配套 spec）
  - `2026-12-02-in-app-browser-design.md` — 手机端内置浏览器（取代 10-06 browser-vnc 云端链路：server 网关/xuxing bridge 整删，App 进程内 WebView 承载 browser_* 会话；直播卡/接管 UI 不变；M1 已合 main）
  - `2026-10-17-cloud-agent-tool-bridge-design.md` — 云端 Agent M2 工具桥 + BYOK 授权 UI + 最小聊天页（ADR-018 实施 spec，已定稿待评审）
  - `2026-10-21-cloud-local-hybrid-a2ui-genui-design.md` — 云端编排×端侧执行×GenUI 混合架构（投影出端 + local:// handle；M1 投影通路 + M2 A2UI L1 卡已合 main，M3 沙箱交互态/iOS 待排期；D4 选型已被 OpenUI 翻转——OpenUI 为唯一线格式（回合原生），A2UI 线已于 2026-11-05 决策退役、2026-11-06 实施）
  - `2026-10-26-openui-compose-alignment-design.md` — OpenUI 客户端对齐官方 A2UI Compose 适配层（P1 响应式状态粒度重组、P2 流式预览均已合 main；P3 逐节点兜底 / P4 组件契约化在途）
  - `2026-11-01-agent-step-timeline-and-admin-trace-design.md` — Agent 步骤时间线（用户可见）+ 管理后台推理追溯（M1 Android 时间线 + M2 后台追溯已合 main；M3 iOS 条件跟随在途）
  - `2026-11-07-layered-agent-runtime-design.md` — 分层 Agent runtime（One Agent, Two Runtimes 七层模型；M1/M1.5/M2 已合 main（OpenUI 资产真引用化 + 工具目录化），M3~M6 路线见 spec §2）
  - `2026-11-08-chat-value-domain-ideal-design.md` — chat 消息值域一步到位终态（13 值 4+1 分类 + parts-first 持久化 + legacy 出清；已全量合 main，ADR-016 D1/D2a 实施 spec）
  - `2026-11-24-local-turn-openui-unification-design.md` — 本地回合 OpenUI 统一（L7 合线为 turn-native 唯一产出协议，翻案分层 runtime spec §3 决策 1；回滚闸 `local_turn_openui_enabled`；U1/U2/U4 已合 main，U3 iOS 镜像为后续交付条件）
  - `2026-11-28-ag-ui-migration-design.md` — 云端 Agent 链路 AG-UI 迁移（M1 server encoder + v2 端点 + shared decoder、M2 Android 切换、M3 iOS 均已合 main；M4 语义扩展在途）
  - `2026-12-03-hybrid-turn-control-plane-design.md` — HYBRID 回合控制面（推理主体所有权移交底层能力：单 Owner 租约 + epoch fencing + 安全点检查点 + 出端闸；H2-core 已交付；§11 H3-min 端云接力回合已交付——`/handoffs/{id}/start` 云端段续跑 + Android `runHybridTurn`；H4 第一刀意图预判已交付；H1 可恢复推理段 / Cloud→Local 回交 / 租约持久化 / iOS 在途；受控重测结论见评估快照《2026-12-04-hybrid-local-cloud-ab-evaluation》）
  - `2026-12-12-chat-mcp-apps-design.md` — Chat 通用 MCP Apps Host（端侧 KMP 直连 + 独立交互 App part/沙箱/资源缓存；M1 Android WeatherSG 垂直闭环已交付，M2 完整 Apps 交互，M3 iOS 对等）
  - `2026-12-12-photo-map-mcp-design.md` — 整个相册照片地图（端侧第一方 MCP App + 本地聚类 + 相册区域筛选；M1 已交付，真机地图/区域筛选/全屏/快照/断网重载通过，照片/GPS/id 不出端）
  - `2026-12-18-cleanup-routine-design.md` — 地区化精细清理 + 周期整理 + 手动滑动并列入口（方向已批准，Android 先行、遛狗包后 iOS 对等）
  - `2026-12-19-polang-camera-separation-design.md` — Polang Camera 独立双端项目拆分（新仓库全新历史、GitHub 私有；PoLang 保留其他功能所需共享引擎）
- **plans（11 篇）**：`2026-08-13-ios-chat-rich-features.md`（批次③在途，与同名 spec 配套）；`2026-12-02-in-app-browser.md`（手机端内置浏览器实施计划，与同名 spec 配套）；`2026-10-17-cloud-agent-tool-bridge.md`（云端 Agent M2 实施计划，与同名 spec 配套）；`2026-11-07-layered-agent-runtime-m1.md`（分层 runtime M1 实施计划，与同名 spec 配套，已交付）；`2026-11-07-layered-agent-runtime-m15-m2.md`（分层 runtime M1.5+M2 实施计划，与同名 spec 配套，已交付）；`2026-11-08-chat-value-domain-ideal.md`（值域终态 9-Task 实施计划，与同名 spec 配套，已交付）；`2026-11-24-local-turn-openui-unification.md`（本地回合 OpenUI 统一 12 任务实施计划，与同名 spec 配套，已交付）；`2026-12-12-chat-mcp-apps.md`（Chat MCP Apps M1 Android 垂直闭环 11 任务实施计划，与同名 spec 配套，已交付）；`2026-12-12-photo-map-mcp.md`（整个相册照片地图 6 任务实施计划，与同名 spec 配套，M1 已交付）；`2026-12-18-cleanup-routine.md`（地区化精细清理与周期提醒 10 任务实施计划，与同名 spec 配套，Android 先行）；`2026-12-19-polang-camera-separation.md`（Polang Camera 双端独立项目与 PoLang 相机入口移除，与同名 spec 配套，在途）

---

## 7. 变更记录

| 日期 | 变更 |
|------|------|
| 2026-08-01 | 建立 SSOT 约定，统一四工具 plan/spec 写入位置；新增 `.omo/plans` 软链 |
| 2026-08-22 | 历史清理：删除 103 篇已交付 spec/plan（≤08-20 非白名单，specs 77 + plans 25 + nightly 1），仅留在途/活跃 SSOT；建立「交付即清理、git 历史即归档」生命周期约定（见 §2） |
| 2026-09-26 | 第二轮清理：删除 40 篇已交付产物（specs 18 + plans 21 + claude-tunnel-summary），保留在途/活跃 SSOT（10 specs + 1 plan，清单见 §6）；AGENTS/yaml/脚本等活跃引用同步改写为「已随交付清理，git 历史可查」 |
| 2026-09-28 | 索引补录 3 篇 09-26 清理后新增 spec（approval-three-element-card / task-paradigm-positioning / chat-type-taxonomy）；同日 docs 治理：reviews 目录两批清理 27 篇过程性报告（无引用 16 + 证据/调研存档 11，结论已收编 ADR/PRODUCT/IOS_* 活文档），目录仅存 consistency-gap / kmp-best-practices 两篇活文档 |
| 2026-09-28 | 机制升级：§2 生命周期升级为「单向引用 + 沉淀管线」（AGENTS.md §4.3）；check_doc_sync.py 新增第 5 项（活文档→过程目录单向引用）与第 6 项（reviews 白名单）检查 |
| 2026-10-21 | 索引补录 `2026-10-21-cloud-local-hybrid-a2ui-genui-design.md`（云端×端侧混合执行 + A2UI GenUI，M1~M3 在途） |
| 2026-10-21 | M1 投影通路交付：plan `2026-10-21-hybrid-m1-projection.md` 按沉淀管线移除（结论已落 shared/androidApp/server 模块 AGENTS.md，git 历史可查），spec 保留（M2/M3 在途） |
| 2026-10-24 | 索引补录 `2026-10-24-openui-wire-format-toggle-design.md`（OpenUI 线格式并行接入 + GenUI 协议开关，M1 在途） |
| 2026-10-26 | 索引补录 `2026-10-26-openui-compose-alignment-design.md`（OpenUI 对齐 Compose 适配层，P1 已合 main，P2~P4 在途） |
| 2026-10-27 | 交付沉淀：删除 7 篇已交付未登记 spec（scan-entry-and-stats-ring / ota-background-download / openui-component-library-m2 / openui-component-library-m3 / openui-image-component / openui-full-library / openui-visual-m4——结论已落 FEATURES §3.6 / androidApp·shared·server AGENTS.md / CHAT_CARD_CATALOG / OPENUI_CARD_DESIGN_LANGUAGE，git 历史可查），活文档内对应 spec 引用同步摘除；修正 §6 分层记忆条目状态（M1/M2/M4 已合 main，M3 事实库待排期） |
| 2026-10-30 | 交付沉淀：spec `2026-10-30-openui-align-spacing-design.md` 当日交付当日按沉淀管线移除（结论已落 OPENUI_CARD_DESIGN_LANGUAGE v3 / CHAT_CARD_CATALOG data_ui_openui 节 / shared·server AGENTS.md，git 历史可查），活文档内 spec 引用同步摘除 |
| 2026-10-30 | 交付沉淀：spec `2026-10-30-openui-photo-text-composite-design.md` 当日交付当日按沉淀管线移除（结论已落 OPENUI_CARD_DESIGN_LANGUAGE v4 / CHAT_CARD_CATALOG data_ui_openui 节 / shared·server AGENTS.md，git 历史可查），活文档内 spec 引用同步摘除 |
| 2026-10-30 | 交付沉淀：spec `2026-10-30-openui-layout-primitives-design.md` 当日交付当日按沉淀管线移除（结论已落 OPENUI_CARD_DESIGN_LANGUAGE v5 / CHAT_CARD_CATALOG data_ui_openui 节 / shared·server AGENTS.md，git 历史可查），活文档内 spec 引用同步摘除 |
| 2026-10-31 | 交付沉淀：spec `2026-10-31-openui-classic-layouts-design.md` 当日交付当日按沉淀管线移除（结论已落 OPENUI_CARD_DESIGN_LANGUAGE v6 / CHAT_CARD_CATALOG data_ui_openui 节 / shared·server AGENTS.md，git 历史可查），活文档内 spec 引用同步摘除 |
| 2026-10-31 | 图片帧比例治理批次（OpenUI §4.5 决策链：显式 aspect > 真实比例[相册元数据/网络图 intrinsic] > 组件缺省框；ImageGallery 定高变宽）——纯渲染层无 spec，结论直落 OPENUI_CARD_DESIGN_LANGUAGE v7 / CHAT_CARD_CATALOG data_ui_openui 节 |
| 2026-10-31 | 相册 APP 组合方式批次（PhotoGrid 方形照片网格 + AvatarRow 人物头像条 + CardHeader 查看全部动作；组件 95→97；lint 第五条 Grid 装照片引导 PhotoGrid）——无 spec，结论直落 OPENUI_CARD_DESIGN_LANGUAGE v8 §4.6 / CHAT_CARD_CATALOG data_ui_openui 节 |
| 2026-10-31 | 「查看全部」点击无效真机回归修复（@ToAssistant 实路由上行 + 渲染层缺省动作兜底 + server 黄金示例/lint 第六条）——无 spec，结论直落 OPENUI_CARD_DESIGN_LANGUAGE v8.1 / CHAT_CARD_CATALOG data_ui_openui 节 |
| 2026-11-01 | 交付沉淀：spec `2026-11-01-openui-turn-native-design.md` + plan `2026-11-01-openui-turn-native.md` 按沉淀管线移除（OpenUI 回合原生 M1——结论已落 CHAT_CARD_CATALOG data_ui_openui 节 / CHAT_PROTOCOL_TECH_SPEC §2.9 / server·shared AGENTS.md，git 历史可查）；真机遛狗六场景待执行 |
| 2026-11-01 | OpenUI/协议线交付沉淀第三轮（12 篇）：specs 2——`openui-wire-format-toggle`（双格式对比实验已收口：OpenUI 转正默认线并于同日升级回合原生，开关现行语义落 CHAT_PROTOCOL §2.9 + 目录 data_ui_openui 节）/ `openui-layout-controllability`（批次已合 main + 四场景验收全过，结论落设计语言 v9 + 目录）；plans 10——`agent-step-timeline`/`admin-llm-trace`（M1/M2 已合 main，spec 留 M3 在途）/ `hybrid-m2-a2ui`（M2 已合 main）/ `cloud-agent-observability`（被 admin-llm-trace 线取代）/ `chat-type-taxonomy`（重构已转正）/ scan×2、`cos-backup-and-tailscale`、`ota-background-download`（均已上线，配套 spec 前轮已清理）。同步：三篇在途 spec 状态头刷新（hybrid D4 翻转注记 / compose-alignment P2 已合 / step-timeline M1+M2 已合）；活文档过时口径修正（目录 type 全集 9→11 值 + 总表补 data_ui_openui 行 + M4 已合 main；shared/AGENTS openui 批次编年压缩为机制要点+指针；设计语言状态头 v1→v10） |
| 2026-11-07 | 索引补录 `2026-11-07-layered-agent-runtime-design.md` + plan `2026-11-07-layered-agent-runtime-m1.md`（分层 Agent runtime：One Agent, Two Runtimes 七层模型，M1 契约/策略/执行器端云同源在途） |
| 2026-11-07 | M1 已合 main（`40eafd36e`）；索引补录 plan `2026-11-07-layered-agent-runtime-m15-m2.md`（M1.5 OpenUI 白名单/prompt 资产真引用化 + M2 工具目录化，spec 状态行与里程碑表同步） |
| 2026-11-08 | 索引补录 spec `2026-11-08-chat-value-domain-ideal-design.md` + plan `2026-11-08-chat-value-domain-ideal.md`（chat 消息值域一步到位终态：13 值 4+1 分类 + parts-first 持久化 + Room v28 重置 + legacy 机器全删；9-Task 全量交付，结论落位 ADR-016 D1 / CHAT_CARD_CATALOG §0 / CHAT_PROTOCOL_TECH_SPEC / shared·androidApp AGENTS.md / chat.yaml §3.2） |
| 2026-11-26 | 索引补录 spec `2026-11-24-local-turn-openui-unification-design.md` + plan `2026-11-24-local-turn-openui-unification.md`（本地回合 OpenUI 统一：L7 合线 turn-native + 回滚闸 + 流式预览 + 工具句柄；12 任务 + T13 修复全量交付，结论落位分层 runtime spec §3 决策 1 / CHAT_PROTOCOL_TECH_SPEC §2.10 / CHAT_CARD_CATALOG / shared·androidApp·server AGENTS.md） |
| 2026-11-29 | 状态复核：本地 OpenUI 统一 U1/U2/U4 与 AG-UI 迁移 M1~M3 已合 main，索引去除「待合/在途」旧状态；U3 iOS 本地镜像与 AG-UI M4 语义扩展保留在途 |
| 2026-12-03 | 索引补录 spec `2026-12-03-hybrid-turn-control-plane-design.md` + plan `2026-12-03-hybrid-turn-control-plane.md`（HYBRID 回合控制面 H2-core：shared `domain/chat/hybrid/` 单 Owner 租约 + epoch fencing + 安全点检查点 + 出端闸，server `agent/hybrid/` 内存态托管 + `/agent` lease/handoff 协议面；分层 runtime spec 决策 2 显式翻案为三模式；结论落位 ADR-018 §6 / CHAT_PROTOCOL §2.11 / shared·server AGENTS.md；H1/H3/H4 在途） |
| 2026-12-03 | spec §11 追加 H3-min 端云接力回合并交付：server `hybridTurnRoute`（`/handoffs/{id}/start` 续跑：confirmReady → `HandoffSeeder` 种子落流 → `[handoff]` 续跑输入 → `runId=turnId:epoch` → 自关租约）+ Android `hybrid_turn_enabled` 开关 / `!hybrid ` 前缀 / `ChatViewModel.runHybridTurn`（本地 `maxLlmRounds=1` 安全点移交，shared `HandoffCheckpointFactory` + `streamChat(maxLlmRoundsOverride)`）；结论落位 CHAT_PROTOCOL §2.11 / shared·server·androidApp AGENTS.md |
| 2026-12-04 | H3-min 真机回归后两项改进：① 检查点携带端侧工具真实结果（shared `ToolResultTap` 策略边旁路 → `ChatStreamEvent.ToolCallFinished` → VM 回填 → 工厂经出端闸清洗/截断），云端不再重取；② 回合留痕 `hybrid_local_steps` + 性能行「端云协同 · 端侧 N 步 → 云端」标签；会话失效自愈（`isCloudSessionInvalid` 扩 `session_terminal`）同批；结论落位 spec §11 / CHAT_PROTOCOL §2.11 / shared·androidApp AGENTS.md |
| 2026-12-04 | HYBRID 回合控制面交付合 main（H2-core + H3-min + H4 第一刀）：实施计划清理（结论已落 CHAT_PROTOCOL_TECH_SPEC §2.11 / ADR-018 / 模块 AGENTS.md，设计 spec 保留）；同日受控重测推翻首版归因并修复日期参数 / 全库加载 / 停止生成（评估快照 §7.1） |
