# OpenUI 卡内设计语言（OpenUI Card Design Language）

> **状态**：生效中（v17，2026-12-11 合影卡范式与 PhotoGrid 状态占位；批次史见 §6 变更记录）
> **适用**：OpenUI 协议渲染的全部聊天卡片（`data_genui_program`，2026-11-08 自 `data_ui_openui` 语义化改名），Android 先行，iOS 跟随
> **上位约束**：根 `AGENTS.md`（[PARITY]/[I18N] 红线）、`docs/08-UI-SPECS/PARITY_MASTER_PLAN.md`
> **实现锚点**：`shared/src/commonMain/resources/design-tokens.json` 的 `openUiCard` 组（原始视觉值 SSOT）→ `scripts/gen-design-tokens.py` 生成双端 `OpenUiCardTokens`；`androidApp/.../openui/OpenUiCardTokens.kt` 与 iOS `OpenUiTokens.swift` 仅做语义映射 + 卡内上下文；`OpenUiNodeRenderer.kt`（组件皮肤）、`OpenUiCalloutSurface.kt`（Callout / TextCallout 共用左导轨表面，v14）、server `OpenUiTurnNative.SYSTEM_PROMPT`（= shared `OpenUiTurnNativeContract.buildSystemPrompt()` 组装；LLM 构图引导 = `OpenUiPromptAssets.DSL_RULES`）

## 0. 定位与三条架构原则

1. **样式收敛在渲染器**：LLM 只选择组件与数据，不控制任何样式数值。一切颜色/字号/间距/圆角由 token 与组件皮肤定死——这是 OpenUI 与 render_html（H5 线）的本质差异，也是风格一致性的保证。
2. **~~A2UI 是对照组，样式冻结~~（对照组已退役 2026-11-05）**：OpenUI 的一切视觉演进不进 A2UI 线——A2UI 对照线已于 2026-11-05 全量退役（OpenUI 唯一化），本原则使命完成；生成物 `A2uiCardTokens` 仅余几何尺寸只读复用（命名债，更名须走 token SSOT + codegen 管线）。没有规范约束的渲染结果就是对照组本身。
3. **规范即 PARITY 契约**：本文档是 OpenUI 卡片的视觉 SSOT。iOS 跟随实现以本文档 + token 为准，不读 Android 源码；双端截图比对以本文档的组件皮肤小节为验收清单。
4. **组合收敛在规则层**（2026-10-31 v9）：LLM 自由组合，组合合法性由 server 确定性规则保证（无声矫正 OpenUiLayoutNormalizer + 结构门禁 OpenUiLayoutValidator；spec 已随交付清理，git 历史可查）；「不奇怪」是规则保证的下限，「最优」仍靠版式范式菜单软引导。版式范式的视觉 SSOT = Ardot OpenUILayouts 页（§4.7）。
5. **卡内文字读得清、与整理页同源**（2026-11-29 v14）：卡底 = `surfaceContainer`（与全 app 聊天卡、Ardot 帧同档）；卡内说明文字不用 onSurfaceVariant（统一 `onSurface` × 0.62，设计目标 Dark / Light 对比度均 ≥ 4.5:1）；统计条 / 进度 / 左导轨提示块与整理首页 v3 是同一套卡内视觉语言；一卡一个视觉主体（统计条、进度、图表、题图四选一），正文只做导语或收尾、不成为视觉主体（统计卡内正文至多一句，§4.8），数字只说一遍（总量 = 明细之和）。

## 1. 色彩系统

### 1.1 职责分离：行为色 vs 数据色（第一原则）

| 类别 | 用途 | 取值 | 规则 |
|------|------|------|------|
| **行为色** | 可操作控件与其选中态：Button、Tabs 选中胶囊、Slider、Switch、图表选中高亮；**单系列柱图柱色（v14，决定 D1）** | `colorScheme.primary`（app 主色，不另设） | 一卡内 primary 大色块 ≤ 3 处；装饰元素禁用。单系列柱图用 primary 是唯一的数据面例外：与整理首页 v3 的空间条 / 索引带 / 进度行同源（同一屏不再出现两套数据色），选中态靠未选中柱压暗区分、不与「可点」混淆；只限单系列 `buckets` 形态（§3.1） |
| **数据色** | 图表数据编码（多系列柱/扇形/折线；单系列柱图 v14 起改 primary，见行为色行） | `OpenUiCardTokens.chartPalette` 6 色离散板，**v16 主色优先**：前三色 = 正典帧 `pattern-stats-report` 环图三色（绿 `#07C160` / 琥珀 `#F2A93B` / 灰 `#8A8A92`，`chartPrimary` / `chartAmber` / `chartGray`），后三色蓝 / 紫 / 青为 ≥4 系列保留 | 只出现在图表内；不承担交互语义（选中高亮仍用 primary）；≤3 系列时板面即「主色 + 两个弱色」，不出现第二饱和色 |
| **语义色** | Callout tone（INFO/SUCCESS/WARNING/ERROR/NEUTRAL）、TextCallout variant（映射到同一组颜色与图标） | `StatusColor` 四色；NEUTRAL / neutral → 卡内次级色（`secondaryText`，v14） | 只用 StatusColor 体系，不新造 |
| **弱色** | 辅助文本（卡外）、装饰 Icon、多系列 / 官方形态柱图的柱道 | `onSurfaceVariant` / `onSurface` × alpha；**卡内次级文字 = `onSurface` × 0.62**（`OpenUiCardTokens.secondaryText`，v14） | 装饰性元素默认弱色；卡内说明文字不再用 onSurfaceVariant（落在 `surfaceContainer` 卡底上仅 3.49:1 读不清——v14 改 0.62，§2.1） |

> 背景（2026-10-25 真机）：M3 主色绿与 M4 图表蓝橙板同卡打架。裁决：行为色跟随 app primary 不动（跨卡一致性），数据色驻留图表边界内；冲突的真正解法是**收敛行为色面积**——装饰 Icon 一律弱色，primary 只给真正的行为。

### 1.2 表面阶梯与描边（v16，Ardot 风格模板 `style-template-quiet-dark` §01）

层次靠**明度阶梯 + 1px 描边**建立，不堆阴影（阴影只留给浮层与弹窗）。OpenUI 卡只用下面五档表面，全部是 `colorScheme` 语义 token，不写裸色：

| 档 | token | Dark | Light | 用途 |
|----|-------|------|-------|------|
| Surface Base | `background` | `#111111` | `#EDEDED` | 页面底色（卡外，渲染器不画） |
| Surface 1 | `surfaceContainer` | `#1A1A1A` | `#F7F7F7` | **Card 卡底**（L0，16dp 圆角，唯一最外层容器） |
| Surface 2 | `surfaceVariant` | `#2C2C2C` | `#F2F2F2` | **区块容器**（L1：Callout / TextCallout 左导轨块、FollowupBar 追问行、ListItem 列表行、输入框、Tabs 容器） |
| Surface 3 | `surfaceHigh`（v16 新增） | `#38383C` | `#E6E6EA` | **胶囊与悬浮**（L2：Tabs 选中块、中性 Tag、Progress 轨道、柱道、图标徽章） |
| Hairline | `outlineVariant` | `#2C2C2C` | `#E5E5E5` | **1dp 描边 / 分隔线**（Divider、StatRow 格间线、Tabs / 输入框 / 追问行 / 列表行描边） |

> 取值口径：hex 为 app `colorScheme` 现值（微信风阶梯，`design-tokens.json` v3.2.0）。Ardot 画布 `scheme/*` 是另一套值（S1 `#161618` / S2 `#1F1F22` / S3 `#2A2A2E` / hairline `#303034`），只表达「比 surfaceVariant 高一档」的层级意图——`surfaceHigh` 若照搬 `#2A2A2E` 在 app 深色阶梯里反而比 `surfaceVariant` 暗、Tabs 选中块会隐形，故按 app 阶梯落值。深色模式下 hairline 与 S2 同值（描边只作轻 reinforce，层级靠 S1→S2 明度差）。

- 文字三级：主文字 `onSurface`（标题与关键数字）/ 次级文字 `secondaryText` = `onSurface` × 0.62（说明与元信息，v14 口径不变）/ 三级文字 `onSurfaceVariant`（标签与占位、卡外）；
- 强调两色：Accent = `primary` `#07C160`（主操作、当前值与关键数据）+ Accent Soft = primary × 0.12（替代大面积实色的标签底）；Warning = `statusColor.warning` `#FF9800`（只用于待办与风险提示）；
- Card 自身**不加描边**（S1 落在 Base 上对比已足，正典帧 `pattern-album-stats` Card `strokes = null`）；描边只给 S2 / S3 块，让同级块之间在 S1 上分得清。

渲染器不自动包区块容器——分区是构图决策（LLM 用嵌套 Card/Callout 表达），皮肤是渲染器定的。

### 1.3 风格模板：克制的深色（v16，2026-11-30）

视觉 SSOT = Ardot OpenUILayouts 页两块展板：`style-template-quiet-dark`（令牌与规则）+ `style-template-samples`（组件样板），正典帧 `pattern-*` / `comp-*` 为构图落地。四条硬规则，渲染器皮肤与 LLM 构图引导共同遵守：

| # | 规则 | 落地口径 |
|---|------|----------|
| 01 | **一屏只放一个强调落点**：主操作或关键数字二选一，其余靠文字层级拉开 | 单系列柱图 / 进度条 / 主按钮同屏时只允许一个 primary 大色块；关键数字（如索引就绪度总百分比）可用 `colorRole = "PRIMARY"`，此时卡内不再放 primary 主按钮（prompt 黄金示例口径，§4.8） |
| 02 | **不用阴影做层次** | 卡内任何块不使用 elevation；层次只靠 §1.2 表面阶梯 + hairline 描边 |
| 03 | **字号只从七级里挑**：不写 13 / 15 / 22 这类中间值 | 字阶 = §2 七级表；v14 的卡内 CAPTION 13/17、SUBHEAD 15/21、卡内 Markdown 15/22 自 v16 起全部归一 |
| 04 | **间距只取 4 的倍数** | 沿用 v10 七档 `none…2xl`（0/4/8/12/16/24/32）；正典帧内偶现的 14 / 13 / 5 / 3 属展板手滑，不进 token（Card 区块间距仍 16、Callout 内边距 14/12→取 12、Callout 内部 gap 6） |

