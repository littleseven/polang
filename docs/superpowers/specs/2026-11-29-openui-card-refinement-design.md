# OpenUI 卡精致化（Card Design Language v14）——产品与架构设计 Spec

> **日期**: 2026-11-29
> **来源**: 用户需求——「当前 OpenUI 组合的一些效果看起来并不精致，希望像相册统计等 OpenUI 界面可以设计的精致一些」；真机实证卡 = 聊天页「相册盘点」卡（2026-11-28），Ardot 提案帧 `proposal-openui-stats-refined`（OpenUILayouts 页 `567:1`）用户已确认方向
> **上位约束**: `docs/08-UI-SPECS/OPENUI_CARD_DESIGN_LANGUAGE.md`（v13，本 spec 把它升到 v14）、`docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md` data_genui_program 节、`CHAT_PROTOCOL_TECH_SPEC.md`
> **同批对齐**: 整理首页 v3（`2026-11-28-organize-home-redesign-design.md`）——卡内视觉语言与整理页同源：卡底 `surfaceContainer`、次级文字 `onSurface × 0.62`、统计条 28sp + 细分隔线、左导轨提示块、主色进度/柱
> **状态**: 已定稿（用户 2026-11-29 评审：§10 三项建造者决定 D1 / D2 / D3 均按建议采纳）

---

## 1. 问题陈述

模型按现有设计语言（v13）组合出来的统计类卡片，真机上呈现为「文字报告」：

1. **卡底亮一档**：`Card` 用 M3 默认容器色 surfaceContainerHighest（#2C2C2C），Ardot 帧与任务卡都是 surfaceContainer（#1A1A1A）；卡内的 surfaceVariant 块（追问条）与卡同色，边界消失。
2. **弱色看不清**：onSurfaceVariant #7F7F7F 落在卡底上只有 3.49:1（Light 更低），统计标签 12sp 几乎不可读。
3. **数字挤、账对不上**：32sp 数字三等分并排，相邻两数间距仅约 15dp；Hero 总量与其下类目的「可释放」没有可加关系。模型首稿写过两行统计，被布局门禁 R2「签名件一卡一件」打回后，把第二组数字改写进提示块和一段文字——同一组数字说两遍。
4. **字阶倒挂**：卡内正文 16sp 比提示块正文 14sp 还大；一卡 16 / 14 / 12 三种字号无层级，正文成为视觉主体。
5. **动作挤在卡底**：多个文字按钮并排贴卡底边；追问条放在卡内（prompt 明文要求数据卡把它追加在 Card 末尾）。
6. **没有「图」**：相册统计卡没有一张照片、没有一条进度、没有柱图。

## 2. 目标 / 非目标 / 反目标

**目标**

- 统计/概览类卡有一个清晰的视觉主体（数字条、进度、图），正文退为导语与收尾。
- 卡内数字只出现一次，且总量可由明细逐行相加得到。
- 所有卡内说明文字在 Dark / Light 下都读得清（对比度 ≥ 4.5:1）。
- 追问条统一在卡外；卡内至多一个主按钮。
- 与整理首页 v3 用同一套卡内视觉语言。

**非目标（本期不做）**

- 新的检测/取数能力；M2 方案闭环（「让 AI 整理」）。
- A2UI 线（已于 2026-11-05 退役）。
- 相册照片类卡（PhotoGrid / Banner / CompareRow / Timeline）的构图——它们的皮肤不在本次变更面。

**反目标（做成了也算失败）**

- 行为色与数据色混用后分不清「可点」与「只是数据」：主色仍只给可操作控件与选中态，装饰不动用主色（§3 原则 5 对柱图的例外须守住「单系列、无选中冲突」）。
- 为了精致而让模型多写组件：组件数增加导致校验失败率上升。
- 旧端收到新卡整卡降级：任何新组件/新属性都必须让旧端「可用」而非「不可读」（LANG_VERSION 协商 + 未知组件可见降级已具备）。

## 3. 设计原则（卡内设计语言 v14）

