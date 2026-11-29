# OpenUI 卡精致化（Card Design Language v14）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把模型用 OpenUI 组合出来的统计/概览类卡，从「文字报告」变成有视觉主体、数字可对账、文字读得清的精致卡片；Android 与 iOS 同一套卡内视觉语言，并与整理首页 v3 同源。

**Architecture:** 渲染层只动皮肤不动协议（P1：Android 皮肤 + prompt + 一条有唯一正确解的矫正规则 N7）；语言面扩容放 P2（新增 `ProgressRow`、`Callout` 动作属性，`LANG_VERSION` 2→3）；iOS 在 P1 定稿后跟随（P3）。每期代码、prompt、设计语言文档同一批次交付。

**Tech Stack:** Kotlin + Jetpack Compose（Android）、SwiftUI（iOS）、Kotlin Multiplatform commonMain（语言/prompt/校验/矫正）、Ktor（server）、JUnit4 / XCTest、Ardot（设计稿 SSOT）。

**设计 SSOT:** `docs/superpowers/specs/2026-11-29-openui-card-refinement-design.md`（§4 逐组件皮肤表是验收清单）。

---

## 背景知识（执行者零上下文必读）

**工作区**：git worktree `/Users/guoshuai/AndroidStudioProjects/polang/.worktrees/openui-card-refinement`，分支 `feat/openui-card-refinement`（叠在 `fix/openui-bare-quote-truncation` 之上，后者含裸引号矫正 N6——N7 在它后面加）。绝不去主工作区 `/Users/guoshuai/AndroidStudioProjects/polang`（别的会话在用）；禁用裸 `git stash`；提交只 `git add <明确路径>`。

**OpenUI 是什么**：LLM 按系统提示里的 DSL（`OpenUiPromptAssets.DSL_RULES`）输出一段 `root = ...` 程序，端侧原生渲染。程序先过 server 终端守卫 `ensureValidProgram`（normalize → `RenderOpenUiValidator` → `OpenUiLayoutValidator`），再下发 Android / iOS 渲染。组件登记在 `OpenUiLibrary`（现 104 件）。

**现状事实（行号含裸引号修复，动手前以实际文件为准）**

- 分发：`androidApp/src/main/java/com/mamba/picme/features/chat/openui/OpenUiNodeRenderer.kt:169-509` 的 `when (node.type)`；内容类组件名集合 `OpenUiContentRenderers.kt:90-106`（`OpenUiDispatchCoverageTest` 强制每个登记组件都在某个分发集合里）。
- 渲染器**不知道自己在不在 Card 里**（无 CompositionLocal、无父级参数）——卡内字阶要新引入一个上下文标记。
- Card：`Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))` 没传 `colors`，落到 M3 默认 `surfaceContainerHighest`（Dark #2C2C2C）。
- CAPTION：`labelSmall.copy(12.sp, 行高 16)`，默认色 `onSurfaceVariant`（Dark #7F7F7F，卡底上只有 3.49:1）。
- Markdown：`AgentMarkdown` 16sp / 行高 24，卡内卡外一样。
- StatRow / StatItem：数字 `displayStyle`（32sp Bold tnum）+ `TextAutoSize.StepBased(14..32, step 2)`，标签 CAPTION + 写死 `onSurfaceVariant`，格间无分隔、无内边距。
- Callout：语义色淡底（`toneColor × 0.12`）色块，图标 18dp + 标题（语义色 Bold）+ 正文缩进在图标右侧。`TextCallout` 是另一个独立组件（`OpenUiContentRenderers.kt:715-752`，variant ∈ neutral/info/success/warning/danger），各画各的。
- Progress：4dp 轨道 `surfaceVariant` + `primary` 填充。
- 单系列柱图（`buckets` 非空）：柱色 `chartSingleSeries`（蓝 #64B5F6），每柱背后一条满高柱道（`onSurface × 0.06`），轨道高 120dp，柱高 = (120 − 20) × 占比；选中柱 `primary`，未选中柱 alpha 0.45。
- prompt：`DSL_RULES` 第 510 行明文要求数据卡把 `FollowupBar` 放 `Card` 内末尾；`OpenUiTurnNativeContract.DATA_CARD_GUIDE`（`OpenUiTurnNativeContract.kt:85-91`）要求 Card 首子级先放一段 Markdown 导语。
- 文档 `docs/08-UI-SPECS/OPENUI_CARD_DESIGN_LANGUAGE.md` 头部还写着「生效中（v10）」，变更日志到 v13。

**坑（务必遵守）**