组件样板（`style-template-samples`）的画法约束，渲染器皮肤按此执行（§5 速查表逐行登记）：

- **按钮**：一屏只出现一个 primary 主按钮，其余降为次级（S2 底 + hairline 描边 + `onSurface` 文字）或文字按钮（primary 文字）。控件圆角 8。
- **输入与搜索**：S2 底 + hairline 描边、圆角 8；标签 Micro 11 在上。
- **列表行**：S2 底、圆角 12、内边距 12；前件图标 + 标题 Body 14 + 尾部状态字 Caption 12（状态色只表达状态）+ chevron。
- **状态与标签**：状态色只表达状态、不做装饰，同一行最多两种状态色；状态标签一律 **soft 底（statusColor × 0.12）+ 状态色文字**，中性标签 = S3 底 + `onSurfaceVariant` 文字；不再使用实心状态 chip。
- **分段控件**：选项 2～3 个为宜；**选中项靠 S3 表面提亮表示，不用强调色**；容器 S2 底 + hairline 描边、圆角 10、内边距 3。
- **空状态**：图标（S3 圆底）+ 标题 Subtitle 14 + 说明 Caption 12 + 文字按钮（primary）。

## 2. 字阶（OpenUiCardTokens，v16 七级）

字号只从下表七级里挑（硬规则 03，§1.3）；行高写进 token，不靠肉眼调。视觉 SSOT = Ardot 文本样式库（`Micro 11` / `Caption 12` / `Body 14` / `Subtitle 14` / `Title 17` / `Title 20` / `Display 28`）。

| role | 字号/字重/行高 | 用途 |
|------|-----------|------|
| **DISPLAY** | 28sp Bold，tnum 等宽数字，行高 36sp | 统计大数字：`StatRow` / `StatItem` 数字与独立 `Text("…", "DISPLAY")` 同源；一屏 ≤ 4 个（原 32/38，v16 降档） |
| HEADLINE | **17sp SemiBold，行高 24sp**（原 20 Bold / 26） | 卡片标题，一卡 1 个 |
| SUBHEAD | **14sp SemiBold，行高 20sp**（原 15 / 21） | 分区标题（Section 起头，前距升 lg） |
| BODY | 14sp，**行高 22sp**（原 20） | 正文 |
| CAPTION | 12sp，**行高 18sp**（原 16） | 辅助说明 / 脚注 / 元信息；卡内次级色 `secondaryText`，卡外 onSurfaceVariant |
| MICRO | 11sp，行高 16sp | 标签与角标：**图表轴标签 / 图例 / 图表标题、StatRow 标签、Tag 文字、输入框标签**。渲染器内部字阶，不是 LLM 可选 role |
| Banner 标题 | 20sp SemiBold，行高 28sp（`bannerTitle*`，组件内建） | Banner 通栏题图字 = 模块标题档（原 HEADLINE 20 Bold） |

DISPLAY 与其他 role 的差异不仅是字号：tnum 让多栏 stat tile 的数字纵向对齐。

卡内正文与数字：Markdown 正文卡内 14sp / 行高 22（= BODY，原 15/22；卡外 16 / 24 与对话气泡同字号不变）；StatRow 数字 28sp / 行高 36（= DISPLAY，Bold + tnum，超宽自动缩到 20sp 仍单行）。

> 帧内偏差裁决（v16）：正典帧 `pattern-album-stats` 的统计数字写了 22 SemiBold、Callout 标题写了 13，与展板硬规则 03「字号只从七级里挑」冲突（同一批次的 `pattern-stats-report` 统计数字即 Display 28）。展板是风格体系 SSOT，帧内两处按手滑处理：统计数字归 DISPLAY 28、Callout 标题归 SUBHEAD 14。

### 2.1 卡内上下文（2026-11-29 v14：`LocalOpenUiInCard`；v16 字阶归一）

渲染器靠一个 CompositionLocal 标记知道自己「是否画在卡面上」，据此切换卡内颜色；LLM 对此无感知，协议零变更。

- **语义**：`LocalOpenUiInCard`（`OpenUiCardTokens.kt`）= 「画在卡表面上」，缺省 `false`。读到 `true` 时只切换两件事——① 未声明 colorRole 的 CAPTION：颜色 onSurfaceVariant → `secondaryText`（**字阶 v16 起不再升档，卡内外同为 12/18**；柱图标题 / 轴标签同理换色，轴标签字号 MICRO 11）；② Markdown 正文字阶 16/24 → 14/22（`markdownTypography(inCard)`，= BODY）。
- **谁提供**：一律经 `OpenUiInCardScope { … }`（provide `true`）。① `OpenUiNodeRenderer` 的 Card 分支——Card 自身在外、只包子级；② 解包根 Card 直渲 children 的宿主：任务卡 `EngineerTaskOpenUiCard` 的内联信息区与全屏查看器（卡壳是宿主原生 Surface、不经过 Card 分支，必须自己包作用域，否则整张卡吃不到卡内次级色）。新增「直渲 Card children」的宿主同样必须包。
- **显式 `colorRole` 一律胜出**：卡内 CAPTION 规则只命中「role = CAPTION 且未声明 colorRole」（`isSecondaryCaption`）；声明了 colorRole（含 SURFACE 这一弱色角色）→ 颜色按原映射不改。卡外一切不变。
- **Modal 弹窗内容不算卡内**：弹窗是独立窗口表面，即便 Modal 嵌在 Card 里，其内容也显式 provide `false`，不继承卡内次级色。
- **唯一执行点**：卡内 CAPTION 说明文字的渲染入口只有 `OpenUiSecondaryCaptionText(text, modifier, colorRole, maxLines, overflow)` 一处——Text 组件 CAPTION 路径、CardHeader / InlineHeader 副题、`Label`、小号 `TextContent`、StatRow 标签、单系列柱图标题、卡不可用兜底文案全部经它。新组件的卡内说明文字一律复用，不要再手写「字阶 + 颜色」二选一。

## 3. 图表皮肤规范

### 3.1 BarChart

单系列（`buckets` 形态）自 v14（2026-11-29）起按下列皮肤；多系列 / 官方形态（`labels` + `series`）、Pie、Line 不在变更面（色板、柱道、120dp 行高原样）。

- 单系列柱色 = **`primary`**（v14 决定 D1：与整理首页 v3 同源，同一屏不出现两套数据色；原数据板首色蓝 `#64B5F6` 退役，`chartSingleSeries` 取值保留但单系列柱图不再读它）；
- 选中态：无选中态全部实色；有选中态只压暗未选中柱（`barUnselectedAlpha` **0.30**，v16 原自 0.45——未选中柱退成「柱道」质感，选中柱成为一屏唯一强调落点）、选中柱 primary——不再整图压暗；`selected` 非空却命中不了任何桶（state 残留 / 预选写错）→ 视同无选中、全部实色（`hasBarChartSelection`）；
- 柱端圆角：topStart/topEnd 4dp（`barCornerRadius`），柱底直角；
- 柱道（track）：**去除**——原每柱背后满高 `onSurface` × 0.06 柱道退役，`barTrackAlpha` 仅多系列 / 官方形态沿用（正典帧 `pattern-stats-report` ChartGrid 内的迷你柱图带 S3 柱道，属该帧构图件，组件皮肤不默认画）；
- 绘图区高 **84dp**（`barPlotHeight`，v16 原 72），行高 = 轴标签带 20dp + 84dp = 104dp；
- 标题与轴标签（v16）：图表 `title` 在卡内 = **SUBHEAD 14 SemiBold `onSurface`**（正典帧「按月新增」= 分区标题档；ChartGrid 内的迷你图表经 `LocalOpenUiChartCompact` 降为 MICRO 11 次级色）；轴标签 / 图例 = **MICRO 11** 次级色 `secondaryText`（卡外 onSurfaceVariant）；
- 标签抽稀沿用 `barChartLabelInterval`（自 A2UI 时代实现沿用，A2UI 线 2026-11-05 退役后归 OpenUI 渲染层自维护）：抽稀标签与普通标签同字阶同色，定宽 68dp、首尾按越界量向图表内收（`barChartLabelEdgeInset`）、中间居中；轴标签一律单行不折行（长标签折行会撑破「20dp + 72dp」定高行）。

### 3.2 PieChart

- 环形（donut）：`Stroke` 宽度 26dp（`pieRingWidth`），不用实心饼——环形中心承载总计数值；
- 中心显示总值（数据文本，无文案——[I18N]：渲染器不写死任何文字）；中心数值 Caption 12；
- 色板全板轮转（v16 主色优先：≤3 扇区 = 绿 / 琥珀 / 灰，§1.1 数据色行）；图例 = 色点 + label + 数值，图例文字 MICRO 11 次级色。

### 3.3 LineChart

- 色板轮转 + 数据点；null 断点断开折线。（面积渐变填充等增强留待后续版本。）

## 4. 构图模式（Composition Patterns）

模式 = 渲染器皮肤 + LLM 构图引导（server prompt 黄金示例）的合谋。LLM 照食谱组装，渲染器保证成品形态。

### 4.1 Stat Tile（统计大数字）

```
StatRow([{value: "7,120", label: "照片总数"},
         {value: "771",   label: "视频总数"},
         {value: "12",    label: "覆盖月份"}])
```

- **2026-10-31 起首选 StatRow 组件**（经典统计行固化：等分 + DISPLAY 28sp Bold tnum 数字 + **MICRO 11sp** 次级色标签居中（v16 原 13sp），格间 1dp × 36dp `outlineVariant` 细分隔线——v14 单元皮肤，见 §5；一行调用）；
  手写拼装形态 `Row([Column([Text("7,120","DISPLAY"), Text("照片总数","CAPTION")], align="center"), ...])` 仍合法但降级为备用（该形态的标签走 CAPTION 12）；
