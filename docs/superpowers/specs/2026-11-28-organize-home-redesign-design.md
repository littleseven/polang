# 整理首页重设计（Organize Home v3）——产品与架构设计 Spec

> **日期**: 2026-11-28
> **来源**: 用户需求——「后续相册整理将作为重点来做，请为整理页设计 UI」；Ardot 三方向比选（A AI 方案优先 / B 手动优先 / C 空间账本优先），用户定稿「取两稿之长：A 的头（单一主按钮）+ C 的清理建议缩略图列表替代 A 的文字分账」
> **上游**: `2026-11-22-agent-cleanup-design.md`（Agent 对话式清理 + 存储叙事，M1 已交付、M2 方案闭环 2026-11-29 已落地——本 spec 是其 §7「整理中心 hub 升级呈现」的首页落地，并给 M2 留接缝）、`2026-08-25-album-dedup-design.md`（去重 2.0）、`docs/08-UI-SPECS/screens/organize.yaml`（整理中心 UI SSOT v2，本 spec 把 §2 hub 升到 v3）
> **视觉 SSOT**: Ardot `polang-ui-spec` Organize 页帧 `proposal-organize-hybrid`（节点 `566:348`，Dark 正稿 + Light 已验；定稿后正典化为 `organize/hub`）。帧内数字为示意值
> **关键决策**（用户 2026-11-28 评审拍板，均按设计方建议采纳）：D1 Hero 口径改为「冗余类目、仅照片、预选合计」；D2「让 AI 整理」在 M2 方案流程接线前默认隐藏；D5 六张类目卡下移到「全部类目」页，首页改为封面瓷贴
> **状态**: 已实施——P1（首页重排 + 全部类目页 + 去重配置底部弹层）2026-11-29 已落地；**P2（M2 接线）2026-11-29 已落地**（AI 清理闭环 M2：主按钮与「方案详情 ›」亮出、建议行点击改进单类方案页，见 §5.2 / §5.3 / §8 状态注记；执行段与 D5 冷启动仅单测）；P3 iOS 跟随待 `/ios-follow`（台账 `docs/01-PRODUCT/IOS_TASK_STATUS.md` #19）。设计决定本身（§13）不变，下文与代码不一致处以状态注记为准

---

## 1. 问题陈述

整理页（主页面 Pager 页 1，`整理 | 扫描` 双 Tab）的整理侧自 M1 起已是「Hero 可释放估算 → 存储叙事卡 → 滑动整理/按月回顾两个通栏按钮 → 六张长类目卡」。真机（2026-11-28）核对出四个问题：

1. **没有照片做主体**：相册产品的整理页整屏是数字与文字，可清理的内容只以 48dp 缩略图条出现在长卡末尾。
2. **账对不上**：Hero「预计可释放 4.9 GB」与类目卡上的「可释放」（297 MB / 537 MB / 4.4 MB …）看不出构成关系，大头在哪不可知。
3. **主次倒置**：两个通栏按钮把类目挤出首屏；六张类目卡要滚约 2.5 屏；主 CTA 是最费力的手动滑动。
4. **Agent 闭环没有落点**：11-22 spec 定的「委托 → 方案 → 批准 → 执行 → 回联」在整理页上不存在，「空间去哪了」也是纯文字。

画布侧：`organize/hub` 帧（`267:24`）是旧英文骨架，已落后于代码。

## 2. 目标 / 非目标 / 反目标

**目标**

- 首屏即一个决定：能安全清多少、由什么构成、一键交给 AI。
- Hero 数字与下方明细逐行对得上账。
- 手动工具降为次级但不丢：现有入口零丢失。
- 给 M2（CleanupPlan 方案闭环）留好接缝：首页的「清理建议」就是方案的摘要形态。

**非目标（本期不做）**

- M2 本身（意图路由 / CleanupPlan 落库 / 方案详情审批页 / `CLEANUP_EXECUTE` 任务 / 回联战报卡）——见上游 spec §4/§10。
- 扫描 Tab 重排（v4.1 成果面板保持；真机复核后「底条压列表」「灰环」不成立，不动）。
- iOS 实现（Android 定稿后走 `/ios-follow`）。
- 新的检测能力：本期只重排既有信号的呈现。