1. **卡底与全 app 聊天卡同档**：`Card` 容器 = `surfaceContainer`（对齐 Ardot 帧 `$2:156`）。
2. **卡内次级文字不用 onSurfaceVariant**：统一 `onSurface × 0.62`（Dark 约 5.4:1、Light 约 5.3:1）。新增 `OpenUiCardTokens.secondaryText` / `secondaryTextAlpha`，所有卡内 CAPTION、标签、轴标签、说明行取它。
3. **一卡一个视觉主体**：统计条、进度、图表、题图四选一为主角；正文只做导语（≤ 2 句）或收尾（≤ 1 句）。
4. **数字只说一遍**：总量 = 明细之和；分量不重复出现在提示块或正文里。
5. **动作有主次**：卡内至多一个主 `Button`；追问选项一律在卡外（`FollowupBar`）。
6. **与整理页同源**：同样的统计条、同样的进度行、同样的左导轨提示块——用户在 chat 卡与整理首页之间看到的是一套东西。

## 4. 皮肤规格（逐组件）

通用：卡底 `surfaceContainer`、圆角 16、内边距 16；区块间距 16；卡内次级文字 13sp（原 CAPTION 12sp 在卡内读不清，统一提到 13sp，轴标签仍 12sp）。

| 组件 | v13 现状 | v14 |
|------|---------|-----|
| **Card** | M3 默认容器色（surfaceContainerHighest） | `surfaceContainer`；内边距 16、圆角 16 不变 |
| **Markdown（卡内）** | 16sp / 行高 24 | **15sp / 行高 22**；对话形态（不在 Card 内）仍 16 / 24 |
| **Text.CAPTION（卡内）** | 12sp onSurfaceVariant | 13sp `secondaryText` |
| **StatRow** | 32sp 等分并排，标签 12sp 弱色，格间无分隔 | 数字 **28sp** Bold tnum（超宽自动缩到 20sp）、标签 13sp 次级色、**格间 1dp 细分隔线**（`outlineVariant`，高 36dp）、格内左右各 8dp |
| **StatItem** | 同 StatRow 单元 | 同上（与 StatRow 共用单元皮肤） |
| **Callout** | 语义色淡底色块；图标 + 标题同列，正文缩进在图标右侧 | **左导轨**：底 `surfaceVariant`、左缘 3dp 语义色竖条（上下留 0，随圆角裁切）；标题行 = 18dp 语义色图标 + 14sp SemiBold `onSurface`；正文 14sp `onSurface × 0.8` 通栏；可选动作行右对齐（见 §5.2） |
| **TextCallout** | 另一个独立组件：自己的色块（8dp 圆角 + 22dp 图标），与 Callout 各画各的 | 与 Callout **共用同一左导轨表面**（`variant` neutral / info / success / warning / danger 映射到同一组语义色与图标） |
| **Label / 小号 TextContent** | 与卡内 CAPTION 视觉相同（12sp onSurfaceVariant），但不在本表内 | 卡内同走「次级文字」规则：13sp / 行高 17 + `secondaryText`（显式 `colorRole` 仍优先）；卡外不变 |
| **Progress** | 4dp 轨道 surfaceVariant + primary 填充 | 轨道改 `onSurface × 0.12`（Light 下 surfaceVariant 与卡底几乎同色，看不见）；填充 primary；高度 6dp、圆角 3 |
| **ProgressRow（新）** | — | 见 §5.1 |
| **BarChart（单系列）** | 蓝 `#64B5F6` + `onSurface × 0.06` 柱道，柱高按 `barAreaHeight` | 柱 **primary**、去掉柱道、柱顶圆角 4dp、绘图区高 72dp；轴标签 12sp 次级色，抽稀规则不变；选中柱 primary、未选中柱 alpha 0.45（既有 `barUnselectedAlpha`） |
| **BarChart（多系列）/ Pie / Line** | chartPalette | 不变 |
| **FollowupBar** | prompt 要求数据卡把它放在 Card 内末尾 | **一律在卡外**：`root = Column([Card([...]), FollowupBar([...])])`；行皮肤不变 |

> 未列出的组件（Button、Tag、List、表单族、图片类）皮肤不变。

## 5. 新能力（语言面）

### 5.1 ProgressRow