- **数字只说一遍（v14）**：总量 = 明细之和；同一组数字不在 Markdown 正文 / Callout 里复述——语义判断，不设硬规则，靠 §4.8 范式引导；
- 一行 2~4 个 tile 最佳；**反模式**：`Text("7894 张照片")` 纯文本统计行（数字不突出、无可比性）；
- 装饰 Icon 不进 stat tile；需要图标引导时单列 Icon 组件且**省略 colorRole**（自动弱色）。

### 4.2 Hero 封面

```
Banner("我的相册年度杂志", photo = photos[0].id, subtitle = "2026 · 12 个月")
```

- **2026-10-31 起首选 Banner 组件**（通栏题图横幅固化：图 + 底部渐变蒙层 + 左下白字标题/副题）；
  多图封面（2~3 张并排）仍用 `Row([Image, Image, Image])`；导语用 Markdown（关键数字加粗）而非纯 Text；
- Banner 图双源：photo 相册投影优先 / src https；**2026-10-31 比例治理（v7）起帧随图片真实比例自适应**（相册元数据 / 网络图 intrinsic，加载后采集单帧过渡），显式 aspect 仅用于强制造型（钳 [0.5, 2.5]），竖图不再需要手动传 0.75。

### 4.2.1 经典列表行（ListTile）

```
List([ListItem("海边日落", photo = photos[0].id, subtitle = "2026-07-18 · 三亚", trailing = "128 张"), ...])
```

- **2026-10-31 起 ListItem 实渲染化**（原纯元素形状升格）：前件三选一（photo 48dp 图 > image https 图 > icon 徽章）+ 标题/副题 + trailing 弱色小字；`List([ListItem...])` 纵向限高滚动即经典列表，独立用亦可；
- 前件缺省时是纯文字行（标题+副题+尾部），也是合法形态。

### 4.3 交互区（底部控制台）

- 交互组件（ChoicePicker/Slider/Switch/Button）成组收在卡尾，前置 SUBHEAD 分区标题；
- 需要更强分区感时用嵌套 Card 包裹交互区（L1 surface）；
- 联动文案（如「当前选中： X」）紧跟其交互源组件。

### 4.4 数据量构图引导

- 柱图 buckets > 12 时 LLM 应先聚合（按年/按季）或在回复正文说明，不原样塞 160 桶横滑；
- 单卡 Image ≤ 12 张（协议护栏），照片页横滑 List 每屏 2~3 列构图最佳。

### 4.5 图片帧比例决策链（2026-10-31 v7 起，全组件统一）

```
帧宽高比 = 显式 aspect prop（半信任，钳 [0.5, 2.5] = 强制造型）
        > 图片真实比例（端侧可信：相册 MediaStore 元数据 / 网络图 coil intrinsic 加载后采集，
          宽 sanity 界 [0.3, 3.0] 只防脏数据）
        > 组件缺省框（Image/ImageBlock 4:3、Banner/ImageTextLarge 16:9）
```

- 帧 = 真实比例时 `ContentScale.Crop` 退化为无损铺满——**竖图不再被缺省横框拦腰裁**，这是「布局时图片内容考虑图片比例及缩放」的落地口径；
- 覆盖组件：Image / ImageBlock / ImageTextLarge / Banner（通栏图全量）；ImageGallery 改**定高变宽**经典画廊形态（各条目帧随自身真实比例，等高不齐宽）；
- 定尺寸缩略图（ImageText 48dp / ListItem 48dp / ListBlock 48dp）与 VisualCard 背景图保持 Crop 裁切——缩略图/背景填充语义上裁切即正确；
- LLM 侧零负担：无需为竖图手传 aspect，显式 aspect 仅用于强制造型（如横幅必须 16:9）；
- 实现：`frameAspectOf(prop, realRatio, fallback)` 纯函数（OpenUiFrameAspectTest 钉住）+ `intrinsicAspectOf`（coil intrinsic 采集，NaN/零维防御）；加载中按缺省框占位，加载成功单帧过渡到真实比例；
- **刻意例外（2026-10-31 v8）**：PhotoGrid cell 恒 1:1、AvatarRow 恒圆形——网格/头像的均匀裁切本身是设计语义，不走真实比例链（人脸聚焦兜底构图）。

### 4.6 相册 APP 构图规则（2026-10-31 v8，对标 Google Photos / Apple 照片 / 小米相册）

相册类卡片按主流相册 APP 的签名组合形态构图，LLM 一行调用固化件，不再自由拼装：

| 签名形态 | 固化构图 | 出处 |
|----------|----------|------|
| 时间分组网格（相册主视图） | `CardHeader("2026年7月", subtitle = "128 张", actionLabel = "查看全部", action = @Navigate("scan_photos", "<handleId>")) + PhotoGrid(photos = [...], columns = 3)` | 三家主视图 = 日期/月份分组头 + 方形等宽网格 |
| 人物组合/合影卡 | `Row([Text(标题, "HEADLINE"), Text("12 张", "CAPTION")], weights = [1, 0]) + Text(时间范围, "CAPTION") + PhotoGrid` | 左侧标题 + 右侧张数 + 时间范围副题 + 方形照片网格；黄金程序 = `GOLDEN_GROUP_PHOTO_PROGRAM` |
| 人物区（面孔） | `AvatarRow([{photo: photos[i].id, label: "妈妈"}, ...])` | Google Photos/Apple 人物页 = 圆形头像 + 名字 |
| 回顾卡（年度/月度杂志感） | Banner 首屏 + StatRow 关键数字 + PhotoGrid 摘选 | Apple 回忆 / Google Photos 年度回顾 |
| 相册列表（封面+名称+计数） | `List([ListItem(title, photo = …, subtitle = 日期, trailing = "128 张"), ...])` | 三家相册 Tab 列表行 |
| 回忆条（大卡横滑） | `VisualCardBlock([...], layout = "carousel")`（既有件） | Google Photos Memories 条 |

- **PhotoGrid 是照片网格唯一形态**：cell 恒 1:1 Crop + 人脸聚焦 + 2dp 密缝 + 整网格 12dp 圆角（本机相册页 MediaGrid 同形态），columns 2|3|4 缺省 3，单件 ≤12 张（单卡图片上限同口径）；全量命中集 > 卡内张数时底部出**卡内分页条**（‹ 上一页 | 第 x/y 页 | 下一页 ›，2026-12-09 新增，页大小 = 卡内张数、卡内 ids 打头 + 全集补余、全集只取照片），点击缩略图仍走全量预览；iOS 待跟随；⚠️ 禁用 Grid+Image 拼装照片网格（v7 起 Image 帧随各图真实比例，网格犬牙交错，server lint 会提示）；
- **PhotoGrid 状态占位（v17，双端一致）**：id 解析中 = 同形灰底（Android 另有进度指示）；URI 已解析但缩略图加载中 = 同形灰底 + 进度指示；图片解码失败 = 同形灰底 + `IconSize.lg`（24）错误图标（Material `ImageNotSupported` / SF `photo.slash`）+ 五语 `chat_image_load_failed` / `Failed to load image` 无障碍文案；失败格恒正方形，不使用 WebView 破图图标，也不退化为无内容空白；
- **AvatarRow**：56dp 圆形 Crop + 人脸聚焦 + CAPTION 名字居下，横滑；photo 写相册投影 id；
- **CardHeader 尾部动作位**：actionLabel/action 可选——「分组标题 + 查看全部 >」是相册 APP 日期分组头签名形态，actionLabel 缺省不渲染尾部；**有 actionLabel 必配 action**（v8.1 真机回归：只传 actionLabel 曾致点击无效——action 缺省端侧兜底合成 `@ToAssistant("查看全部：<标题>")` 以用户消息上行，server lint 会提示）；v13 起浏览卡「查看全部」首选 `action = @Navigate("scan_photos", "<handleId>")`——handleId 即本卡绑定句柄 id 段，端侧就地开全屏翻页看**全量**命中集（不写则兜底发消息绕回模型，模型无全量展示手段只能再出 12 张卡，死循环）；
- 网格/头像是刻意裁切件（§4.5 例外），人像构图由人脸聚焦保障。

### 4.7 版式范式（2026-10-31 v9，Ardot OpenUILayouts 页 = 视觉 SSOT；v16 2026-11-30 扩至 13 帧）

十三帧（`docs/08-UI-SPECS/screens/refs/ardot/` 快照：`pattern-*.png` / `comp-*.png` / `style-template-*.png`；前八帧 2026-10-31 Dark 正稿 + Light 模式验证 8/8 过，`pattern-album-stats` 为 2026-11-29 v14 增补帧；v16 全部 13 帧按「克制的深色」重做并新增两块展板 + 两帧 Light 变体）：

| 帧 | 内容 | 引用 |
|----|------|------|
| style-template-quiet-dark | **风格模板 SSOT**：表面 5 级 / 文字 3 级 / 强调 2 色、字阶七级、间距与圆角、四条硬规则（§1.2 / §1.3 / §2） | style-template-quiet-dark.png |
| style-template-samples | **组件样板 SSOT**：按钮 / 输入与搜索 / 列表行 / 状态与标签 / 分段控件 / 空状态（§1.3 组件样板） | style-template-samples.png |
| pattern-stats-report | 统计报告签名骨架：Banner 题图（Title 20）→ StatRow（Display 28 + Micro 11）→ ChartGrid（主色柱 + S3 柱道 / 三色环）→ 中性 Callout | pattern-stats-report.png |
| pattern-album-stats | 相册统计卡签名骨架（v14，§4.8；v16 重做）：标题行（HEADLINE 17 + 右侧 CAPTION 12）→ StatRow + 分隔线 → SUBHEAD 14 + 总百分比 primary → 标签行 + Progress 4dp（S3 轨道）→ S2 底 Callout（语义色导轨）→ SUBHEAD 标题柱图；追问条在卡外 | pattern-album-stats.png |
| pattern-album-groups | 相册分组：CardHeader+actionLabel（primary 12 + chevron）→ 照片网格 → hairline 分隔 → 人物分组 → 人物区 | pattern-album-groups.png |
| pattern-compare | 前后对比：HEADLINE → CompareRow 统一双图帧 → CAPTION 说明 | pattern-compare.png |
| pattern-timeline | 时间轴：HEADLINE → Timeline（轴线+节点+缩略图行） | pattern-timeline.png |
| pattern-image-text | 图文混排双态：左图右文 `weights=[1,2]` / 左文右图 `[2,1]`（N1 矫正规则 + GOLDEN_LAYOUT 对应形态） | pattern-image-text.png |
| comp-comparerow | CompareRow 规格：有标签 / 无标签 | comp-comparerow.png |
| comp-timeline | Timeline 规格：带图 / 纯文字（卡内语境） | comp-timeline.png |
| comp-chartgrid | ChartGrid 规格：双图并排（柱+折线）/ 单图末格留空 | comp-chartgrid.png |
| pattern-album-groups-light | `pattern-album-groups` 的 Light 模式验证帧 | pattern-album-groups-light.png |
| pattern-album-stats-light | `pattern-album-stats` 的 Light 模式验证帧 | pattern-album-stats-light.png |