**反目标（做成了也算失败）**

- 把低质量照片、视频（含录屏）放进「可安全清理」或清理建议——违背「只建议冗余，不评判好坏」「视频只列大小不处理」。
- 丢失任何现有入口（去重配置、保留规则、来源列表与来源详情、按月回顾、立即分析）。
- 进页重算：一切读预分析快照。

## 3. 方向定稿

**A 的头 + C 的列表**：

- 取 A：Hero 用「可安全清理 + 大数字 + 真实缩略图拼贴 + 单一主按钮『让 AI 整理』」，行动路径最短、有照片。
- 取 C：Hero 之下接「清理建议」缩略图列表（每行 = 缩略图 + 类目 + 说明 + 可释放量），替代 A 的四行文字分账。列表本身就是方案的摘要，既解释了 Hero 数字，又直接充当 M2 方案详情的入口——所以不必等 M2 才能成立。
- 弃 B（手动优先）：主 CTA 仍是最费力的滑动，与「整理成为重点 + Agent 闭环」的方向不符。
- 弃 C 整稿（空间账本优先）：首屏偏分析向；存储环的回答（空间去哪了）下移为独立区块即可。

## 4. 页面结构（自上而下）

| # | 区块 | 回答的问题 | 首屏可见 |
|---|------|-----------|---------|
| 1 | 顶栏：标题「整理」+「保留规则」图标；胶囊 `整理 \| 扫描` | 我在哪 | ✓ |
| 2 | Hero：可安全清理 / 大数字 / 信任副文 + 缩略图拼贴 + 主按钮 | 能安全清多少、是什么 | ✓ |
| 3 | 清理建议：≤5 行缩略图列表 | 这些数字由什么构成 | ✓ |
| 4 | 索引就绪度状态带 | 建议是否完整 | ✓ |
| 5 | 自己整理：2 列封面瓷贴（≤6 格） | 我想自己来 | 首屏露出标题与首行 |
| 6 | 空间去哪了：堆叠条 + 图例 + 来源行 + 新鲜度 | 空间去哪了 | 向下滚动 |
| 7 | 最近：≤3 行整理相关任务 +「任务中心 ›」 | 发生了什么 | 向下滚动 |
| 8 | 隐私脚注（现状保留） | 数据安全 | 页尾 |

内容高度目标：393dp 宽下 ≤ 1800dp（含索引带与最近；不含底部导航留白）。

## 5. 组件规格

通用：卡片底 `surfaceContainer`、圆角 16、内边距 16；区块间距 20；页面左右边距 16；**卡内次级文字 = `onSurface × 0.62`**（不用 `onSurfaceVariant`——它在卡片底上对比度只有 3.5:1，Light 更低；0.62 档 Dark 约 5.4:1、Light 约 5.3:1）。

### 5.1 顶栏

标题 22sp SemiBold；右侧「保留规则」图标按钮（现状 `onOpenKeepRules`，零改动）。胶囊双 Tab 保持现状。

### 5.2 Hero

- 左列：标签「可安全清理」13sp 次级 → 主数字 36sp Bold `primary`（`formatBytes`）→ 副文「仅冗余内容 · 30 天内可恢复」12sp 次级。
- 右侧拼贴：3 张 64dp 圆角 12 的候选缩略图叠放（每张均带 2dp 卡底色描边，叠放处自然留缝），取清理建议各行的代表图。
- 主按钮：通栏 44dp 圆角 22 `primary`，16sp SemiBold `onPrimary`，文案「让 AI 整理」。**M2 接线后才渲染**（决定 D2，见 §8）：P1 的实现与 Ardot 正典帧（`organize/hub`、`organize/hub_full`）均不含此按钮，首屏为 Hero 数字 + 清理建议 + 索引带。
  - **状态注记（2026-11-29，M2 接线已落地）**：按钮已亮出（`OrganizeHubAiButton`），显示条件 = 开发者开关「整理首页 AI 整理入口」（`organize_ai_cleanup_enabled`，**默认开**——回滚闸）且设备支持系统回收站（API 30+）且 `suggestions.totalBytes > 0`；点击同步置 `aiCleanupOpening` 让按钮立刻转圈并忽略再次点击，拿到方案后进 `cleanup_plan/{planId}`（整份方案，类目 null）；出错 Toast `org_ai_cleanup_failed`。Ardot 正典帧 `organize/hub` / `organize/hub_full` 已补此按钮与「方案详情 ›」，并新增 `organize/cleanup_plan` / `organize/cleanup_plan_done` 两帧（快照 `refs/ardot/cleanup-plan*.png`）。