```java
ProgressRow("内容标签", "5,171 / 7,888", 66)      // label*, value*, percent*
ProgressRow("人脸索引", "1,137 / 7,888", 14)
```

- 形态：上行「label（14sp `onSurface`）…… value（13sp 次级色）」两端对齐、下行 `Progress(percent)`；行高约 40dp，同一父容器内多行间距 12dp。
- `percent*`：0..100 数字，渲染期截断；`value*` 为展示用字符串（LLM 给什么显示什么，渲染器不做本地化拼接）；`label*`。
- 用途：索引就绪度、存储占比、任务进度——「标签 + 数值 + 进度条」是统计类卡里出现频率最高的组合，今天要用 `Row([Text, Text], weights = [1, 0]) + Progress(n)` 三个组件拼，行距靠父容器默认 12dp，拼出来是松的。

### 5.2 Callout 动作

```java
Callout("约 33%。跑一次内容标签扫描后，搜索和分类会更准。", "还有 2,717 张没打标签", "WARNING",
        actionLabel = "去扫描", action = @Navigate("organize", "scan"))
```

- 新增可选 `actionLabel` / `action`（语义同 CardHeader：有 actionLabel 必配 action；渲染层缺省兜底合成 `@ToAssistant(actionLabel)`，与 CardHeader/ListBlock 同口径）。
- 渲染：标题行下方右对齐一行 13sp SemiBold primary 文字按钮。无 actionLabel 时外观同 §4。

### 5.3 协议影响

- 组件集 104 → 105（+ProgressRow）→ `OpenUiContract.LANG_VERSION` 2 → 3（bump 规则：组件集扩容 +1）。
- server 需同步 `ALLOWED_COMPONENTS`（自动随 `OpenUiLibrary.componentNames`）、`RenderOpenUiValidator` 相关计数测试、DSL_RULES 签名段与黄金示例。
- **部署节奏**：LANG_VERSION bump 后，server 一部署、旧端的新卡会显示「新版内容格式」提示行（机制设计如此）。server 部署应与 App 发版对齐，或把 ProgressRow 放到 App 先发、server 后部署的顺序（旧端对未知组件是可见降级块而非崩溃，但体验不佳）。
- Callout 新增属性是向后兼容的可选属性，不触发 bump（随同一批走）。

## 6. 构图范式：相册统计卡

```
root = Column([Card([
  Row([Text("相册盘点", "HEADLINE"), Text("共 12.7 GB", "CAPTION")], weights = [1, 0], align = "baseline"),
  StatRow([{value: "7,888", label: "照片"}, {value: "260", label: "视频"}, {value: "564", label: "人物"}]),
  Text("索引就绪度", "SUBHEAD"),
  ProgressRow("内容标签", "5,171 / 7,888", 66),
  ProgressRow("人脸索引", "1,137 / 7,888", 14),
  Callout("约 33%。跑一次内容标签扫描后，搜索和分类会更准。", "还有 2,717 张没打标签", "WARNING",
          actionLabel = "去扫描", action = @Navigate("organize", "scan")),
  BarChart("按月新增", buckets)
]), FollowupBar([...])])
```

规则（写进 DSL_RULES「版式范式菜单」）：

- 「统计我的相册 / 相册盘点 / 相册概况 / 空间去哪了」类问题 → 首选此范式。
- 标题行 = HEADLINE + 右侧 CAPTION（总量、时间范围等一句话背景），不用 Markdown 标题。
- 数字只在 StatRow / ProgressRow / Callout 里出现，正文（Markdown）至多一句导语或一句收尾。
- 比例类事实（已打标 x/y、已索引、存储占比）用 ProgressRow，不写成句子。
- 需要用户下一步动作时，用 Callout 的 actionLabel/action 或卡内唯一主 Button；追问放卡外 FollowupBar。
- 有月度/年度分布数据（`#histogram` 句柄）时，卡尾放一张 BarChart。

## 7. 规则与校验（shared）