**对帧校准（2026-10-31，代码 → 帧 13 项）**：Card 壳 16dp 圆角（画布 chat 卡惯例，v16 展板「20 · 卡片与外层容器」指聊天外层容器、Card 不动）、Banner 蒙层 62%起 0.55、StatCell 数字/标签 2dp 间隙、AvatarRow 头像距 md=12、Callout 12dp 圆角 + IconSize.sm 图标；帧 → 代码 3 项（环图中心总值补帧、图例行距对齐 token）。

**v16 对帧（2026-11-30，代码 → 帧）**：字阶七级归一（§2）、表面阶梯 + hairline（§1.2）、图表标题 SUBHEAD / ChartGrid 内 MICRO、轴标签与图例 MICRO 11、StatRow 标签 MICRO 11、CardHeader 尾部动作 primary 12 + chevron、Divider hairline 1dp、Progress 4dp / S3 轨道、Callout 内边距与导轨左圆角、Tag soft 底、Tabs 选中 S3 提亮、追问行 / 列表行 / 输入框 S2 + hairline。**帧内 P2 构件不随 v16**（§4.10）：`pattern-album-groups` 的马赛克照片网格（左大图 + 右两张叠放）与人物胶囊（头像 + 名字 + 张数）、Callout 动作行。

### 4.8 相册统计卡范式（2026-11-29 v14）

「统计我的相册 / 相册盘点 / 相册概况 / 空间去哪了 / 索引就绪度」类问题的首选版式。prompt 版式范式菜单条目「相册统计/概览」内嵌黄金示例 shared `OpenUiPromptAssets.GOLDEN_ALBUM_STATS`（P1 版，只用现有组件；结构如下，原文以常量为准）：

```
root = Column([Card([
  Row([Text("相册盘点", "HEADLINE"), Text("共 12.7 GB", "CAPTION")], weights = [1, 0], align = "baseline"),
  StatRow([{value: "7,888", label: "照片"}, {value: "260", label: "视频"}, {value: "564", label: "人物"}]),
  Text("索引就绪度", "SUBHEAD"),
  Row([Text("内容标签", "BODY"), Text("5,171 / 7,888", "CAPTION")], weights = [1, 0]), Progress(66),
  Row([Text("人脸索引", "BODY"), Text("1,137 / 7,888", "CAPTION")], weights = [1, 0]), Progress(14),
  Callout("还有 2,717 张没打标签——跑一次内容标签扫描后，搜索和分类会更准。", "索引未完成", "WARNING"),
  BarChart("按月新增", buckets = [{label: "1月", count: 120}, …])
]), FollowupBar([Button("去扫描", @ToAssistant("开始内容标签扫描")), …])])
```

- **视觉 SSOT** = Ardot OpenUILayouts 页 `pattern-album-stats`（节点 `567:1`，快照 `pattern-album-stats.png`，§4.7）。注意该帧是含 P2 能力的完整形态——Callout 带动作「去扫描 ›」（P2 `Callout` 动作行）、进度行是 P2 `ProgressRow` 的目标形态；v14（P1）端侧把这两处渲染为 `Callout`（无动作行）与「`Row` 标签行 + `Progress`」两件拼装，其余逐项一致（§4.10）。
- 规则：标题行 = HEADLINE + 右侧 CAPTION（总量、时间范围等一句话背景），不用 Markdown 标题；数字只在 StatRow / Progress 行 / Callout 里出现、同一组只说一遍（总量 = 明细之和），卡内正文至多一句导语或一句收尾；比例类事实（已打标 x/y、已索引、存储占比）用「标签行 + `Progress(n)`」表达，不写成句子；分区标题右侧可带一个关键百分比 `Text("66%", "SUBHEAD", colorRole = "PRIMARY")`（v16：卡内唯一允许的 primary 文字，硬规则 01——它与进度条 / 柱图同为 primary，可共存，但此时卡内不再叠 primary 主按钮）；需要用户下一步动作时用卡内主 `Button`（一卡 Button ≤3 的 lint 不变），追问放卡外 `FollowupBar`（§4.9）；有 `#histogram` 等真实分布数据时卡尾放一张单系列柱图，没有该数据就不放（禁编造分布）。
- 卡内分区标题用 `Text("…", "SUBHEAD")`，**不用 CardHeader**：渲染器只把「SUBHEAD 字阶的 Text / 图表 / Table」当作分区起头自动升 ≥16dp 间距（§5 spacing 行），CardHeader 吃不到这档间距，它只留给带尾部动作位的分组标题（「查看全部 >」）。
- 真机验收入口：调试画廊「v14 皮肤样例」组五条样例——`v14 统计条` / `v14 Callout 三态`（INFO / WARNING / NEUTRAL + TextCallout 同源）/ `v14 Progress` / `v14 柱图`（8 桶 + 14 桶抽稀）/ `v14 相册统计卡`（直接引用 `GOLDEN_ALBUM_STATS`，不另抄一份）。

### 4.9 FollowupBar 位置（v14：一律卡外）

追问选项条是「回复收尾」的件，不是卡内件：**一律放 Card 外**，`root = Column([Card([...]), FollowupBar([...])])`（对话形态则是 `Column([Markdown(正文), FollowupBar([...])])`）。行皮肤不变（§5 FollowupBar 行）。

- **为什么**：卡底改 `surfaceContainer` 后，卡内 `surfaceVariant` 的追问条与卡同色、边界消失；多个文字按钮并排贴卡底边也挤——追问在卡外既是视觉决定也是语义决定（追问属于对话，不属于这张卡）。
- **prompt**：DSL_RULES 后续选项段明文「数据卡同样放卡外：root = Column([Card([...]), FollowupBar([...])])，FollowupBar 不进 Card」（原「Card 内末尾追加」口径已删）；`OpenUiTurnNativeContract.DATA_CARD_GUIDE` 同教——叙事类卡首子级放一段 Markdown 导语，统计/概览类卡首子级直接用标题行或 StatRow、导语可省。
- **无声矫正 N7**：模型仍把 `FollowupBar` 写成 Card 直接子级时，落库前由 `OpenUiLayoutNormalizer` N7 机械上提到该 Card 之后（有唯一正确解；机制与两个保守口径见 `shared/AGENTS.md` §2）。存量卡无需迁移——渲染不变，只是新卡不再被教成卡内追问。

### 4.10 v14 范围外 / P2 预告（未实现）

以下两项属语言面扩容（P2，届时 `LANG_VERSION` 2 → 3），**v14 未实现、协议未变**（组件集仍 104 项、`LANG_VERSION` 仍为 2），本文档不把它们当作现行皮肤：

- `ProgressRow(label*, value*, percent*)`——「标签 + 数值 + 进度条」一行一件（索引就绪度、存储占比、任务进度）。v14 用 `Row([Text, Text], weights = [1, 0]) + Progress(n)` 两件拼装替代；
- `Callout` 动作属性 `actionLabel` / `action`——标题行下方右对齐一行 12sp SemiBold primary 文字按钮（v16 字阶归一，原 13）。v14 渲染面 `OpenUiCalloutSurface` 已预留参数位，但调用点恒传 null（`actionLabel` 与 `onAction` 同时在场才渲染，不出死按钮）。
- **v16 帧内构件（2026-11-30，`pattern-album-groups`）**，均属语言面扩容（届时 `LANG_VERSION` 2 → 3）：
  - `PhotoGrid` 马赛克布局 `layout = "mosaic"`——左大图 + 右两张叠放（帧：整体 321×172、密缝 2dp、圆角 12），现有 3 列方格形态保留为缺省；
  - `AvatarRow` 人物胶囊——`items` 增可选 `count`（「42 张」），有 count 时渲染为 S3 胶囊（头像 24dp + 名字 Caption 12 + 张数 Micro 11，内边距 6/10/5），末尾「+N」hairline 描边胶囊由渲染器按 cap 合成；无 count 维持现行 56dp 圆形头像 + 名字形态。

不在 v14 变更面的还有：相册照片类卡（PhotoGrid / Banner / CompareRow / Timeline）的构图、多系列柱图 / Pie / Line、表单族与图片类组件皮肤。iOS 卡内皮肤跟随为 P3（按本文档 §2 / §3.1 / §5 逐项对齐）。

## 5. 组件皮肤速查（渲染器现状对齐表）