- 无缩略图可用（候选均未解码）时拼贴位留白，不占位图。

### 5.3 清理建议

- 区块头：「清理建议」17sp SemiBold + 右侧「方案详情 ›」13sp `primary`（仅 M2 接线后显示，见 §8）。**状态注记（2026-11-29）**：已亮出——显示条件同主按钮（开关开 且 API 30+），与主按钮同一出口（整份方案，复用 30 分钟内的整份草稿）；`aiCleanupOpening` 期间忽略点击。
- 卡片：圆角 16 裁切；行间 1dp `outlineVariant` 分隔线。
- 行（高约 68dp，内边距 12/16/12/12，垂直居中）：缩略图 56×44 圆角 8 + 文字列（标题 15sp SemiBold；副文 12sp 次级）+ 右侧数值（`displayBytes`，14sp SemiBold）：预选行 `primary`，仅列出（未预选）行用次级色。
- **行值口径**：预选行显示 `displayBytes`（= 计入 Hero 的可释放量 `bytes`）；仅列出（未预选）行显示 `potentialBytes`（该行全部成员的潜在量，含仅列出的簇 / 张），用次级色；**Hero = 预选行显示值之和**。（真机首轮 2026-11-29：行此前一律显示 `potentialBytes`，混合视觉重复行含仅列出的截图 / 文档簇 → 四行之和 321.1 MB ≠ Hero 305.4 MB；改后逐行对账。）
- **行序固定按把握度**（对齐上游 spec §7）：完全重复 → 视觉重复 → 过期截图 → App 转存 → 大文件照片。「仅列出」行（大文件照片；只含截图 / 文档簇的视觉重复行）：数值用次级色、**不计入 Hero**；大文件照片行副文写明「仅列出，不预选」。
- 副文口径：`N 组 · 每组保留一张` / `N 张 · 一年以上` / `N 张 · 来自微信等`（来源名取自现有 `org_source_*`）。
- 点击去向（沿用现有可达路径，不新开导航）——**下表 = AI 清理入口关闭时（开发者开关关 / API < 30）的现行去向；入口开启时的去向见其后的 2026-11-29 用户决定**：

| 行 | 去向（入口关闭） |
|----|------|
| 完全重复 / 视觉重复 | 去重底部弹层（同「重复与相似」瓷贴，见 5.5）——结果页的尺度页签对应这两行 |
| 过期截图 | 截图与录屏类目详情（`onOpenCategory`） |
| App 转存 | 展开完整来源列表（现状存储叙事卡该行的行为） |
| 大文件照片 | 大文件类目详情（`onOpenCategory`） |

  「方案详情 ›」只在 M2 接线后显示（进方案详情审批页）；M2 之前该链接不渲染。

- **入口开启时的行点击（用户 2026-11-29 真机验收决定，覆盖本节初稿与 §8 第二条的两种读法）**：**点哪一行就进只含这一类的方案页，批准也只清理这一类**（`CleanupPlan.scopeCategory` = 该行类目；方案页标题 = 类目名）。初稿把入口开启时的行点击做成「一律进整份方案页」（点「完全重复」却看到全部类目），被用户否掉；中途曾考虑回退到上表旧去向，用户明确要的是「单类方案页」。整份方案只从 Hero 主按钮与区块头「方案详情 ›」进。实现 = `DedupHubRouting.suggestionRowOpener(aiEntryEnabled, onOpenTarget, onOpenPlan)` 纯函数分流（入口开 → `onOpenPlan(row.kind)`，入口关 → 上表去向；`aiCleanupOpening` 期间入口开启时忽略点击）。每个范围（整份 / 每个类目）各留一份草稿，互不顶替（用户「各留一份」）。