- **布局门禁**：`OpenUiLayoutValidator` R2 的签名件清单不变（StatRow 仍一卡一件）；「数字只说一遍」不设硬规则（语义判断），靠范式引导。
- **无声矫正 N7（新）**：`Card` 直接子级出现 `FollowupBar` → 机械上提为 root `Column([Card([...其余子级]), FollowupBar([...])])`（有唯一正确解；已在 Column 下的不动）。存量卡无需迁移（渲染不变，只是新卡不再被教成卡内追问）。
- **prompt**：DSL_RULES「后续选项」段的「数据卡则在收尾 Markdown 讲解之后、Card 内末尾追加同一个 FollowupBar」改为「数据卡同样放卡外」；`OpenUiTurnNativeContract.DATA_CARD_GUIDE` 的「首子级先放一段 Markdown 导语」改为「统计类卡首子级用标题行或 StatRow，导语可省」。

## 8. 分期

| 期 | 范围 | 依赖 |
|---|------|------|
| **P1 皮肤（无协议变更）** | Android：Card 容器色、卡内 Markdown 15/22、CAPTION 13sp 次级色、StatRow 28sp + 分隔线、Callout 左导轨、Progress 轨道色、单系列柱图主色；prompt：统计卡范式（不含 ProgressRow / Callout action）+ 追问条卡外；N7 矫正 | 无 |
| **P2 语言面** | ProgressRow + Callout actionLabel/action（Android + server 白名单/签名/黄金示例）+ LANG_VERSION 2→3 | P1 |
| **P3 iOS 跟随** | `OpenUiNodeRenderer.swift`（Card / StatRow / Callout / Progress / ProgressRow）、`OpenUiCharts.swift`（BarChart）按本文档对齐；记 parity 台账 | P1 |
| **Ardot** | OpenUILayouts 页：`proposal-openui-stats-refined`（`567:1`）正典化为 `pattern-album-stats`；补 `comp-statrow`、`comp-callout`（左导轨三 tone）、`comp-progressrow` 规格帧；`OPENUI_CARD_DESIGN_LANGUAGE.md` §4–§6 同步 v14 | 与 P1 同批 |

## 9. 红线核对

- **[PRIVACY]**：纯渲染层与提示词变更，无新增数据面。
- **[PERF]**：分隔线、导轨、进度条均为 O(1) 绘制；StatRow 自动缩字逻辑沿用。
- **[I18N]**：渲染器不新增写死文案（Callout 动作文案、ProgressRow 文本全由 LLM 给）；无需新增 strings。
- **[PARITY]**：`OPENUI_CARD_DESIGN_LANGUAGE.md` 是双端视觉 SSOT，iOS 按 §4 表逐项对齐；截图比对以 §4 为验收清单。
- **[DOC-SYNC]**：代码、设计语言文档、CHAT_CARD_CATALOG、Ardot 帧同一批次交付。

## 10. 建造者决定（用户 2026-11-29 评审，三项均按建议采纳）

- **D1 柱图单系列改主色**：与「行为色只给可操作控件」原则有张力。建议采纳——整理首页 v3 的空间条、索引带、进度行都已是主色，chat 卡继续用蓝会在同一屏里出现两套数据色；选中态靠未选中柱压暗区分，不冲突。
- **D2 ProgressRow 进 P2 而不是 P1**：P1 先用 `Row + Text + Progress` 组合并靠范式引导，等 App 发版窗口与 server 部署对齐后再进 P2。
- **D3 卡内 CAPTION 12 → 13sp**：全卡生效，影响面大但只动一个 token。

## 11. 验收标准

1. 真机复现卡（「统计我的相册」）与 Ardot `pattern-album-stats` 帧逐项一致：标题行、统计条分隔线、进度行、左导轨提示块（不含动作；动作行为 P2 验收项）、柱图、追问在卡外。
2. 卡内所有次级文字对卡底对比度：Dark ≥ 4.5:1、Light ≥ 4.5:1（取色实测）。
3. 既有 OpenUI 单测全绿 + 新增：StatRow 分隔线/字号、Callout 导轨、N7 矫正（FollowupBar 上提）各一组。
4. 裸 Markdown 对话回复字号不变（16 / 24），仅卡内正文变 15 / 22。
5. 旧端（LANG_VERSION 2 的 App）收到含 ProgressRow 的卡：可见降级块，不崩溃（P2 验收项）。