| 组件 | 皮肤要点 |
|------|----------|
| Card | 16dp 圆角（2026-10-31 v9 对帧校准：画布 chat 卡惯例，AppShapes.card=8 无此档；v16 展板「20」指聊天外层容器，Card 不动）+ Spacing.lg 内边距；**容器色 `surfaceContainer`**（S1，2026-11-29 v14）；**不加描边、不用阴影**（v16 硬规则 02）；子级在卡内上下文 `LocalOpenUiInCard` 下渲染（§2.1）；嵌套 = L1 surface |
| spacing（Row/Column/Card/Grid/List）/ Stack.gap / Spacer.size | 统一官方七档刻度（2026-11-01 v10 间距词汇统一）：none\|xs\|s\|m\|l\|xl\|2xl → 0/4/8/12/16/24/32dp（8pt 网格，映射 SSOT = `OpenUiCardTokens.spacingDpOf`）；缺省 m(12)；legacy 别名 COMPACT→xs / STANDARD→m / COMFORTABLE→l 保持存量卡视觉不变（A2UI 时代词汇，仅存为存量卡兼容，新程序不教学）；节奏规则 = server DSL_RULES 7.6（默认不写 / 一卡 ≤2 档 / 分区间隔 > 组内间隔 / Card 自带 16dp 内边距边缘不贴 Spacer）；渲染器对分区起头（SUBHEAD 字阶的 `Text` / 图表 / `Table`，`isSectionStart`）自动升 ≥16dp（`sectionGap`）——CardHeader 不在此列，卡内分区标题用 `Text("…", "SUBHEAD")`（v14 prompt 同教，§4.8） |
| Row/Column/Card align | 交叉轴五值 start\|center\|end\|stretch\|baseline（官方 align-items 语义，缺省 stretch = 子项铺满交叉轴：Row 子栏撑满行高、Column/Card 内容撑满整宽；baseline = 首行基线对齐，列向兜底 start）；stat tile 数字栏写 `align="center"`、高矮栏顶线对齐写 `align="start"` |
| Row weights | 按比例分栏（2026-10-30，CSS flex-grow 语义）：数字数组与组件子项一一对应（Divider/Spacer 不占槽位），缺省/个数不符回退全 1 等宽，负值/NaN 回退 1f（值域防御）；**0 = hug**（2026-11-02 v12，CSS flex-grow:0 子项按内容自尺寸）——「固定图标 + 弹性标题 + 贴边 chip」= `weights=[0,1,0]`；左图右文 = `weights=[1,2]` 配 `align="center"` |
| Grid | 通用 N 列网格（2026-10-30）：columns 1..4 缺省 2，children 按序填满各行、cell 等宽 `weight(1f)`，末行缺格补空位保持列对齐；四宫格 = `columns=2`；spacing/align 同 Row 词汇 |
| Box | 通用叠放容器（2026-10-30）：children 按数组序从底到顶叠放；align 九值 contentAlignment（缺省 topStart = Compose 官方缺省）；图上叠文字/角标 = `Box([Image, Tag], align="bottomStart")` |
| Spacer | 通用留白件（2026-10-30）：size∈xs\|s\|m\|l\|xl\|2xl → 统一间距刻度（见上方 spacing 行，缺省 m）；Row 内占宽、Column/Card 内占高；不参与 Row 分栏（与 Divider 同口径） |
| Text | §2 七级字阶；HEADLINE 17 SemiBold / SUBHEAD 14 SemiBold / BODY 14/22 / CAPTION 12/18 / DISPLAY 28 Bold tnum；CAPTION 默认弱色——**卡内 12/18 + 次级色**（v16：字阶不再升档，只换色；显式 colorRole 一律胜出）；`maxLines`（2026-11-02 v12）行数上限超行省略号截断，缺省不限 |
| Button | 圆角 8 控件档（v16）。variant（shared 枚举三值）：primary = M3 填充按钮（primary 行为色，整行宽；**一屏只放一个**，硬规则 01）；secondary = S2 `surfaceVariant` 底 + hairline 描边 + `onSurface` 文字（原 FilledTonalButton 退役）；tertiary = 文字按钮（primary 文字）。无 action 禁用（v15）。stretch 容器内各 variant 均整宽 = 官方主流形态 |
| BarChart | §3.1 |
| PieChart | §3.2 |
| LineChart | §3.3 |
| Image | 12dp 圆角；占位同形 surfaceVariant；横滑 List 内固定条目宽 200dp；aspect 缺省按图片真实比例（§4.5：相册元数据 / 网络图 intrinsic 同径，宽 sanity 界 [0.3, 3.0]，界外极长图轻微裁切），显式传 = 强制造型（clamp [0.5, 2.5]）；点击看大图（宿主动作 OpenPhoto → chat 内预览浮层单页，2026-10-30 由 PhotoEditor 编辑页改为预览页） |
| Icon | 无 colorRole → onSurfaceVariant 弱色；PRIMARY 仅强调性图标；`container="tonal"`（2026-11-02 v12）= 28dp r7 surfaceContainerHigh 容器块 + 15dp 图标（头部图标位形态） |
| Divider | **1dp `outlineVariant` hairline**（v16，原 0.5dp onSurface × 0.08——正典帧分隔线 = `scheme/outlineVariant` 1px） |
| Progress | 通用进度条（2026-11-02 v12）：**4dp 轨道（圆角 2dp）`surfaceHigh` + primary 填充**（v16，原 6dp onSurface × 0.12；v14 曾用 6dp / surfaceVariant）；value∈0..100 渲染期截断 |
| Tabs | **分段控件（v16）**：S2 `surfaceVariant` 容器 + hairline 描边 + 圆角 10 + 内边距 3 / 块间 2；**选中块 S3 `surfaceHigh` 提亮 + `onSurface` 文字，未选中 `onSurfaceVariant` 文字——不用 primary**（原「surfaceVariant 容器 + primary 选中胶囊」退役）；选项 2～3 个为宜，>4 横滑 |
| CheckBox/ChoicePicker/Slider/Switch | M3 控件 + token 色；整行 toggleable 大热区 |
| Table | 等宽列，超宽横滑；表头 Bold |
| Callout | 左导轨提示块（2026-11-29 v14，`OpenUiCalloutSurface`，与 TextCallout 同源；v16 对帧）：`surfaceVariant`（S2）底 + 圆角 12 裁切 + 左缘 3dp 语义色竖条通高（竖条随表面左侧圆角 12）；内容内边距 14（横）/ 12（纵），内部 gap 6；标题行 18dp 语义色图标 + **SUBHEAD 14 SemiBold** `onSurface`，其下 4dp 接正文 **Caption 12 次级色**通栏（不再缩进在图标右侧）；无标题 = 图标与正文同行顶对齐（间距 8dp）；tone INFO/SUCCESS/WARNING/ERROR → StatusColor，NEUTRAL → `secondaryText`；无标题且正文空白 → 整件不渲染；动作行（actionLabel/action）为 P2 未实现（§4.10） |
| Markdown | AgentMarkdown（mikepenz 唯一入口）；**卡内正文 14sp / 行高 22（= BODY），卡外 16 / 24**（v16 `markdownTypography(inCard)`；卡内不再用 15 中间值） |
| Accordion | 标题行 + 箭头，展开态渲染期本地态 |
| **M5 新增（2026-10-25 全量补全，89 项注册）** | |
| Stack / Separator / MarkDownRenderer | 官方别名：direction=row→Row/缺省→Column（gap 七档→Spacing、wrap→Flow*；align 五值官方语义缺省 stretch、justify 六值主轴分布，wrap=true 时 stretch/baseline 退化容器基线）；Separator→Divider 同皮肤；MarkDownRenderer→Markdown 同渲染 |
| CardHeader / InlineHeader | **HEADLINE 17 标题 + CAPTION 12 副题**（v16 对帧：标题 Title 17、副题 `onSurfaceVariant` 次级色；prop 名 subtitle/description 各一）；**尾部动作位 `actionLabel` = primary 色 Caption 12 + 10dp chevron**（v16，原弱色 CAPTION）；v14 起卡内分区标题首选 `Text("分区标题", "SUBHEAD")`——CardHeader 只留给带尾部动作位的分组标题（它不是渲染器的分区起头，吃不到自动升档的 ≥16dp，§4.8） |
| TextContent / Label / BoldText | size→字阶映射（small→CAPTION … large-heavy→HEADLINE）；Label=CAPTION 弱色，Label 与小号 TextContent 卡内同走 13/17 次级色规则（v14，`OpenUiSecondaryCaptionText`）；BoldText=Bold + subtext 弱 |
| TextCallout | variant 小写→tone 色（danger→error、neutral/缺省→`secondaryText`），title 必填 / description 可选；v14 起与 Callout 共用左导轨表面（原独立色块 8dp 圆角 + 22dp 图标已删） |
| CodeBlock | 等宽字体 + surfaceVariant 圆角块 + 横滑，language 弱色标注 |
| ImageBlock / ImageGallery | https src（[PRIVACY] 正则硬校验）；Gallery 横滑定宽 200dp，仅展示无大图页 |
| Tag / TagBlock | 胶囊（内边距 10/6、MICRO 11；**soft 底 = variant→tone 色 × 0.12 + 同色文字**，v16 原「tonal 0.12」口径不变）；TagBlock FlowRow 平铺；`tone`（2026-11-02 v12）状态 chip 档——**v16 起同样 soft 底**（primary / error / warning → 状态色 × 0.12 底 + 同色文字；neutral → S3 `surfaceHigh` 底 + `onSurfaceVariant` 文字），原实心底 + 反色文字退役（展板「状态标签一律 soft 底，不做大面积实色」） |
| IconText / ImageText / ImageTextLarge | 徽章/缩略图 + 标题副题列；Large=通栏 16:9 图 + 粗标题。ImageText/ImageTextLarge 图双源（2026-10-30）：`photo` 相册投影 id（photos[i].id，人脸聚焦 + 点击 OpenPhoto 大图，Image 同径）优先，`src` https 公网图兜底；未解析/非法 → 同形占位 |
| EntityList / ListBlock / Steps | 双列 key/value 行；序号圆点/缩略图列表（action 走宿主动作）；纵向步骤条（序号圆点 + 连接线） |
| Carousel / Buttons / IconButton | 横滑定宽条目；按钮组 Row/Column 平铺；M3 IconButton + surfaceVariant 圆底 |
| FollowupBar | 追问选项条（2026-11-28 重设计，组件库 103→104）：竖排全宽列表行（条间距 8dp），每行 **S2 `surfaceVariant` 底 + hairline 描边** r12 + 14/12 内边距（v16 加描边），左标签 BODY 14sp 单行省略号 + 右 16dp chevron 弱色（渲染层内置，LLM 不写）；≤3 项，每项仅 `@ToAssistant`，action 缺省端侧合成 `@ToAssistant(label)`；**一律放 Card 外**（2026-11-29 v14，§4.9） |
| Modal | open BINDABLE_BOOLEAN 真值弹 Dialog；关闭 → @Set($open, false)；弹窗是独立窗口表面，内容显式脱离卡内上下文（§2.1，v14） |
| Form / FormControl / Input / TextArea / Select / DatePicker / CheckBoxGroup / RadioGroup / SwitchGroup / Chips / OptionCards / EditableTable | 表单族：name 键控 → 交互即 @Set($name, 值) 直写 state（$ 前缀），他处经 $name 绑定读；Form 仅视觉分组；**输入框（Input / TextArea / Select）v16 = S2 `surfaceVariant` 填充 + hairline 描边 + 圆角 8**（M3 OutlinedTextField 改填充形态，原轮廓线形态退役）；其余 M3 件（FilterChip / OutlinedCard 等）+ token 色 |
| AreaChart / HorizontalBarChart / RadarChart / RadialChart / SingleStackedBarChart / ScatterChart | §3 图表皮肤同族：chartPalette 离散色 + CAPTION 弱标签 + 图例；Area=线下填充 0.2、Radar=蛛网多边形、Radial=同心环弧、Scatter=散点 z→半径 |
| SnippetCardBlock / OverviewCardBlock / ContextCardBlock / CompositeCardBlock / VisualCardBlock | Block 壳：items≥1，layout grid=FlowRow 双列 / carousel=横滑 200dp；Visual=大图底 + 渐变蒙层白字，题图双源（2026-10-31）：bgPhoto 相册投影 id 优先 / bgImageSrc https |
| MetricIndicatorInline / MetricIndicatorWithStrikethrough | DISPLAY 大数字 + trend ↑success/↓error；删除线旧值 |
| **经典组合版式批次（2026-10-31，95 项注册）** | |
| StatRow / StatItem | 经典统计行（§4.1 固化件）：items [{value*, label?}] 等分 weight（2~4 项）；**v16 单元皮肤**：数字 = DISPLAY 28sp Bold tnum（行高 36；`statValueStyle`，`TextAutoSize.StepBased` 20–28 步长 2 仍单行）+ **MICRO 11sp 次级色**标签居中（数字/标签 2dp 间隙），格间 1dp × 36dp `outlineVariant` hairline 细分隔线随 Row 垂直居中，每格左右 8dp 内边距，整体上下各 2dp；StatItem 独立 = 同一单元、不画分隔线 |
| Banner | 通栏题图横幅（§4.2 固化件）：photo 相册投影优先 / src https，底部渐变蒙层（上 62% 全透明→下缘 Black 0.55，v9 对帧校准）+ 左下白字标题（**Title 20 SemiBold / 行高 28**，v16 `bannerTitle*`；原 HEADLINE 20 Bold）副题（Caption 12/18）；帧 = 显式 aspect > 图片真实比例 > 16:9 缺省（§4.5）；无图 = surfaceVariant 纯色底 + 主题色文字；photo 图点击 OpenPhoto 大图 |
| ListItem | 经典列表行（§4.2.1，实渲染化；v16 对帧 `style-template-samples`）：**S2 `surfaceVariant` 底 + hairline 描边 + 圆角 12 + 内边距 12**；前件 photo 48dp 图 > image https 图 > icon（S3 圆角方块徽章内 15dp 图标）三选一 + 标题 BODY（≤2 行）/副题 CAPTION 次级色 + trailing 弱色小字（Caption 12）/ actionLabel 胶囊；**有 action 时尾部 16dp chevron**（v16）；action 整行可点 |
| 元素形状 18 件（*Item/Series/Slice/Point/ScatterSeries） | 仅作父组件数组元素的对象形状，独立出现渲染空占位（ListItem 2026-10-31 起升格出组） |
| **相册 APP 组合方式批次（2026-10-31，97 项注册）** | |
| PhotoGrid | 方形照片网格（§4.6 固化件）：photos* 相册投影 id 数组 + columns 2\|3\|4 缺省 3；cell 恒 1:1 Crop + 人脸聚焦 + 2dp 密缝，整网格 12dp 圆角；≤12 张；点击 OpenPhoto；加载中 = 进度指示，解码失败 = 同形错误图标 + 五语无障碍文案（v17） |
| AvatarRow | 人物圆形头像横滑条（§4.6 固化件）：items [{photo*, label?}]；56dp 圆形 Crop + 人脸聚焦 + CAPTION 名字居下，头像间距 md=12（v9 对帧校准）；点击 OpenPhoto |
| CardHeader+actionLabel/action | 分组标题尾部动作位（§4.6）：「标题/副题 + 查看全部 >」相册 APP 日期分组头签名形态；actionLabel 缺省不渲染尾部 |
| **布局可控性批次（2026-10-31 v9，100 项注册）** | |
| CompareRow | 前后对比固化件（§4.7）：左右等宽双图统一帧（显式 aspect > 图真实比例 > 4:3，双侧同帧）+ 等比缩放 Crop + 人脸聚焦 + 图下 CAPTION 标签；photo 投影优先 / src https 兜底；点击 OpenPhoto |
| Timeline | 时间轴固化件（§4.7）：轴线（2dp outlineVariant）+ 节点圆点（8dp primary）+ 内容行（photo 48dp Crop 前件 + 标题 BODY/副题 CAPTION + 右侧时间 CAPTION），末节点无连线 |
| ChartGrid | 双图并排图表网格（§4.7，columns 恒 2）：图表禁横向分栏门禁（R3）的合法出口；子项限图表族；单图时末格留空（渲染空位非色块） |