### 5.4 索引就绪度状态带

- 形态：圆角 12 卡，内边距 12/14，一行：标签 13sp 次级 + 百分比 13sp SemiBold `primary` + 进度轨（4dp 高，轨道 `onSurface × 0.12`，填充 `primary`）+ 动作文字 13sp `primary`。
- 数据：与扫描 Tab 成果面板的环同一个总进度（`ScanProgressCalculator` 口径），不在 hub 另起计算。
- 状态：
  - 进行中：标签「索引中」+ 实时进度，动作「查看 ›」。
  - 未完成且空闲：标签「索引就绪」+ 进度，动作「继续扫描 ›」。
  - 已完成：**不渲染**（新鲜度信息在 5.6 脚注）。
  - 库为空（无照片）：**不渲染**。
- 点击：切到扫描 Tab（现有 `onOpenScan`）。

### 5.5 自己整理

- 区块头：「自己整理」+ 右侧「全部类目 ›」→ 全部类目页（见下）。
- 瓷贴：2 列，间距 12，圆角 16 裁切；封面高 76dp（Crop，人脸聚焦口径同相册网格）；文字块内边距 12/10/12：标题 15sp SemiBold，副文 12sp 次级。
- 格位与行为：

| 格位 | 封面 | 副文 | 点击 |
|------|------|------|------|
| 滑动整理 | 低质量类目（模糊 / 低质量人像）的首张预览（`OrganizeHubProjections.quickTidyCoverOf`：先 `LOW_QUALITY_PHOTOS` 再 `LOW_QUALITY_PORTRAITS`，即滑动队列的「废片」桶）；没有则最新一张非截图照片（`newestPhotoUri`；真正的队列头需整套分类，P1 不做） | 「快速过一遍废片」 | `onQuickTidy`（现状） |
| 按月回顾 | 最近可回顾月份首张（封面同样忽略截图，与滑动整理的兜底封面同源 `newestPhotoUri`；整月只有截图时无封面、出占位） | 「一个月一个月清」 | 现有月份选择对话框 |
| 重复与相似 | `previewUris[0]` | `N 项 · 大小` | 现有去重配置（尺度 / 保留规则 / 开始扫描）与结果入口，宿主由内联展开改为底部弹层，内容零改动 |
| 截图与录屏 | 同上 | 同上 | `onOpenCategory` |
| 大文件 | 同上 | 同上 | `onOpenCategory` |
| 更多类目 | 灰底色块 + 通用类目图标 | 其余类目的短名串联（专用文案 `org_tile_more_sub`：文档 · 人像 · 模糊） | 全部类目页 |

- 规则：`swipeMonths` 为空不渲染「按月回顾」；类目零命中且信号 READY 不渲染该格；`NEEDS_SCAN` 的格封面为灰底 +「需先扫描」，点击切扫描 Tab；「更多类目」恒在末位；瓷贴总数为奇数时它横跨两列补满末行。
- 封面忽略截图（真机首轮 2026-11-29）：最新一张常是应用自身的暗色截图，当封面像空白，且「滑动整理」「按月回顾」两张瓷贴封面撞成同一张——`newestPhotoUri` 把 `appSourceOf(relativePath) == SCREENSHOTS` 的项排除出候选。「更多类目」副文同理：完整类目名串联（「文档与票据 · 低质量人像 · …」）单行截断，改用短标签。
- **全部类目页**：新增 NavHost 二级页，承载现有六张完整类目卡（含「可释放 / 高置信 / 待确认 / 受保护」信息与可展开去重卡）——这些信息从首页下移，不删除。

### 5.6 空间去哪了