1. `androidApp/src/main/java/com/mamba/picme/core/designsystem/{DesignTokens,Spacing,AppShapes,Color}.kt` 是**生成文件**（来自 `design-tokens.json`），不许手改；新 token 一律放 `OpenUiCardTokens.kt`。iOS 的 `iosApp/PoLang/DesignSystem/DesignTokens.swift` 同理（已有 `surfaceContainer` 可直接用）。
2. `DSL_RULES` 与 `DATA_CARD_GUIDE` 被测试按子串钉住：`server/src/test/.../OpenUiTurnNativeTest.kt:58-62` 钉 `"Markdown 自然导语"`，`:78-79` 钉 `"root 升级为 Column([Markdown(正文), FollowupBar([...])])"` 与 `"后续选项段补 FollowupBar 选项条"`。改文案时这三个子串必须保留。
3. prompt / 校验 / 矫正规则一改就是**双交付**（`server/AGENTS.md:303`）：要 App 发版 + server 部署一起。部署是用户的事，计划里只准备不执行。
4. `LANG_VERSION`（`OpenUiContract.kt:38`）只在组件集扩容时 +1；bump 后旧端收到含新组件的卡会显示「已推出新版内容格式」提示行 + 未知组件占位块（可见降级，不崩溃）。所以 P2 排在 P1 之后、与发版窗口对齐。
5. `:androidApp:ktlintCheck` 只查 Gradle 脚本，对 Kotlin 源码无效；真正的静态门是 `:androidApp:detekt`。**main 上 detekt 基线已过期（存量 67 条未匹配）**，本批只要求「不新增」：动手前后各跑一次对比条数。硬规则：无 `com.mamba.picme.*` 全限定名、无通配 import、lambda 参数显式命名（禁隐式 `it`）、单行 ≤160、`MagicNumber` 只豁免 const / 属性声明与 `.dp/.sp` 接收者。
6. `:shared/commonMain` 纯净性（ADR-013）：不得出现平台 import、`@Composable`、`actual`。
7. 渲染器不得新增写死文案（[I18N]）；本批所有文案都由模型给，不需要新增 strings。
8. Android 的 OpenUI 单测都是纯 JUnit4（无 Robolectric runner、无 compose rule）：只测纯函数 / token 值 / 分发覆盖，皮肤靠真机截图对 Ardot 帧验收。

**验证命令**（输出一律重定向到 `/tmp/openui-v14-*.log`，不要管道接 grep/head——会吞掉退出码）

```bash
./gradlew :shared:jvmTest > /tmp/openui-v14-shared.log 2>&1; echo "exit=$?"
./gradlew :server:test > /tmp/openui-v14-server.log 2>&1; echo "exit=$?"
./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.features.chat.openui.*" > /tmp/openui-v14-app.log 2>&1; echo "exit=$?"
./gradlew :androidApp:compileDebugKotlin > /tmp/openui-v14-compile.log 2>&1; echo "exit=$?"
./gradlew :androidApp:detekt > /tmp/openui-v14-detekt.log 2>&1; echo "exit=$?"   # 看 "Analysis failed with N weighted issues" 的 N
python3 scripts/check_doc_sync.py > /tmp/openui-v14-docsync.log 2>&1; echo "exit=$?"
```

---

## 文件结构

| 文件 | 职责 | 动作 |
|------|------|------|
| `androidApp/.../chat/openui/OpenUiCardTokens.kt` | OpenUI 卡内 token、字阶、颜色解析（含可测的纯函数） | 改 |
| `androidApp/.../chat/openui/OpenUiNodeRenderer.kt` | 分发 + Card / Text / Markdown / Callout / BarChart | 改 |
| `androidApp/.../chat/openui/OpenUiContentRenderers.kt` | 内容类组件（StatRow / Progress / FollowupBar / TextCallout …） | 改 |
| `androidApp/.../chat/openui/OpenUiBarChartGeometry.kt` | 柱图几何纯函数 | 改 |
| `androidApp/.../debug/openui/OpenUiComponentGallery.kt` | 调试画廊样例（真机验收入口） | 改 |
| `androidApp/src/test/.../chat/openui/OpenUiCardTokensTest.kt` 等 | 新增纯函数 / token 单测 | 建 |
| `shared/.../openui/OpenUiCardTokens` 无；`OpenUiPromptAssets.kt` / `OpenUiTurnNativeContract.kt` | prompt 文案、黄金示例 | 改 |
| `shared/.../openui/OpenUiLayoutNormalizer.kt` | 矫正规则（加 N7） | 改 |
| `shared/.../openui/OpenUiLibrary.kt` / `OpenUiContract.kt` / `RenderOpenUiValidator.kt` | 组件登记、语言版本、lint | 改（P2） |
| `server/src/test/...` 与 `server/src/main/.../admin/OpenUiHtmlRenderer.kt` | 服务端测试、后台预览 | 改 |
| `iosApp/PoLang/Features/Chat/OpenUI/*.swift`、`OpenUiTokens.swift` | iOS 渲染 | 改（P2/P3） |
| `docs/08-UI-SPECS/OPENUI_CARD_DESIGN_LANGUAGE.md`、`docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`、`shared/AGENTS.md`、`server/AGENTS.md` | 文档 | 改 |

> 本计划给出逐项改动规格、精确取值与验收，不贴完整代码：实现者在现有代码上按规格改，评审对照 spec §4 表逐格核。

---

## P1 皮肤（无协议变更）