## 6. 变更记录

- v1（2026-10-25）：初版。落地件 = M4（字阶/间距/色板/Tabs 胶囊/空绑定兜底）+ M4.2（Image 链路三修）+ 本轮（DISPLAY 字阶、BarChart 柱道与圆角柱端、PieChart 环形化、Icon 默认弱色、stat tile 构图食谱入 server prompt）。
- v1.1（2026-10-25）：Image 体验二修——aspect 缺省改为按照片真实比例渲染（MediaStore 元数据；API<29 无 WIDTH/HEIGHT 列走 BitmapFactory 边界解码兜底；宽 sanity 界 [0.3, 3.0]，界外极长全景图轻微裁切；显式传 aspect 仍生效 = 强制造型，clamp [0.5, 2.5]）；Image 可点击看大图（初版经宿主动作 OpenPhoto 打开 PhotoEditor 大图页，2026-10-30 改为 chat 内预览浮层——点图语义是「看」不是「编辑」）。
- v2（2026-10-25）：OpenUI 官方组件库全量补全（21→官方 82 适配 81，注册 89 项，Col 列式 Table 刻意不收）——渲染层四域分文件（OpenUiContentRenderers 24 / OpenUiFormRenderers 12 / OpenUiChartRenderers 6 + 既有三图官方 prop 扩展 / OpenUiCardBlockRenderers 7），dispatch 按集合分派；BarChart 增 labels+series 官方数据面（grouped/stacked）、PieChart 增 pie 实心、LineChart 增 step 阶梯；表单族确立 name→$name 直写约定；§5 速查表同步。
- v3（2026-10-30，spec 已随交付清理，git 历史可查）：align 结构治理——Row/Column/Card 补 `align` prop，词汇/语义/缺省严格对齐官方 thesysdev/openui Stack（CSS align-items：五值 start\|center\|end\|stretch\|baseline，缺省 stretch = 子项铺满交叉轴；baseline 首行基线对齐，列向兜底 start 文档化偏差）；Stack 别名 align 缺省同步修正 start→stretch；主按钮（variant=primary）整行宽；server 工具描述官方语义行文 + stat tile 黄金示例三栏 `align="center"` + lint 软警告（DISPLAY+Row 未居中提示）。
- v4（2026-10-30，spec 已随交付清理，git 历史可查）：图文组合固化——ImageText/ImageTextLarge 补 `photo` prop（相册投影 id，与 src 二选一、photo 优先），图文版式被组件结构性锁死（小图左+标题副题列 / 通栏 16:9 图+粗标题），相册图文不再 Row 裸拼 Image+Text（等宽分栏反模式）；server 工具描述增图文排版食谱段 + 黄金示例 + lint 软警告（Row 内 Image+Text 裸拼提示）；单卡图片上限口径补 photo 键计数。文字环绕图片（float wrap）不支持，食谱声明替代形态。
- v5（2026-10-30，spec 已随交付清理，git 历史可查）：通用布局原语批次——设计方向从业务组合组件转向通用布局原语（用户定调「通用布局组件而不是业务组件」）。新增 Grid（通用 N 列网格，columns 1..4 缺省 2，四宫格 = columns 2）/ Box（通用叠放容器，align 九值 contentAlignment 缺省 topStart = Compose 官方缺省）/ Spacer（通用留白件，size∈xs\|s\|m\|l\|xl → 间距 token，缺省 m）三组件 + Row 增 `weights` prop（CSS flex-grow 语义按比例分栏，左图右文 = `weights=[1,2]` 配 align 上下对齐）；组件总数 89→92。lint 修订：Row 裸拼 Image+Text 仅无 weights 时警告（weights 比例分栏是认可的经典版式写法）；工具描述「通用布局食谱」段 + 黄金示例（四宫格照片墙 + 1:2 左图右文）；ImageText/ImageTextLarge 保留为便捷糖，泛化组合优先通用原语。官方核查：thesysdev/openui 通用布局仅 Stack 一件（无 per-child weight/Grid/Box/Spacer），本批次属本仓刻意扩展，词汇/缺省严格对齐官方/CSS/Compose。
- v6（2026-10-31，spec 已随交付清理，git 历史可查）：经典组合版式批次——原语之上固化经典构图（用户定调「布局丑问题依旧没有解决，应该做一些经典的布局组件」），LLM 一行调用即得正确版式，不再依赖原语拼装纪律。新增 StatRow（经典统计行 = §4.1 stat tile 组件化，items [{value*, label?}] 等分居中，lint 第三条「stat tile 未居中」的根治——警告文案同步引导换 StatRow）/ StatItem（元素形状保底）/ Banner（通栏题图横幅 = §4.2 Hero 组件化，photo 相册投影 + 渐变蒙层白字，aspect 缺省 16:9）；ListItem 实渲染化（经典 ListTile：前件 photo/image/icon 三选一 + 标题副题 + trailing，`List([ListItem...])` 经典列表成形，新增 photo/icon/trailing props 向后兼容）；VisualCardBlock/VisualCardItem +bgPhoto（题图卡相册投影，与 bgImageSrc 二选一、bgPhoto 优先）。组件总数 92→95；server 图片计数口径扩 `bgPhoto` 键 + 对象字段冒号形态（`{bgPhoto: …}` 同 `photo =` 计位图）；工具描述增经典组合版式食谱五则 + 黄金示例 GOLDEN_CLASSIC_PROGRAM。刻意不做 SectionHeader（CardHeader/InlineHeader 已是同义件）。
- v7（2026-10-31，纯渲染层批次，schema/server 零改动）：图片帧比例治理——§4.5 决策链全组件统一（显式 aspect > 图片真实比例 > 组件缺省框），真实比例双源 = 相册元数据（既有）+ 网络图 coil intrinsic（新增，加载后采集、单帧过渡）；Image 网络 src 支路告别恒 4:3、ImageTextLarge/Banner 告别写死 16:9（竖构图题图不再拦腰裁）、ImageBlock 帧随 intrinsic、ImageGallery 改定高变宽经典画廊形态；`frameAspectOf` 兜底比例参数化（组件缺省框随调用方），新增 `intrinsicAspectOf`（NaN/零维防御）；定尺寸缩略图与 VisualCard 背景保持 Crop 不变；OpenUiFrameAspectTest +4 用例钉住 fallback 参数化与 intrinsic 同径语义。
- v8（2026-10-31，无 spec，结论直落本文件 §4.6）：相册 APP 组合方式批次——学习 Google Photos / Apple 照片 / 小米相册签名组合形态固化为组件与构图规则（用户定调「学习主要相册 APP 的 UI 组合方式，实现为布局组件和规则」）。新增 PhotoGrid（相册主视图签名形态：方形 1:1 cell + 人脸聚焦裁切 + 2dp 密缝 + 整网格 12dp 圆角，photos* 数组 ≤12 张，columns 缺省 3）+ AvatarRow（人物区签名形态：56dp 圆形头像横滑条，items [{photo*, label?}]）；CardHeader 扩 `actionLabel`/`action`（「查看全部 >」分组头签名形态）。组件总数 95→97。两组件刻意绕开 §4.5 真实比例链——均匀方形/圆形裁切即设计语义（网格节奏感优先于单图比例保真）。server 图片计数口径扩 photos 数组括号配对扫描（防 `photos[0].id` 嵌套括号截断）；lint 第五条：Grid 内 Image≥2 引导换 PhotoGrid；工具描述 GOLDEN_PHOTO_PROGRAM 黄金示例 + 「相册 APP 构图规则」食谱段；GOLDEN_LAYOUT_PROGRAM 四宫格照片墙同步改 PhotoGrid（Grid 只留图表/混合内容）。