- 区块头：「空间去哪了」+ 右侧「已用 X」13sp 次级。
- 卡片：
  - 堆叠条：高 10dp、圆角 5、段间距 2；三段互斥 = 照片（不含截图）/ 视频（不含录屏）/ 截图（含录屏），占比按字节，三段之和 = 已用（某段为 0 不出段；`StorageStory.screenshotPhotoBytes` 把截图总账拆出照片部分，`photoBytes − screenshotPhotoBytes` / `videoBytes − (screenshotBytes − screenshotPhotoBytes)` / `screenshotBytes` 各自下限 0）。
  - 图例：色点 6dp + 「类别 大小」13sp，口径与堆叠条三段相同（为 0 的段不出）。
  - 1dp 分隔线。
  - 来源行 ×3：来源名 14sp + 迷你进度条（轨道 `onSurface × 0.12`，填充按占比）+ 数值 13sp 次级右对齐。来源账 Top3（不含 OTHER，现状口径）。
  - 脚注：「查看全部来源」（现状：hub 内展开完整来源列表，含 OTHER）+「上次分析 X」12sp 次级 +「立即分析」13sp `primary`。
- 数据色：照片 / 视频 / 截图三色须双端同源并入 token（画布已用 `chart/blue`、`color/lavender`、`chart/orange`；代码侧与扫描页成果面板的类别色点同一出处，实施时若已有集中定义则复用，否则新增一组数据色 token）。
- 现状存储叙事卡里的两条建议行（过期截图、聊天转存）上移并入清理建议，卡内不再重复。

### 5.7 最近

- 区块头：「最近」+ 右侧「任务中心 ›」。
- 卡片：≤3 行，行 = 状态点 8dp + 文字列（标题 14sp；副文 12sp 次级）+ chevron；行间 1dp 分隔线。
- 数据：`UserTaskRegistry.tasks` 中整理相关任务（`TAG_SCAN`、`DEDUP_SCAN`），进行中优先、其余按时间倒序；M2 后加入 `CLEANUP_EXECUTE`（进行中显示进度，完成显示「释放 X，移入回收站 N 项」）。
  - **状态注记（2026-11-29，M2 已落地）**：`CLEANUP_EXECUTE` 已进最近区块（`OrganizeHubProjections.ORGANIZE_TASK_KINDS`），图标与去重扫描同为 `CleaningServices`；行副文 = 状态文案 + 进度文本（进行中「a/b」）。**与设计的差异**：完成态目前只显示状态文案「已完成」，未显示「释放 X，移入回收站 N 项」（任务行不带释放字节数；释放量在方案页完成态与聊天战报卡上看）。
- 无整理类任务时整个区块不渲染。

### 5.8 隐私脚注

现状文案与位置口径保留，移到页尾居中。

## 6. 数据与口径

### 6.1 新增纯函数 `CleanupSuggestions`（`domain/organize/`，JVM 可测）

输入 `items + now`（过期截图行按 StorageStory 的同一规则从 items 重算，为的是跳过已被重复行取走的项、保证逐行可加——不需要再传 board / story），输出：

```kotlin
data class CleanupSuggestion(
    val kind: CleanupSuggestionKind,   // EXACT_DUP / VISUAL_DUP / STALE_SCREENSHOT / APP_NOISE / LARGE_PHOTO
    val count: Int,                    // 组数或张数
    val bytes: Long,                   // 计入 Hero 的字节：预选行 = 可释放量；未预选行 = 0
    val potentialBytes: Long,          // 潜在量（含仅列出的簇 / 张）；bytes 只记计入 Hero 的部分
    val preselected: Boolean,          // 是否计入 Hero（LARGE_PHOTO 恒 false）
    val coverUri: String?,             // 行缩略图
    val target: CleanupSuggestionTarget, // 行点击去向：DEDUP_SHEET / CATEGORY(OrganizeCategory) / SOURCE_LIST
) {
    val displayBytes: Long             // 行显示数值（派生，§5.3）：预选行 = bytes；仅列出（未预选）行 = potentialBytes
}

data class CleanupSuggestions(
    val rows: List<CleanupSuggestion>, // 按把握度排序，零命中行剔除
    val totalBytes: Long,              // = Σ preselected 行 bytes（即预选行 displayBytes 之和）—— Hero 主数字
)
```