### Task 1: 卡内上下文与 token（Android）

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/openui/OpenUiCardTokens.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/openui/OpenUiNodeRenderer.kt`（Card 分支 179-201）
- Create: `androidApp/src/test/java/com/mamba/picme/features/chat/openui/OpenUiCardTokensTest.kt`

- [ ] **Step 1: 写失败测试**（纯 JUnit4，测 `OpenUiCardTokens` 的纯函数）

  断言以下新增成员的值：`secondaryTextAlpha == 0.62f`；`calloutBodyAlpha == 0.8f`；`progressTrackAlpha == 0.12f`；`statValueStyle.fontSize == 28.sp` 且 `lineHeight == 34.sp`、`fontFeatureSettings == "tnum"`；`inCardCaptionStyle.fontSize == 13.sp`、`lineHeight == 17.sp`；`statAutoSizeMin == 20.sp`、`statAutoSizeStep == 2.sp`；`statDividerHeight == 36.dp`、`statCellPadding == 8.dp`、`statDividerThickness == 1.dp`；`calloutRailWidth == 3.dp`；`progressHeight == 6.dp`；`barPlotHeight == 72.dp`。另测纯函数 `captionStyle(inCard: Boolean)`（false → 现有 CAPTION 12/16，true → 13/17）与 `markdownTypography(inCard: Boolean)`（false → 16/24，true → 15/22）。

- [ ] **Step 2: 跑测试确认失败**

  Run: `./gradlew :androidApp:testDebugUnitTest --tests "com.mamba.picme.features.chat.openui.OpenUiCardTokensTest" > /tmp/openui-v14-app.log 2>&1; echo "exit=$?"` — Expected: `exit=1`，`Unresolved reference`。

- [ ] **Step 3: 实现**

  在 `OpenUiCardTokens.kt` 新增：`val LocalOpenUiInCard = staticCompositionLocalOf { false }`（KDoc：由 Card 分支 provide，卡内组件据此切字阶与颜色）；`@Composable fun secondaryText(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = secondaryTextAlpha)`；`statValueStyle`（= 现 `displayStyle` 的字重/字距，28sp / 行高 34 / tnum）；`inCardCaptionStyle`（`labelSmall.copy(fontSize = 13.sp, lineHeight = 17.sp)`）；`fun captionStyle(inCard: Boolean)`、`fun markdownTypography(inCard: Boolean)`（返回 `TextStyle` 或字号/行高对，类型自定但保持可测）；以及 Step 1 列出的常量（`.dp/.sp` 顶层 `val`）。`displayStyle`（32sp）保持不动——独立的 `Text("…", "DISPLAY")` 不在本批变更面。

  在 `OpenUiNodeRenderer.kt` Card 分支里，把 Card 内容包进 `CompositionLocalProvider(LocalOpenUiInCard provides true) { … }`（Card 自身在外，子级在内）。

- [ ] **Step 4: 跑测试确认通过 + 编译**

  Run: 上面的 app 测试命令（全包）+ `:androidApp:compileDebugKotlin` — Expected: 两个 `exit=0`。

- [ ] **Step 5: 提交**

  `git add` 三个文件；`feat(openui): 卡内上下文标记与 v14 token`

### Task 2: Card 容器色 + 卡内 CAPTION / Markdown 字阶（Android）

**Files:**
- Modify: `OpenUiNodeRenderer.kt`（Card 179-201、Text 374-416、`OpenUiMarkdown` 1879-1901）
- Modify: `OpenUiContentRenderers.kt`（`OpenUiContentMarkdownRenderer` 606-621、`OpenUiContentHeader` 627-681）

- [ ] **Step 1: 改 Card 容器色** — `Card(..., colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer))`；圆角 16、内边距 16 不变。
- [ ] **Step 2: 改 Text 的 CAPTION** — 在 `LocalOpenUiInCard.current == true && role == CAPTION && colorRole == null` 时：字阶用 `OpenUiCardTokens.captionStyle(inCard = true)`，颜色用 `OpenUiCardTokens.secondaryText()`；卡外行为不变。`OpenUiContentHeader` 的 subtitle（CAPTION + `onSurfaceVariant` 写死）同样改走「卡内 → 次级色」。
- [ ] **Step 3: 改 Markdown** — `OpenUiMarkdown` 与 `OpenUiContentMarkdownRenderer`：`LocalOpenUiInCard.current` 为 true 时 `fontSize = 15.sp, lineHeight = 22.sp`，否则维持 16 / 24。
- [ ] **Step 4: 编译 + 回归** — `:androidApp:compileDebugKotlin`、OpenUI 包单测 `exit=0`。
- [ ] **Step 5: 提交** — `feat(openui): Card 底色对齐 surfaceContainer，卡内 CAPTION 13sp 次级色、正文 15sp`

### Task 3: StatRow / StatItem 单元皮肤（Android）

**Files:** `OpenUiContentRenderers.kt`（`OpenUiContentStatRow` 1665-1680、`OpenUiContentStatCell` 1631-1661）
- [ ] 数字：`OpenUiCardTokens.statValueStyle`（28sp Bold tnum），`TextAutoSize.StepBased(minFontSize = statAutoSizeMin, maxFontSize = statValueStyle.fontSize, stepSize = statAutoSizeStep)`，仍 `maxLines = 1`。
- [ ] 标签：`captionStyle(inCard = true)` + `secondaryText()`（去掉写死的 `onSurfaceVariant`）。
- [ ] StatRow 格间：每格 `Modifier.weight(1f).padding(horizontal = statCellPadding)`，格与格之间画 `Box(Modifier.width(statDividerThickness).height(statDividerHeight).background(MaterialTheme.colorScheme.outlineVariant))`，垂直居中；整体上下留 2dp。`StatItem` 单独出现时用同一单元、不画分隔线。
- [ ] 编译 + 单测；提交 `feat(openui): StatRow 28sp + 细分隔线 + 次级色标签`

### Task 4: Callout / TextCallout 左导轨（Android）

**Files:** `OpenUiNodeRenderer.kt`（`OpenUiCallout` 1819-1872）、`OpenUiContentRenderers.kt`（`OpenUiContentTextCallout` 715-752）
- [ ] 抽一个共用表面 `OpenUiCalloutSurface(toneColor, icon: ImageVector?, title: String?, text: String?, actionLabel: String?, onAction: (() -> Unit)?, modifier)`：底 `surfaceVariant`、圆角 12、`clipsContent`；左缘 `calloutRailWidth`(3dp) 语义色竖条通高；内容列内边距 12（左侧 12，紧贴导轨）；标题行 = 18dp 语义色图标 + 14sp SemiBold `onSurface`（图标与标题间距 6dp）；正文 14sp `onSurface.copy(alpha = calloutBodyAlpha)` 通栏。无标题时：图标与正文同行、顶对齐（间距 8dp）。`actionLabel != null` 时在正文下多一行右对齐 13sp SemiBold `primary` 文字按钮（P1 先留参数、恒传 null，P2 接 action）。
- [ ] `OpenUiCallout` 改用它（tone → 颜色、图标映射保持现状；`NEUTRAL` 的语义色改用 `secondaryText()`）；`OpenUiContentTextCallout` 也改用它（`variant` neutral/info/success/warning/danger 映射到同一组语义色与图标），两个组件外观统一。
- [ ] 编译 + 单测；提交 `feat(openui): Callout 左导轨皮肤，TextCallout 同源`

### Task 5: Progress（Android）

**Files:** `OpenUiContentRenderers.kt`（`OpenUiContentProgress` 901-919）
- [ ] 高 `progressHeight`(6dp)、圆角 3、轨道 `onSurface.copy(alpha = progressTrackAlpha)`、填充 `primary`、取值仍 `coerceIn(0.0, 100.0)`。
- [ ] 编译；提交 `feat(openui): Progress 轨道 6dp onSurface×0.12`

### Task 6: 单系列柱图（Android）

**Files:** `OpenUiNodeRenderer.kt`（`OpenUiBarChart` 1205-1336）、`OpenUiBarChartGeometry.kt`、`OpenUiCardTokens.kt`
- [ ] 先读清 `OpenUiBarChart` 的几何与标签逻辑再动手。改动：删掉每柱背后的满高柱道；柱色改 `colorScheme.primary`（无选中态时全部实色；有选中态时选中柱实色、未选中柱 `primary.copy(alpha = A2uiCardTokens.barUnselectedAlpha)`）；柱顶圆角 `barCornerRadius`(4dp)；柱最大高度 `barPlotHeight`(72dp，原 100dp)，柱顶数值标签带（`barLabelHeight` 20dp）不变；标题与轴标签颜色改 `secondaryText()`，轴标签字号仍 12sp；抽稀规则、滚动模式、点击 `@Set` 行为一律不变。多系列（`OpenUiSeriesBarChart`）、Pie、Line 不动。
- [ ] 几何纯函数若改动（柱高公式）须先改 `OpenUiBarChartGeometry` 的现有单测再改实现。
- [ ] 编译 + 单测；提交 `feat(openui): 单系列柱图主色去柱道`

### Task 7: 调试画廊样例 + 真机截图（Android）

**Files:** `androidApp/src/main/java/com/mamba/picme/features/debug/openui/OpenUiComponentGallery.kt`（`OpenUiComponentDemo(name, program)` 列表 60-410）
- [ ] 在画廊里补五个样例，名字固定（真机验收脚本按名字找）：`v14 统计条`（3 格与 4 格各一行 StatRow）、`v14 Callout 三态`（INFO / WARNING / NEUTRAL 各一个）、`v14 Progress`（0 / 66 / 100）、`v14 柱图`（单系列 8 桶 + 14 桶两种）、`v14 相册统计卡`（程序 = `OpenUiPromptAssets.GOLDEN_ALBUM_STATS`，从 shared 引用，别抄一份）。
- [ ] 编译；提交 `feat(openui): 调试画廊补 v14 皮肤样例`
- [ ] **真机验收（控制器执行）**：`./gradlew :androidApp:assembleDebug` → `adb install -r`（**绝不卸载重装**）→ 打开 OpenUI 调试画廊逐个截屏（Dark / Light 各一轮），与 Ardot `pattern-album-stats`、`comp-statrow`、`comp-callout`、`comp-progressrow` 帧逐项比对；卡内次级文字对卡底取色，Dark / Light 对比度都 ≥ 4.5:1。偏差开修复任务，不在这里顺手改。

### Task 8: prompt——统计卡范式、追问条卡外、黄金示例（shared + server）

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/openui/OpenUiPromptAssets.kt`（`DSL_RULES` 168-517：范式菜单 457-471、第 510 行；新增 `GOLDEN_ALBUM_STATS`）
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/openui/OpenUiTurnNativeContract.kt`（`DATA_CARD_GUIDE` 85-91）
- Test: `server/src/test/kotlin/com/mamba/picme/server/agent/OpenUiPromptAssetsTest.kt`、`OpenUiTurnNativeTest.kt`

- [ ] **Step 1: 写失败测试**（server，JUnit4，照 `OpenUiPromptAssetsTest` 现有写法）：
  - `DSL_RULES` 含 `"相册统计/概览"` 范式条目与 `"Column([Card([...]), FollowupBar([...])])"`，且**不再含** `"Card 内末尾"`；
  - `DATA_CARD_GUIDE` 含 `"统计/概览类卡"`，仍含被钉住的两个子串（见「坑 2」）；
  - `GOLDEN_ALBUM_STATS` 过 `RenderOpenUiValidator` + `OpenUiLayoutValidator`，且 `OpenUiLayoutNormalizer.normalize(GOLDEN_ALBUM_STATS) == GOLDEN_ALBUM_STATS`。
- [ ] **Step 2: 确认失败** — `./gradlew :server:test --tests "*OpenUiPromptAssetsTest" --tests "*OpenUiTurnNativeTest"`，`exit=1`。
- [ ] **Step 3: 实现**
  - 新增 `const val GOLDEN_ALBUM_STATS`（P1 版只用现有组件）：`root = Column([Card([Row([Text("相册盘点", "HEADLINE"), Text("共 12.7 GB", "CAPTION")], weights = [1, 0]), StatRow([{value: "7,888", label: "照片"}, {value: "260", label: "视频"}, {value: "564", label: "人物"}]), CardHeader("索引就绪度"), Row([Text("内容标签", "BODY"), Text("5,171 / 7,888", "CAPTION")], weights = [1, 0]), Progress(66), Row([Text("人脸索引", "BODY"), Text("1,137 / 7,888", "CAPTION")], weights = [1, 0]), Progress(14), Callout("还有 2,717 张没打标签——跑一次内容标签扫描后，搜索和分类会更准。", "索引未完成", "WARNING"), BarChart("按月新增", buckets = [{label: "1月", value: 120}, … 共 6 桶])]), FollowupBar([Button("去扫描", @Navigate("organize", "scan"))])])`。动手前对照 `DSL_RULES` 规则 3 的签名与现有 GOLDEN_* 的写法把语法写对（`Row` 的 `weights`、`BarChart` 的 `buckets` 形状、`@Navigate` 参数），以测试通过为准。
  - `DSL_RULES` 第 510 行「数据卡则在收尾 Markdown 讲解之后、Card 内末尾追加同一个 FollowupBar；」改为「数据卡同样放卡外：root = Column([Card([...]), FollowupBar([...])])，FollowupBar 不进 Card；」。
  - 范式菜单加一条（放在「统计报告」之后）：`- 相册统计/概览（统计我的相册、相册盘点、空间去哪了、索引就绪度）→ 标题行（HEADLINE + 右侧 CAPTION）+ StatRow 关键数字 + Callout 结论/下一步 +（有月度/年度分布时）单系列柱图；数字只在组件里出现、同一组数字只说一遍（总量 = 明细之和），卡内正文至多一句；FollowupBar 放卡外。黄金示例：` + `GOLDEN_ALBUM_STATS`。
  - `DATA_CARD_GUIDE`：把「Card 首子级先放一段 Markdown 自然导语」限定为叙事类卡，并加「统计/概览类卡首子级直接用标题行或 StatRow，导语可省」；结尾的「后续选项段补 FollowupBar 选项条」保留并注明放 Card 外。保留被钉住的子串。
- [ ] **Step 4: 全量回归** — `:shared:jvmTest`、`:server:test` 均 `exit=0`。
- [ ] **Step 5: 提交** — `feat(openui): prompt 增相册统计卡范式，追问条改卡外`

### Task 9: 矫正规则 N7——FollowupBar 上提出 Card（shared + server）

**Files:**
- Modify: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/openui/OpenUiLayoutNormalizer.kt`（KDoc 规则表、`normalizeInternal` 74-81、新规则函数；沿用 `DISABLED_RULES` 开关写法）
- Test: `server/src/test/kotlin/com/mamba/picme/server/agent/OpenUiLayoutNormalizerTest.kt`（照 `n6 …` 的命名与写法）