- v8.1（2026-10-31，真机回归修复，无 spec）：「查看全部」点击无效根治——根因 = 黄金示例/食谱只传 actionLabel 不传 action（LLM 照样画瓢）+ 渲染层无动作兜底 + @ToAssistant M1 起仅记日志不路由。三处同修：①@ToAssistant 实路由上行（OpenUiCardHost.onToAssistant → ChatScreen viewModel.sendMessage，以用户消息发进会话）；②渲染层缺省动作兜底（`headerActionsOrDefault`：actionLabel 在场且 action 缺省 → 合成 @ToAssistant("actionLabel：title")，OpenUiHeaderActionTest 钉住）；③server GOLDEN_PHOTO_PROGRAM/食谱/签名段全部改为 actionLabel+action 成对 + lint 第六条（CardHeader 有 actionLabel 缺 action → 引导显式 @ToAssistant）。版本 10069/1.0.69 + server 0.9.7。

- v9（2026-10-31，spec 已随交付清理，git 历史可查）：布局可控性批次——保留 LLM 自由组合，杜绝奇怪组合改走确定性规则层：server 无声矫正 OpenUiLayoutNormalizer（N1 图文 Row 自动补 weights / N2 连续 Spacer 合并+纵向降档 / N3 单子裸容器解包 / N4 stat 数字栏自动居中）+ 结构门禁 OpenUiLayoutValidator（R1 Card 嵌套≤2 与容器链≤4 / R2 通栏签名件一卡一件 / R3 图表禁横向分栏 / R4 Grid 照片墙引导 PhotoGrid / NODE_CAP ≤60）。新增 CompareRow/Timeline/ChartGrid 三件（97→100）与 Ardot OpenUILayouts 版式范式页八帧（§4.7，Light 验证 8/8）；既有组件对帧校准 13 项（Card 16dp/Banner HEADLINE+蒙层/图表标题 CAPTION 弱色等）；lint 三条软警告退役（stat 居中与图文 weights 收编进矫正、Grid 照片墙升硬 R4）。画布新增 chart/*×4、statusColor/successTonal 变量（sync-ignore 台账，代码 SSOT=OpenUiCardTokens）。
- v10（2026-11-01，无 spec）：间距词汇统一批次——此前提示词有三套间距词汇（Row/Column/Card/Grid/List 的 COMPACT\|STANDARD\|COMFORTABLE、Stack.gap 的 none\|xs\|s\|m\|l\|xl\|2xl、Spacer 的 xs\|s\|m\|l\|xl），且各档无 dp 语义与使用规则（对照官方 spec §5.2「描述应说明单位/范围/各枚举何时用」）。统一为官方七档 t-shirt scale（none\|xs\|s\|m\|l\|xl\|2xl → 0/4/8/12/16/24/32dp，8pt 网格）：shared `OpenUiLibrary.spacings` 扩十值（新七档 + legacy 三别名保存量卡合法）、spacingProp 缺省 STANDARD→m（12dp 等价零视觉变化）、Spacer 扩 2xl 全档对称；渲染层三处映射（容器 spacing / Stack.gap / Spacer.size）收编 `OpenUiCardTokens.spacingDpOf` 单一映射（OpenUiSpacingTokensTest 钉住）；server DSL_RULES 签名改统一词汇 + 新增 7.6 间距与节奏规则（档位 dp 语义表 + 默认不写/一卡 ≤2 档/分区 > 组内/Card 自带内边距五条）；OpenUiLayoutNormalizer N2 降档改显式映射表（修 `replace("xl","l")` 把 "2xl" 腐蚀成 "2l" 隐患）+ SPACER_RANK/QUOTED_SIZE 扩 2xl。数值链闭合：prompt 词汇 ↔ shared schema ↔ spacingDpOf ↔ Spacing ↔ design-tokens.json ↔ Ardot 画布变量（六档值全等）。
- v11（2026-11-01，无 spec，feat/openui-action-triad）：动作三通道官方对齐批次——卡内交互去向从「只会 @ToAssistant 发消息」扩展为语义三通道（用户定调「交互之后应该有三种去向：本地操作 / 访问 Api / 访问 agent，且不一定是三选一，也可能是组合」），实现零新语法、全面对齐官方 actions 语义（openui.com/docs/openui-lang/actions）：①本地操作 = 官方 @Set/@Reset/@OpenUrl + 自定义动作 `@Navigate("目的地"[, "参数"])`（官方 custom action 机制：`OpenUiLibrary.customActions` 注册、eval 参数全量求值后以 `{name, args}` 事件抛宿主、渲染层不执行；目的地闭集七值 gallery / gallery_search(搜索词) / organize(可选 "scan" 预选 Tab) / people / memory / task_center / settings——v13（2026-11-27）增第八值 scan_photos，线名→业务路由收口 androidApp `OpenUiActionChannels.kt` `OpenUiNavigateTarget` + `resolveOpenUiNavigate`）；②访问 API = 官方 Mutation 语句 + `@Run(ref)`——`fav = Mutation("favorite_media", { id: photos[0].id })` 后 @Run(fav)，engine `runToolAction` 执行宿主注入 `OpenUiToolResolver`（写工具白名单 `OpenUiWriteTools` M1 = favorite_media/unfavorite_media，chat 会话级口径同 ChatMediaWriteCapability，高风险需授权操作刻意不收），结果 `{status, data, error}` 对象可绑定 UI（`fav.status == "success"` 换文案），失败中断动作链 + 宿主 toast 兜底（`openui_action_failed` 五语）；③访问 Agent = 官方 @ToAssistant(message, context?)（第二参 context 官方 payload 语义，eval 已收、随事件透传宿主）。组合 = 官方 `Action([...])` 整链交宿主顺序执行（@Run 异步 Mutex 串行化，失败即 break，如「收藏并逛相册」= Run+Navigate 一键两通道）。渲染层 onAction 签名 `(OpenUiAction) -> Unit` → `(List<OpenUiAction>) -> Unit` 全量迁移（五渲染文件 + CardHost）。契约链闭合：`OpenUiContract.ENGINE_ACTIONS` 恒官方五动作 ↔ parser 内置名表不变 ↔ `OpenUiLibrary.customActions` 注册表 ↔ eval 透传 ↔ 宿主路由 `openUiActionRouteOf`（RUN/CUSTOM 两新路由）↔ server `RenderOpenUiToolService` 工具描述三通道段（Mutation+@Run 写法、选择经验）+ `QUOTED_ACTION` 词表（Navigate 保留为注册自定义动作名）+ `ALLOWED_CALLS` 补 Mutation/Action 两官方语言级调用；测试 = shared OpenUiEngineTest +7（custom 透传/未注册告警/mutation 成功·失败·工具缺失/query 重取/未知 target）、androidApp OpenUiActionDispatchTest 路由钉住 + OpenUiActionChannelsTest（闭集/白名单/事件解析）、server RenderOpenUiValidatorTest（Navigate 字符串包裹拦截 + Mutation+Run 组合过校验）。server 0.9.15。

- v12（2026-11-02，spec《2026-11-02-engineer-taskcard-openui》）：任务卡 OpenUI 化批次——工程师任务卡信息区升级为 OpenUI 程序描述 + 原生渲染（端侧确定性合成 `EngineerTaskProgram` → `OpenUiSession` 全管线 → 宿主解包根 Card 渲染，WebView/测高缓存路径退役为 `USE_OPENUI_TASKCARD_RENDER` 回滚闸；iOS 双轨仍走 H2 HTML 模板）。词汇四扩一修（100→102 注册项之外的能力扩）：+**Progress** 通用进度条（4dp 轨道）；**Tag +tone** 实心状态 chip 档（primary/error/neutral 实心底，与 variant 正交）；**Icon +container**（tonal 28dp r7 容器块）；**Text +maxLines**（超行省略号截断）；**Row weights 0=hug**（CSS flex-grow:0，值域防御保留负值/NaN→1f）。server ALLOWED_COMPONENTS + DSL_RULES 签名同步（随在途 0.9.15）。首用方 = 任务卡端侧合成（非 turn-native 产物，openui 运行时的第二个消费者）。
- v13（2026-11-27，无 spec，feat/chat-scan-photos-view-all）：「查看全部」全量浏览根治——根因 = 浏览卡「查看全部」动作写 @ToAssistant 绕回模型，而模型侧没有任何全量展示手段（投影 cap 60 + PhotoGrid ≤12 + 无分页组件），只能再出一张 12 张卡形成死循环（用户实证：几百张人像只能看 12 张无法翻页）。修法 = @Navigate 目的地闭集七值→八值 +`scan_photos`（param = scan 句柄 id）：ChatScreen 就地拦截，句柄全量命中集（Room 存完整搜索结果，60 cap 只在投影层）端侧解析 uri 开 chat 内全屏翻页预览（与 OPEN_PHOTO 集合语义同径，300 张可翻完），不跳页不消耗对话回合；句柄失效/为空 → 五语 toast 降级（`chat_scan_photos_unavailable`）。同步面：GOLDEN_PHOTO_PROGRAM 黄金示例与 photo-browse 技能「查看全部」改 `@Navigate("scan_photos", "<handleId>")`、DSL_RULES 目的地闭集段与 @ToAssistant 反例、androidApp `OpenUiActionChannels`(+Test) / `ScanPhotosViewAll` 支撑件（parseScanPhotoIds JVM 可测）/ MainPagerHost 兜底臂；端侧 labeledActionsOrDefault 缺省兜底保留（无 handleId 场景仍发消息）。iOS 未接线（@Navigate 自定义动作按未知降级记日志），PARITY 跟随项。
- v14（2026-11-29，spec《2026-11-29-openui-card-refinement-design》）：卡精致化——模型组合出的统计/概览卡从「文字报告」变成有视觉主体、数字可对账、文字读得清的精致卡，并与整理首页 v3 同源（卡底 `surfaceContainer`、次级文字 `onSurface` × 0.62、统计条 28sp + 细分隔线、左导轨提示块、主色进度/柱）。P1 皮肤期（Android + prompt + 一条矫正规则，零协议变更：组件集仍 104 项、`LANG_VERSION` 仍为 2）：①**卡内上下文** `LocalOpenUiInCard` / `OpenUiInCardScope`（§2.1）——Card 分支与任务卡宿主 `EngineerTaskOpenUiCard` 提供，Modal 弹窗内容显式脱离；卡内 CAPTION 12/16 → 13/17 + 次级色（显式 colorRole 胜出；唯一渲染入口 `OpenUiSecondaryCaptionText`——Text / CardHeader·InlineHeader 副题 / Label / 小号 TextContent / StatRow 标签 / 柱图标题 / 兜底文案全部经它）、卡内 Markdown 16/24 → 15/22（卡外不变）；②Card 容器色 M3 缺省 surfaceContainerHighest → `surfaceContainer`（卡内 surfaceVariant 块与卡同色、边界消失的根因）；③StatRow / StatItem：数字 32sp DISPLAY → 28sp Bold tnum（`statValueStyle`，TextAutoSize 20–28 步长 2）+ 格间 1dp × 36dp `outlineVariant` 细分隔线 + 每格左右 8dp；④Callout / TextCallout 合并为共用左导轨表面 `OpenUiCalloutSurface`（§5 Callout 行）；⑤Progress 轨道 4dp surfaceVariant → 6dp `onSurface` × 0.12；⑥单系列柱图：柱色蓝 → primary（决定 D1）、去柱道、绘图区 72dp、`selected` 失配不再整图压暗、抽稀轴标签同字阶同色并收进图表边界（§3.1）；⑦**FollowupBar 一律卡外**（§4.9）：prompt 后续选项段删「Card 内末尾」口径改教「数据卡同样放卡外」，新增矫正规则 N7（Card 直接子级 FollowupBar 落库前机械上提，`shared/AGENTS.md` §2）；⑧**相册统计卡范式**（§4.8）：版式范式菜单新增「相册统计/概览」+ 黄金示例 `GOLDEN_ALBUM_STATS`，`DATA_CARD_GUIDE` 把 Markdown 导语限定给叙事类卡，页内分区标题改教 `Text("…", "SUBHEAD")`（CardHeader 只留给带尾部动作位的分组标题）；⑨Ardot 正典帧 `pattern-album-stats`（§4.7，原提案帧 `proposal-openui-stats-refined` 正典化、被取代的提案帧已删）；调试画廊「v14 皮肤样例」组五条。§0 原则 5、§1.1 行为色/数据色/语义色/弱色四行、§1.2 卡底层级、§2 字阶表、§5 速查表同步。**范围外**（§4.10）：`ProgressRow`、Callout `actionLabel`/`action` 为 P2（届时 `LANG_VERSION` 2 → 3）；相册照片类卡构图、多系列/Pie/Line、表单族与图片类皮肤不动；iOS 卡内皮肤跟随为 P3。

- v15（2026-11-29，spec 已随 2026-11-30 合 main 沉淀清理，git 历史可查；**iOS 真机皮肤测试待设备连接后补验**——模拟器 x86_64 受 MNN arm64-only 限制无法链接，Swift 全量编译已通过）：Design Token 与双端语义完整性收口。① `openUiCard` 纳入全局 JSON/codegen，字阶/几何/alpha/图表色双端同源，平台 token 文件仅做语义映射；② shared 组件增加 CONTAINER / LEAF / ELEMENT_SHAPE 类别与父槽位，18 个 Item 形组件独立出现双端空占位，StatItem 独立实渲染，DISPLAY 统一入 `OpenUiTextRole`；③ iOS 表单统一 `$name` 并回读，Text 支持 Str/Num/Bool，EditableTable 双端恢复编辑值；④ iOS Html 复用 shared sanitizer、远程媒体 HTTPS fail-closed，SURFACE/PRIMARY/ERROR/Tag tone/趋势色对齐；⑤ Grid/Stack/CardBlock/Carousel/BoldText/Image 真实比例/LineChart null 等布局语义跟随 Android；⑥ iOS 字阶接 Dynamic Type、自定义 Row/Flow 支持 RTL、主要图表补数据摘要与选择控件 selected traits；⑦ 无行为可选 prop 从公开签名清理但存量 unknown-prop 容错不变，`DatePicker.placeholder` 入 schema，CompareRow 支持 photo 或 src 完整双源，`LANG_VERSION` 保持 2，viewState 明确继续只持久化 String。

- v16（2026-11-30，无独立 spec，结论直落本文件；Ardot OpenUILayouts 页 9→13 帧）：**「克制的深色」风格模板跟进**——Ardot 新增两块展板（`style-template-quiet-dark` 令牌与四条硬规则、`style-template-samples` 组件样板）并把全部正典帧按其重做，设计稿里写死的字体属性整体改为具名文本样式绑定。零协议变更（组件集仍 104 项、`LANG_VERSION` 仍 2）：①**字阶七级归一**（§2）——DISPLAY 32/38 → 28/36、HEADLINE 20 Bold → 17 SemiBold/24、SUBHEAD 15/21 → 14/20、BODY 行高 20 → 22、CAPTION 行高 16 → 18、新增 MICRO 11/16（轴标签 / 图例 / StatRow 标签 / Tag / 输入框标签）与 Banner 标题 20 SemiBold/28；v14 的卡内 CAPTION 13/17、卡内 Markdown 15/22 两个中间值按硬规则 03 退役（卡内 CAPTION 只换色不升档、卡内 Markdown = BODY 14/22）；帧内 22 / 13 两处手滑按展板归一（§2 帧内偏差裁决）；②**表面阶梯 + hairline**（§1.2）——`colorScheme` 新增 `surfaceHigh`（dark `#2A2A2E` / light `#EDEDF2`，S3 胶囊与悬浮档），Card 不加描边不用阴影，Divider 0.5dp onSurface × 0.08 → 1dp `outlineVariant`；③**强调色收敛**（§1.3 硬规则 01）——图表色板改主色优先（`chartPrimary` / `chartAmber` / `chartGray` 为正典帧三色，蓝 / 紫 / 青保留给 ≥4 系列），单系列柱图未选中透明度 0.45 → 0.30、绘图区 72 → 84；Tabs 选中态由 primary 胶囊改 S3 表面提亮；Tag `tone` 实心 chip 改 soft 底（× 0.12）；CardHeader 尾部动作改 primary Caption 12 + chevron；④**组件对帧**（§5）——Progress 6dp → 4dp / 圆角 2 / S3 轨道；Callout 内边距 14/12、内部 gap 6、导轨随表面左圆角、标题 SUBHEAD 14、正文 Caption 12；图表标题卡内 SUBHEAD 14（ChartGrid 内 MICRO 11）、轴标签 / 图例 / StatRow 标签 MICRO 11；Button 次级 = S2 + hairline、控件圆角 8；ListItem / FollowupBar / 输入框 S2 + hairline；⑤**帧内 P2 构件**（§4.10）：`pattern-album-groups` 的马赛克照片网格与人物胶囊、Callout 动作行不随 v16（语言面扩容）。

- v17（2026-12-11，无独立 spec，结论直落本文件）：**人物组合/合影卡范式 + PhotoGrid 状态占位**。合影卡使用现有 `Card + Row/Text + PhotoGrid` 组合，不新增业务组件、不改协议版本：标题行 `weights = [1, 0]` 左侧 HEADLINE 标题 / 右侧 CAPTION 张数，下接时间范围 CAPTION 与三列方形网格；提示资产新增 `GOLDEN_GROUP_PHOTO_PROGRAM`，经协议校验、布局门禁和 shared 引擎完整求值。PhotoGrid 加载中显示进度指示，URI 解码失败显示同形错误图标（Material `ImageNotSupported` / SF `photo.slash`，`IconSize.lg` 24）与五语无障碍文案；Android / iOS / spec 同步，保持格子恒 1:1，不引入 HTML 破图样式。