- `EXACT_DUP`：精确组（同 MD5）成员字节和 − 每组扣一张保留（字节最大者，与 `OrganizeCategorizer.board` 同口径）；`userOverride` keeper 是去重会话运行态，纯函数不可见，P1 不参与 Hero 口径，M2 方案面接线时以方案分组的 keeper 为准。`bytes` = `potentialBytes`。
- `VISUAL_DUP`：视觉组（pHash 簇，剔除与精确组完全重合者）每组扣一张保留（同 `EXACT_DUP` 口径；簇内已有精确成员时 keeper 已由完全重复行扣过）。截图 / 文档视觉簇仅列出：其潜在量不计 `bytes`、计入 `potentialBytes`；行级 `preselected = bytes > 0`。
- `STALE_SCREENSHOT`：直接取 `storageStory.staleScreenshotCount / staleScreenshotBytes`（≥365 天、仅照片、已剔除保护档）。`bytes` = `potentialBytes`。
- `APP_NOISE`：低价值 IM 来源的照片，剔除收藏项（`isFavorite`）。「滑动整理 KEEP 抑制期内不进建议」需要 DataStore 里的抑制历史，纯函数拿不到——留给 M2 方案面兜底（上游 spec D4 保护信号）。`bytes` = `potentialBytes`。
- `LARGE_PHOTO`：`LARGE_FILES` 类目中的照片成员；仅列出：`bytes = 0`、`potentialBytes` = 该类合计、`preselected = false`。
- **不进建议**：低质量两类、一切视频（含录屏）、场景相似组。「只收照片」（含录屏）在 `of()` 入口单点成立（`items.filter { !isVideo }` 后再分行），对全部行（含重复两行）生效。
- **已知限制**：视觉重复按 `DuplicateGrouper` 的全库单一 pHash 阈值计簇；去重结果页（`DedupScanner`）按内容类型分桶、截图桶用更严阈值 → 两边簇数可能不同，首页「视觉重复」行与去重结果页不保证逐组一致，后续对齐。

### 6.2 口径变更（决定 D1，已采纳）

| | 现状 | v3 |
|---|---|---|
| Hero 数字 | 六类目 HIGH 非保护并集（`OrganizeBoard.heroReclaimBytes`）——含录屏与大文件视频 | `CleanupSuggestions.totalBytes`：冗余类目、仅照片、预选合计 |
| 手动面（类目详情 / 全部类目页） | 六类目各自「可清理」 | 不变 |

后果：Hero 数字会明显小于现在的「预计可释放」——真机上现在显示的 4.9 GB 里，有相当一部分来自不再计入的录屏、大文件与低质量类，改后量级会降到数百 MB。这样做是为了与「只建议冗余、视频不处理」一致，并让 Hero 与列表逐行对账；录屏和大文件仍在手动面与空间账本里可见可清。`heroReclaimBytes` 与 `StorageStory.reclaimBytes` 保留给手动面与 Agent 现有消费方，不删不改。

### 6.3 数据来源对照

| 区块 | 来源 | 新增工作 |
|------|------|---------|
| Hero / 清理建议 | `CleanupSuggestions.of(...)` | 纯函数 + 单测；与 board 同一次 `classifyAll` 产物，不二次聚类 |
| 拼贴 / 行缩略图 / 瓷贴封面 | 现有缩略图加载（`OrganizePreviewThumb` 同源） | — |
| 索引就绪度 | TAG 扫描会话进度 | hub 订阅 + 映射纯函数 |
| 自己整理 | `board.categories`、`swipeMonths` | 全部类目页路由 |
| 空间去哪了 | `StorageStory` | 堆叠条与迷你条的占比纯函数 + 单测 |
| 最近 | `UserTaskRegistry.tasks` | 过滤排序纯函数 + 单测 |

## 7. 状态矩阵