- [ ] **Step 1: 写失败测试**
  - `n7 lifts followup bar out of a card root`：`root = Card([Text("结论", "BODY"), FollowupBar([Button("看看", @ToAssistant("看看相册"))])])` → `root = Column([Card([Text("结论", "BODY")]), FollowupBar([Button("看看", @ToAssistant("看看相册"))])])`；
  - `n7 moves followup bar after its card inside a column root`：`root = Column([Card([StatRow([...]), FollowupBar([...])]), Text("尾注", "CAPTION")])` → FollowupBar 紧跟在该 Card 之后；
  - `n7 leaves followup bars outside cards unchanged`；
  - 多个 Card 各带一个 FollowupBar 时逐个上提、顺序不变；Card 里其余子级顺序与原文逐字保留；空参数、垃圾输入不抛异常且原样返回；`normalize` 幂等。
- [ ] **Step 2: 确认失败** — `./gradlew :server:test --tests "*OpenUiLayoutNormalizerTest"`，`exit=1`。
- [ ] **Step 3: 实现** — 规则在根语句层做（现有 `renderNode` 只重写节点参数内部，上提要改写 `root = …` 整句）：用 `OpenUiCallTree` 找到 Card 的直接子级 `FollowupBar`，按源文本 span 切出它的原文，从 Card 参数里删掉（连同前一个逗号与空白），再按「根已是 Column → 插到该 Card 之后；否则 → 包一层 `Column([...])`」拼回去。只重写受影响的语句，其余逐字保留；任何异常回落原文（沿用 `runCatching`）。KDoc 规则表补 N7；`DISABLED_RULES` 支持 `"N7"`。
- [ ] **Step 4: 全量回归** — `:shared:jvmTest`、`:server:test` 均 `exit=0`（现有 `golden programs pass through unchanged` 必须仍绿）。
- [ ] **Step 5: 提交** — `feat(openui): 矫正规则 N7——FollowupBar 上提出 Card`