| 条件 | Hero | 清理建议 | 主按钮 | 索引带 | 自己整理 | 最近 |
|------|------|---------|--------|--------|---------|------|
| 看板未加载（`stateIn` 初值） | 不渲染 | 不渲染 | — | 按扫描状态 | 不渲染（加载完成后出现；加载窗口极短，单独出动作格反而闪动） | 按任务 |
| 建议合计为 0 | 「没有可安全清理的内容」 | 渲染「仅列出」行（无预选行时）；一行都没有才不渲染 | 不渲染 | 按扫描状态 | 全量 | 按任务 |
| 索引进行中 | 正常 | 正常 | 正常 | 「索引中」+ 查看 | 正常 | 正常 |
| 索引未完成且空闲 | 正常 | 正常 | 正常 | 「索引就绪」+ 继续扫描 | 正常 | 正常 |
| 索引已完成 | 正常 | 正常 | 正常 | 不渲染 | 正常 | 正常 |
| 库为空（无照片） | 「没有可安全清理的内容」 | 不渲染 | 不渲染 | 不渲染 | 全量 | 按任务 |
| 某类目 `NEEDS_SCAN` | 正常 | 正常 | 正常 | — | 该格灰底「需先扫描」 | — |
| `swipeMonths` 为空 | 正常 | 正常 | 正常 | — | 无「按月回顾」格 | — |
| 无整理类任务 | 正常 | 正常 | 正常 | — | — | 不渲染 |

## 8. 与 M2 的接缝

- M2 接线时给 `DedupHubContent` 加 `onStartAiCleanup: () -> Unit`，主按钮受开关 `organizeAiCleanupEnabled` 控制；P1 不预埋这两样（没有调用方的回调与常关开关都是死代码）。
  - **落地形态（2026-11-29）**：`DedupHubContent` / `OrganizeHomeRoute` / `DedupHomeRoute` / `MainPagerHost` 四层各加 `aiCleanupEnabled` / `aiCleanupOpening` / `onStartAiCleanup` / `onOpenPlan`；开关 = 设置页开发者选项「整理首页 AI 整理入口」（DataStore `organize_ai_cleanup_enabled`，**默认开**，作回滚闸）。
- M2 接线时：按钮 → `prepare_cleanup_plan` → 方案详情审批页（上游 spec §4/§10）；`CleanupSuggestionKind` 与 `CleanupCategory` 一一对应，hub 列表改为直接读方案分组，行点击改进方案详情。
  - **落地形态（2026-11-29，与本条初稿的三处差异，以代码为准）**：① 主按钮**不经** `prepare_cleanup_plan` 工具，直接调 `cleanupPlanCoordinator.openPlan(userKeptUris, category = null, itemsSnapshot)`（媒体清单优先复用 hub 保鲜期内的快照 `hubItemsSnapshot()`，省掉一次全量取数）再 `navigate(cleanup_plan/{planId})`；`prepare_cleanup_plan` 是对话路径的入口，二者落到同一个 `openPlan`。② hub 列表**不读方案分组**——首页清理建议行与方案由同一个成员级分组器 `CleanupCandidateGrouper` 派生并吃同一份保护信号 `CleanupProtections`，Hero 数字与方案账逐行对得上（`CleanupSuggestions.of` 改为对分组求和）。③ 行点击进的是**只含该行类目**的方案页（§5.3 用户决定），整份方案只从主按钮与「方案详情 ›」进。
- **M2 之前按钮不显示**（决定 D2，已采纳）：没有方案流程时，「让 AI 整理」要么落空要么退化成手动滑动，都会透支承诺。首屏在 M2 前仍成立：Hero 数字 + 清理建议 + 索引带。
  - 2026-11-29 起随 M2 接线亮出（见 §5.2 状态注记）。

## 9. 同步面

- **Ardot**：`proposal-organize-hybrid`（`566:348`）正典化为 `organize/hub`，替换旧骨架帧 `267:24`；删除提案帧 A（`566:1`）、C（`566:171`）与页顶说明文字；补状态帧（索引进行中 / 无可清理 / 需先扫描）；建议行、瓷贴、来源行 ≥2 处复用 → 组件化入 Components 并登记 `components.json`；health-check 归零后快照入库。
- **organize.yaml**：§2 hub 重写为 v3（区块结构、token、状态矩阵、全部类目页）——iOS 的唯一输入。
- **AGENTS**：`features/gallery/AGENTS.md` §2.4 的「F1 信号与 hub」「hub 存储叙事区」两条改写；`androidApp/AGENTS.md` 路由表加全部类目页。
- **PRODUCT.md**：能力表「整理中心 v2」→ v3 一行描述。
- **[I18N]**：新增文案五语同步（Hero 标签 / 信任副文 / 主按钮 / 空结果、清理建议标题与五类行文案、索引带两态、自己整理与全部类目、空间去哪了、最近）。能复用的现有键（过期截图、聊天转存、需先扫描、任务中心、保留规则、隐私脚注）一律复用。
- **iOS**：Android 定稿后 `/ios-follow`（`OrganizeHubView.swift`），记 parity 台账。

## 10. 分期

| 期 | 范围 | 依赖 |
|---|------|------|
| **P1（本 spec）** | `CleanupSuggestions` 纯函数；首页重排（Hero / 清理建议 / 索引带 / 瓷贴 / 空间卡 / 最近）；全部类目页；去重配置改底部弹层；organize.yaml v3；i18n；Ardot 正典化 | 无，可立即开工 |
| **P2** ✅ 已落地（2026-11-29） | M2 接线（主按钮 → 方案详情审批页；建议行 → 单类方案页；最近区块收 `CLEANUP_EXECUTE`）；organize.yaml v3.1 + §2c；Ardot `cleanup_plan` / `cleanup_plan_done` 帧 | 上游 spec M2（同日落地，分支 `feat/cleanup-plan-m2`） |
| **P3** | iOS 跟随 | P1 合入（P2 一并随 `/ios-follow`） |

## 11. 红线核对

- **[PRIVACY]**：全部端侧；无新增数据出端；缩略图与统计均来自既有本地数据。
- **[PERF]**：进页只读预分析快照与既有 `stateIn` 流；`CleanupSuggestions.of` 与 board 共用一次分类产物；进度条与列表无重活。
- **[I18N]**：§9；英/法/西长文案（如「Look-alike shots」「Restorable for 30 days」）须验不截断。
- **[PARITY]**：organize.yaml v3 为 iOS 唯一输入；数据色双端同源。
- **[DOC-SYNC]**：代码、organize.yaml、AGENTS、PRODUCT、Ardot 帧同一批次交付。

## 12. 验收标准

1. 393×852dp 首屏内可见：Hero 主数字与副文、清理建议全部行（≤5 行时）、索引带。
2. Hero 主数字 = 清理建议中预选行的字节和（格式化舍入内）——JVM 单测钉住，含「仅列出不计入」用例。
3. 内容高度（不含底部导航留白）≤ 1800dp @393dp 宽。
4. 现有入口逐项可达（ui-driver 冒烟清单）：滑动整理、按月回顾、六类目详情、去重配置三件套、保留规则、来源列表与来源详情、立即分析、隐私脚注。
5. 视频与低质量两类不出现在清理建议——单测钉住。
6. Dark / Light × zh-CN / en 真机截图各一组；状态矩阵每行至少一条单测或截图佐证。

## 13. 已拍板的决定（2026-11-28）

- **D1 Hero 口径**（§6.2）：采纳——Hero = 清理建议预选行字节和（冗余类目、仅照片）。数字会小于现状的「预计可释放」，换来与「只建议冗余、视频不处理」一致、且与列表逐行对账。
- **D2「让 AI 整理」在 M2 前的处置**（§8）：采纳默认隐藏，随 M2 接线一起亮出；不提前做最小方案页。（2026-11-29：M2 接线后已亮出，受默认开的回滚闸控制。）
- **D5 六张类目卡下移**（§5.5）：采纳——首页为封面瓷贴，「可释放 / 高置信 / 待确认 / 受保护」明细进全部类目页。

建造者决定（实施时裁定，不必回审）：数据色 token 的落点、`APP_NOISE` 保护信号在 M1 信号范围内的具体判定、全部类目页与底部弹层的具体宿主、索引带进度与扫描页环的取值对齐方式。