### Task 10: 设计语言文档升 v14（docs）

**Files:**
- Modify: `docs/08-UI-SPECS/OPENUI_CARD_DESIGN_LANGUAGE.md`（头部版本行 :3；§1 颜色表 :21/:22/:24/:26；§3 字阶 :40/:44；§4 各组件 :52/:54/:79/:162/:168/:175/:183/:187/:188/:207；§5 表；§6 变更日志）
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`（data_genui_program 节：Callout 描述 :1040、FollowupBar 位置说明）
- Modify: `shared/AGENTS.md`（N7 一条，挨着 N6）

- [ ] 按代码落定的值逐条改：头部改「生效中（v14，2026-11-29）」；行为色 / 数据色两行补「单系列柱图用 primary（决定 D1，理由：与整理首页同源、选中态靠未选中柱压暗区分）」；弱色行补「卡内次级文字 = onSurface × 0.62（`OpenUiCardTokens.secondaryText`），不再用 onSurfaceVariant」；§3 补「卡内 CAPTION 13sp / 行高 17；StatRow 数字 28sp；卡内 Markdown 15sp / 行高 22」；§4 写入 Task 2–6 的皮肤；新增 FollowupBar 位置一节（一律卡外，N7 矫正）；新增「相册统计卡」范式（指向 `GOLDEN_ALBUM_STATS`）；变更日志加 v14。
- [ ] `python3 scripts/check_doc_sync.py` 与 `./gradlew :server:test` 均 `exit=0`；提交 `docs(openui): 卡内设计语言升 v14`

---

## P2 语言面（ProgressRow + Callout 动作，LANG_VERSION 2→3）

> **修订（P1 评审修复之后，以本段为准）**：卡内说明文字的唯一渲染入口是 `@Composable internal fun OpenUiSecondaryCaptionText(text, modifier, colorRole = null, maxLines, overflow)`（位于 `OpenUiCardTokens.kt`）；字阶的唯一来源是纯函数 `OpenUiCardTokens.captionTextStyle(base, inCard)` 与 `@Composable val inCardCaptionTextStyle`。Task 1–3 文中提到的 `captionStyle(inCard)` / `outOfCardCaptionStyle` 已删除。新组件一律用 `OpenUiSecondaryCaptionText`，不要再手写「字阶 + 颜色」二选一。卡内标记由 `OpenUiInCardScope { … }` 显式提供（Card 分支、`EngineerTaskOpenUiCard` 的两处宿主都用它）；`Callout` 的动作行在 `onAction == null` 时不渲染——P2 接动作时必须同时给 `actionLabel` 与 `onAction`。

> 进入 P2 前确认：P1 已真机验收；发版窗口与 server 部署可对齐（见「坑 3 / 4」）。

### Task 11: 登记 ProgressRow、Callout 动作属性、LANG_VERSION 3（shared）

**Files:** `shared/.../openui/OpenUiLibrary.kt`（Progress 367-372 旁、Callout 510-522）、`OpenUiContract.kt:38`
**Test:** `shared/src/commonTest/.../openui/OpenUiLibraryFollowupBarTest.kt:41-42`、`OpenUiLibraryM2Test.kt:57-98,137`、`server/src/test/.../RenderOpenUiValidatorTest.kt:404-410`

- [ ] 先改测试：三处计数 104 → 105，`OpenUiLibraryM2Test` 的期望名集合加 `"ProgressRow"`；新增断言 `OpenUiLibrary.components["ProgressRow"].props` 的名字/类型/必填 = `label STRING*`、`value STRING*`、`percent NUMBER*`；`Callout` 的 props 在 `tone` 之后多出 `actionLabel STRING`（可选）与 `action ACTION`（可选）。跑 `:shared:jvmTest` 确认失败。
- [ ] 实现：`OpenUiComponent("ProgressRow", listOf(OpenUiProp("label", STRING, required = true), OpenUiProp("value", STRING, required = true), OpenUiProp("percent", NUMBER, required = true)))`；Callout 追加两个可选 prop；`LANG_VERSION = 3` 并在其上方历史注释里补一行（日期 + 原因「组件集 104→105（ProgressRow）+ Callout 动作属性」）。
- [ ] `:shared:jvmTest`、`:server:test` 全绿；提交 `feat(openui): 登记 ProgressRow 与 Callout 动作，LANG_VERSION 2→3`

### Task 12: Android 渲染 ProgressRow 与 Callout 动作

**Files:** `OpenUiContentRenderers.kt`（`openUiContentComponentNames` 90-106、Progress 分发 156 旁、新 composable）、`OpenUiNodeRenderer.kt`（`OpenUiCallout`）
- [ ] **先写测试**：`OpenUiDispatchCoverageTest` 不用改也会变红（新组件没进任何分发集合）——以此作 RED。
- [ ] `ProgressRow`：上行 `Row(fillMaxWidth)` = `Text(label, textStyle(BODY))`（14sp `onSurface`）+ 右侧数值走共用的 `OpenUiSecondaryCaptionText(text = value, maxLines = 1, overflow = TextOverflow.Ellipsis)`（卡内 13sp/17sp 次级色、保留 labelSmall 的字重与字距；卡外自动回退——**不要**直接用 `inCardCaptionStyle` 或已删除的 `captionStyle(inCard)` 拼样式，会丢字重）；间距 8dp；下行复用 Task 5 的进度条；上下间距 6dp。
- [ ] `OpenUiCallout`：读 `actionLabel` / `action`，走现有 `labeledActionsOrDefault`（缺 action 时合成 `@ToAssistant(actionLabel)`，与 CardHeader / ListBlock 同口径），把动作接到 `OpenUiCalloutSurface` 的 `actionLabel` / `onAction`。给 `OpenUiLabeledActionTest` 补一条 Callout 兜底用例。
- [ ] 编译 + 单测；提交 `feat(openui): Android 渲染 ProgressRow 与 Callout 动作`

### Task 13: prompt 签名、lint、黄金示例升级（shared + server）

**Files:** `OpenUiPromptAssets.kt`（规则 3 签名清单 :231、:250-251；`GOLDEN_ALBUM_STATS`）、`RenderOpenUiValidator.kt`（:404-422 一组 lint）
- [ ] 先写测试再改：`Callout(text*, title?, tone?, actionLabel?, action?)`；`ProgressRow(label*, value*, percent*)` 进签名清单（`OpenUiTurnNativeTest` :89-98 会强制它在 DSL_RULES 里出现）；`GOLDEN_ALBUM_STATS` 升级为 spec §6 的完整版（两条 `ProgressRow`、Callout 带 `actionLabel = "去扫描", action = @Navigate("organize", "scan")`）；范式条目里的「比例类事实用 ProgressRow，不写成句子」「需要下一步动作用 Callout 的 actionLabel/action 或卡内唯一主 Button」补进去。
- [ ] lint：`Callout` 有 `actionLabel` 缺 `action` → 与 CardHeader 同款软警告（照 :404-410 的写法）。
- [ ] `:shared:jvmTest`、`:server:test` 全绿；提交 `feat(openui): prompt 签名与黄金示例升级到 v14`

### Task 14: server 后台预览渲染（server）

**Files:** `server/src/main/kotlin/com/mamba/picme/server/admin/OpenUiHtmlRenderer.kt`（switch :52-112）、对应测试
- [ ] `"ProgressRow"` 渲染成「标签 + 数值 + 进度条」的 HTML（不再落占位块）；`Callout` 渲染 `actionLabel` 文本。先补测试再改。`:server:test` 全绿；提交 `feat(server): OpenUI 预览支持 ProgressRow 与 Callout 动作`

### Task 15: iOS 渲染 ProgressRow 与 Callout 动作

**Files:** `iosApp/PoLang/Features/Chat/OpenUI/OpenUiNodeRenderer.swift`（:34 旁）、`OpenUiMiscComponents.swift`、Callout 737-759
- [ ] `case "ProgressRow"` → 新 `OpenUiProgressRowComponent`（结构与 Android 相同）；Callout 解析 `actionLabel` / `action`，缺 action 时按 Android 同口径兜底 `@ToAssistant(actionLabel)`。P1 版皮肤（Task 17）一并在此落地以免改两遍——Task 15 与 Task 17 可合并执行。
- [ ] 绿构建：`xcodebuild -workspace iosApp/PoLang.xcworkspace -scheme PoLang -destination 'generic/platform=iOS' build`（本机 Intel，模拟器链接不过）；提交 `feat(openui): iOS 渲染 ProgressRow 与 Callout 动作`

### Task 16: 文档（计数、版本、部署对齐）

**Files:** `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`（:370、:1017「104」→「105」；:966-981 lang_version 段补 2→3；组件表加 `ProgressRow`、Callout 新属性）、`server/AGENTS.md`（:303 双交付下补一句「本次需与 App v14 首个版本同窗口部署」）、`shared/AGENTS.md`、`docs/08-UI-SPECS/OPENUI_CARD_DESIGN_LANGUAGE.md`（ProgressRow 与 Callout 动作规格）
- [ ] `check_doc_sync.py`、`:server:test` 均 `exit=0`；提交 `docs(openui): 组件 105 件、LANG_VERSION 3 与部署对齐说明`

---

## P3 iOS 皮肤跟随

### Task 17: iOS 卡内皮肤对齐（iOS）

**Files:** `iosApp/PoLang/Features/Chat/OpenUI/OpenUiNodeRenderer.swift`（Card 445-467、Text 221-248、StatTile 1017-1037、Callout 737-759）、`OpenUiMiscComponents.swift`（Progress 7-24）、`OpenUiTokens.swift`
- [ ] 先在 `OpenUiTokens.swift` 加可测的纯值：`secondaryTextAlpha = 0.62`、`calloutBodyAlpha = 0.8`、`progressTrackAlpha = 0.12`、`statValueSize = 28`、`statValueLineHeight = 34`、`inCardCaptionSize = 13`、`inCardCaptionLineHeight = 17`、`inCardMarkdownSize = 15`、`inCardMarkdownLineHeight = 22`，并加一个 `openUiInCard` 自定义 `EnvironmentKey`（Card 内置 true）。在 `iosApp/PoLangTests` 里加 `OpenUiTokensV14Tests`（XCTest）钉住这些值——先红后绿。
- [ ] Card：底色改 `DesignTokens` 的 `surfaceContainer`（由环境注入主题，照其他卡片的取法），内边距 12 → 16。
- [ ] Text：卡内 CAPTION 13pt + 次级色（`label × secondaryTextAlpha`）；Markdown 卡内 15pt（经 `ChatBubbleTokens` 传入字号）。
- [ ] StatTile：数字 28pt Bold monospacedDigit + `minimumScaleFactor` 对应最小 20pt；标签 13pt 次级色；StatRow 格间 1pt × 36pt 分隔线（`separatorColor`）、每格左右各 8pt。
- [ ] Callout：按 Task 4 的左导轨结构重写（3pt 导轨、`secondarySystemBackground` 级底色、图标、标题 14pt semibold、正文 14pt × 0.8、动作行）。
- [ ] Progress：高 6pt、轨道 `label × 0.12`、填充 `accentColor`。
- [ ] 真机截图（控制器）：与 Android 同一组画廊程序对拍，差异记入 parity 台账；提交 `feat(openui): iOS 卡内皮肤对齐 v14`

### Task 18: iOS 单系列柱图改竖向（iOS）

**Files:** `iosApp/PoLang/Features/Chat/OpenUI/OpenUiCharts.swift`（单系列 `bucketBars` 37-77 现为横向条）
- [ ] 把单系列柱图改成与 Android 同构的竖向柱：柱色 `accentColor`、无柱道、柱顶圆角 4、柱最大高 72、柱顶数值标签带 20、抽稀规则与 Android 相同（≤12 全显示，否则 `ceil(n/8)`）、轴标签 12pt 次级色。多系列 / 饼 / 折线不动。
- [ ] 绿构建 + 真机截图对拍；提交 `feat(openui): iOS 单系列柱图改竖向，对齐 Android`

---

## Ardot 与收尾（控制器）

### Task 19: Ardot 正典化

> **落地记录（2026-11-29，`216de15db`）**：`proposal-openui-stats-refined`（`567:1`）已改名 `pattern-album-stats` 并移到提案列首位（x=453,y=0），比选用的四个方向帧与说明文字（`565:1` / `565:45` / `565:74` / `565:105` / `565:129`–`132` / `567:76`）已在画布删除；`pattern-album-stats.png`（393×718）与结构已并入快照。**未做**：`comp-statrow` / `comp-callout` / `comp-progressrow` 三张规格帧——P1 的真机验收直接以 `pattern-album-stats` 整帧比对（已通过），单组件规格帧留到 P2 新增 `ProgressRow` 时一并补（届时 Callout 带动作、进度行都是新组件，一起画更省）。该帧展示的是 P2 完整形态（小节标题右侧百分比、Callout「去扫描 ›」动作、柱图右侧「近 12 个月」），P1 实现缺少这三项属预期。
- [ ] OpenUILayouts 页（`553:1`）：`proposal-openui-stats-refined`（`567:1`）改名 `pattern-album-stats` 并放回范式列；删被取代的提案 `565:45` / `565:1` / `565:74` / `565:105`；补规格帧 `comp-statrow`、`comp-callout`（三 tone）、`comp-progressrow`。单会话串行，按 `ardot-design-ops` S1/S3；健康检查 literal 0 / dup 0。
- [ ] 快照：全量 `export-ardot-snapshot.py` 对新帧会漏图——新帧逐个单帧 `export_nodes` 后手工并入（做法见整理首页 v3 的 Task 13）。提交 `feat(design): OpenUI v14 Ardot 正典化`。

### Task 20: 整体评审与收尾
- [ ] 全量：`:shared:jvmTest`、`:server:test`、`:androidApp:testDebugUnitTest`、`:androidApp:detekt`（条数不超过动手前）、`check_doc_sync.py`。
- [ ] 最终代码评审（覆盖 `fix/openui-bare-quote-truncation..HEAD`）；真机 Dark / Light 截图归档到 `scripts/screenshot-baseline/openui/` 并更新其 README（原文写的是 32sp + 柱道基线）。
- [ ] 汇报用户：合并顺序（先 `fix/openui-bare-quote-truncation`，再 `feat/openui-card-refinement`）、server 部署窗口、iOS 侧遗留。

---

## 验收对照（spec §11）

| spec 验收项 | 覆盖任务 |
|------------|---------|
| 真机卡与 `pattern-album-stats` 逐项一致 | Task 2–7、19 |
| 卡内次级文字对比度 Dark / Light ≥ 4.5:1 | Task 2、7（取色实测） |
| 既有单测全绿 + 新增皮肤/N7 用例 | Task 1、3、6、8、9、12、13 |
| 裸 Markdown 对话回复仍 16 / 24 | Task 2（卡外分支不变） |
| 旧端收到含 `ProgressRow` 的卡可见降级不崩溃 | Task 11（机制既有，文档说明） |
