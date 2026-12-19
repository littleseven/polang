# 地区化精细清理 + 周期整理 + 手动滑动入口——产品与架构设计 Spec

> **日期**：2026-12-18
> **来源**：用户要求——参照竞品细化本地相册清理，适配主要地区头部 App；支持循环定期/定时整理并在 Chat 中按策略提示；手动滑动清理与 AI 整理并列。用户已确认采用「现有整理中心演进」路线，并指定交付顺序：Android 完成与遛狗包先行，iOS 随后对等。
> **上游**：`2026-11-22-agent-cleanup-design.md`（清理闭环与 App 来源）、`2026-11-28-organize-home-redesign-design.md`（整理首页）、ADR-015 / ADR-016、`docs/08-UI-SPECS/screens/organize.yaml`
> **竞品参照**：Google Photos「review and delete」（模糊、截图、大文件）；Clever Cleaner「Similars / Screenshots / Swipe / 按月」；Slidebox 滑动决策。只借鉴信息架构与决策节奏，不引入压缩、云分析或自动删除。
> **状态**：已获方向批准，Android 实施输入

---

## 1. 问题与目标

当前 `AppSource` 只有 6 个社交/内容来源和少量 `contains` 路径规则；`APP_NOISE` 把低价值来源中的照片全部默认勾选，无法区分接收图、Sent 副本、用户保存与创作内容。滑动整理已有完整二级页，但只出现在「自己整理」瓷贴中，与 Hero 的 AI 主按钮不对等。后台已有每日预分析，Chat 已有方案卡和战报卡，但没有可循环、可抑制的周期提醒状态机。

**目标**

1. 用可测试的数据目录识别主要地区头部 App 及其媒体子目录语义，给出更精细且更保守的清理策略。
2. 「AI 整理」「手动清理」在整理首页并列；来源详情可进入该来源的滑动清理。
3. 支持每周、每月的定时整理；周期任务只分析与提醒，删除仍须用户在方案页或滑动页明确操作。
4. Chat 提醒按内容增量、近期清理和周期去重策略出现，不调用 LLM，不发系统通知，不重复堆卡。

**非目标**

- 不自动删除、不自动批准方案、不在后台发起系统回收站授权。
- 不做视频内容分析、压缩或重编码；视频维持既有手工面口径。
- 不引入 WorkManager、远程规则下发、系统推送通知或新的云端数据面。
- Android 遛狗包发布前不做 iOS 实现；iOS 后续以固化的 UI spec 为唯一输入。

---

## 2. 总体设计

新增三个相互独立、经现有清理领域模型协作的单元：

1. **`AppSourceCatalog`（domain 纯 Kotlin）**：地区/App/包名/目录/媒体角色目录，输出 `ResolvedAppSource`；不改变媒体字节与 OCR 的端侧边界。
2. **`CleanupRoutineCoordinator`（domain 用例 + service 调度）**：周期计算、轻量元数据刷新、按需去重、提醒候选摘要和抑制策略；AlarmManager 只负责唤醒。
3. **Chat `data_cleanup_reminder` 卡**：持久化提醒摘要与周期 id，经 `TaskArtifactDelivery` 发布；点击主按钮时实时生成/复用清理方案，不把周期快照直接当成可批准方案。

现有 `CleanupCandidateGrouper` 继续作为首页建议与 AI 方案的唯一分组器；`SwipeReviewViewModel`、回收站、`CleanupPlanCoordinator` 和 `TaskArtifactDelivery` 不另造平行链路。

---

## 3. 地区化 App 来源与媒体角色

### 3.1 目录模型

```kotlin
enum class AppRegion { SYSTEM, CHINA, GLOBAL, JAPAN, KOREA, VIETNAM, EASTERN_EUROPE }

enum class AppOrigin {
    CAMERA, RECEIVED, SENT_COPY, SAVED, CREATED,
    STICKER, DOWNLOAD, SCREENSHOT, UNKNOWN,
}

data class ResolvedAppSource(
    val source: AppSource,
    val origin: AppOrigin,
    val region: AppRegion,
    val matchedRuleId: String,
)

data class AppSourceRule(
    val id: String,
    val source: AppSource,
    val region: AppRegion,
    val packageNames: Set<String>,
    val folderAliases: Set<String>,
    val originRules: List<OriginRule>,
)

data class OriginRule(
    val pathSegments: Set<String>,
    val origin: AppOrigin,
)
```

`AppSource` 保留为路由与账本稳定 id，扩充枚举值；`AppOrigin` 表达目录语义。`ResolvedAppSource` 是清理策略输入，`AppSource` 单独不再决定默认重要度。

**首批目录**

| 地区 | App |
|---|---|
| 中国 | 微信、QQ、抖音、小红书、快手、微博 |
| 全球/多地区 | WhatsApp、Telegram、Instagram、Messenger、Facebook、TikTok、Snapchat、X、Pinterest、Signal |
| 日本及 LINE 市场 | LINE |
| 韩国 | KakaoTalk |
| 越南 | Zalo |
| 东欧等 Viber 市场 | Viber |

保留 CAMERA / DOWNLOAD / SCREENSHOTS / OTHER。目录内置所有 App，**不按系统 Locale 开关识别**；`region` 只用于同容量时的展示排序和后续遥测聚合，避免旅行、双开或跨区用户漏识别。

### 3.2 路径裁定

- 路径统一为 `/` 分隔、大小写不敏感；包名按完整路径段匹配，目录别名按完整段或明确后缀匹配，禁止沿用 `"QQ" in path` 这类宽泛命中。
- 优先级：`SCREENSHOTS` → App 包名/专属目录 → `DCIM` 相机 → `DOWNLOAD` → `OTHER`。因此 `DCIM/Screenshots` 仍是截图，App 存在 DCIM 下的专属目录也不会被误判为相机原片。
- API 29+ 使用 `RELATIVE_PATH`，低版本绝对 `DATA` 路径先归一化再进入同一函数。
- 截图文件名中的包名继续由 `parseScreenshotPackage` 解析；方案页可用它展示「微信截图」「电商截图」等来源分组，但路径上的截图目录仍是主判定。
- 每条规则必须有正例、相似路径反例和大小写用例。未知版本目录落 `UNKNOWN`，宁可仅列出，不猜测为高置信垃圾。

### 3.3 角色与默认策略

| AppOrigin | 例子 | 默认策略 |
|---|---|---|
| CAMERA | DCIM 原片 | 保护，不进 App 转存建议 |
| RECEIVED | WhatsApp Images、Telegram Images、微信接收图 | 近 90 天仅列出；≥90 天且未被保护才预选 |
| SENT_COPY | WhatsApp `Sent` 等发送压缩副本 | 仅当精确/视觉组内另有非 Sent 保留项时才可预选；否则仅列出 |
| SAVED | 用户显式保存的他人内容 | 仅列出，不预选 |
| CREATED | 编辑、导出、拍摄、创作产物 | 保护，不进 App 转存建议 |
| STICKER | 贴纸、表情、meme 专用目录 | 进入手工审查；≥90 天可预选，敏感/收藏/查看过仍保护 |
| DOWNLOAD | Download 普通图片 | 仅列出，不预选 |
| SCREENSHOT | 系统截图 | 走既有截图重要度与过期规则 |
| UNKNOWN | 未覆盖的新目录 | 仅列出，不预选 |

90 天是 App 转存的默认宽限期，不改变过期截图既有 365 天阈值。收藏、KEEP 抑制、命名/「我」人物、稀缺人物、去重用户保留项等现有保护信号全部继续生效；`lastViewedAt` 对 RECEIVED / STICKER 也作为「用户参与过」保护信号。

### 3.4 重复组 keeper 修正

重复组不再只按字节大小选 keeper：

1. 优先保留非 `SENT_COPY` 的原图/保存/创作/未知来源；
2. 再按现有质量与大小规则选择；
3. 整组都是 Sent 时仍保留一张；
4. 用户 `userOverride` 与 `mustKeep` 永远高于自动优先级。

一张媒体仍只能进入一个清理组。Sent 副本若已进入重复组，不再进入 App 转存组；没有原图对照的 Sent 副本在 App 转存组中仅列出，防止删掉唯一版本。

---

## 4. 清理建议与方案页

`CleanupCandidateGroup` / `CleanupPlanGroup` 增加可空 `origin` 与来源展示信息，JSON 编解码对旧方案默认 `null`，只改 payload 兼容，不新增 Room 表或迁移。

首页仍维持五行高层摘要，避免把首页变成几十行 App 清单：

- 完全重复、视觉重复、过期截图、大文件照片语义不变。
- 「App 转存」改为只汇总可清理与待审查的总量，副文展示 Top 来源；近 90 天、Saved、Sent 无原图、Unknown 等未预选内容的字节不计入 Hero。
- 单类方案与整份方案中按「App → AppOrigin」分节，显示「接收图 / Sent 副本 / 保存图 / 表情 / 待确认」等标签；未预选项可逐张查看，但默认不勾选。
- 过期截图可按截图来源细分方案分组；金融、医疗、政务保护档仍不可勾选。
- 所有数字继续由同一个 `CleanupCandidateGrouper` 产物求和，Hero、建议行和方案页不得各自重算一套口径。

---

## 5. 手动滑动清理并列入口

### 5.1 首页 Hero

Hero 在现有 AI 按钮区域改为双按钮：

- **AI 整理**：主色按钮，沿用现有显示条件、打开中状态和整份方案出口。
- **手动清理**：次级描边按钮，直接打开现有 `SwipeReview` 全量队列；只要看板已加载且库中有照片即显示，不要求 AI 可清理字节大于 0。
- AI 入口因平台或回滚开关隐藏时，手动按钮独占通栏；原「滑动整理」瓷贴从网格移除，避免两个同义首屏入口。「按月回顾」保留。

手势语义不重做：右滑保留、左滑跳过、上滑删除、撤销、20 张自动批提交和 KEEP 30 天抑制全部复用。

### 5.2 来源滑动清理

`SwipeReview` 路由增加可选 `source` 参数；来源详情页提供「滑动清理本来源」。建队时以同一个 `AppSourceCatalog` 过滤该来源的照片，再复用原有队列排序和决策状态机。来源筛选只决定队列范围，不自动把任何照片标记 DELETE。

空队列显示该来源已整理完；非法 source 路由参数**拒绝并弹栈**，不得回退为全量队列，避免用户以为在清某个来源却实际操作全库。

---

## 6. 周期整理调度

### 6.1 用户配置

```kotlin
data class CleanupSchedule(
    val cadence: Cadence,       // OFF / WEEKLY / MONTHLY
    val hour: Int = 20,
    val minute: Int = 0,
    val dayOfWeek: Int = 7,     // WEEKLY，默认周日
    val dayOfMonth: Int = 1,    // MONTHLY，默认 1 日
)
```

整理首页增加「定期整理」入口，可设置每周或每月、星期/日期与时间；默认 OFF。配置、下次运行时间、上次摘要、待提醒状态和去重指纹存 DataStore，不存 URI/路径/OCR，不新增 Room 表。

使用 `AlarmManager.setAndAllowWhileIdle` 的非精确闹钟，不申请新的精确闹钟权限。应用启动、开机、时区/时间变化后重算下一次；月份不足日期时钳到该月最后一天。下次时间纯函数覆盖 DST、12 月跨年、29–31 日等边界。

### 6.2 每次运行

1. 在 IO 调度器做增量媒体元数据刷新；不进行网络请求。
2. 去重 pHash 重活只在充电、息屏、无 TAG 扫描、无去重会话时执行；条件不满足使用已有结果，不为提醒强行起前台服务。
3. 用当前清单与保护信号生成 `RoutineSummary`：候选数、预选字节、相对上次提醒的新增候选数/字节、Top 来源、分析时间。
4. 经提醒策略裁决后写入一条 pending 状态。没有合格内容时安静结束并排下一周期。
5. 用户下次进入 Chat 时发布/更新提醒卡；后台不直接弹出 UI，也不插入多条不同会话的卡片。

周期任务不是 `CLEANUP_EXECUTE`，不进入任务中心进行中列表，不生成系统通知；它代表分析节奏而不是删除执行。

---

## 7. Chat 提醒策略与卡片

### 7.1 提醒门槛

- 首次可提醒：预选候选 **≥10 张或 ≥50 MiB**。
- 后续周期：相对上次已展示摘要，新增预选候选 **≥10 张或新增 ≥50 MiB**；没有增量不提醒。
- 本周期已展示/忽略、当前有待展示提醒、清理执行中、距离上次完成清理不足 7 天时跳过或延后。
- 同一 `cycleId` 重复唤醒幂等；新周期到达时若旧 pending 未展示，只保留最新一条，不在 Chat 堆积。
- 打开提醒才展示，不调用 LLM，不把 URI、路径或 OCR 送进模型上下文。

阈值集中在 `CleanupReminderPolicy` 常量，纯函数测试，不散落 UI/Receiver。

### 7.2 卡片协议与动作

新增 `MessagePart.CleanupReminder` / `data_cleanup_reminder` / `ArtifactKind.CLEANUP_REMINDER` / `RendererHint.CLEANUP_REMINDER`，登记 parts、flattener、Artifact 映射和卡片目录。part 只含 `cycleId`、计数、字节、Top 来源枚举和分析时间。

卡片内容：「本轮可整理约 X」+ 候选数与 Top 来源 + 分析时间，动作：

- **查看本轮方案**：标记已打开，经 `CleanupPlanCoordinator.openPlan(category = null)` 读取最新清单并进入方案审批页；不直接批准周期快照。
- **本次忽略**：只忽略本 `cycleId`，卡片持久显示紧凑的「已忽略本轮」态，下一周期按增量重新判断。
- **关闭定期提醒**：关闭调度、取消闹钟，卡片显示已关闭；既有历史卡不删除。

动作状态以 `cycleId` 存 DataStore，渲染器读取状态，不改写历史 part。发布走独立 `ChatCleanupReminderPublisher` + `TaskArtifactDelivery`，artifact/task id 固定为 `cleanup_reminder:<cycleId>`，并以持久化的 `deliveredCycleId` 在发布前二次去重；Chat 页面激活时由独立 host 触发 `deliverPending(sessionId)`，**不给冻结的 `ChatViewModel` 增加字段、依赖或方法**。

---

## 8. 错误与边界处理

- 元数据/去重/汇总失败：记结构化日志，保留上一有效摘要，不发误导性新卡，下一周期或下次启动再试；取消异常照常上抛。
- DataStore 写入失败：不发布无法幂等追踪的卡；调度配置读失败按 OFF 处理，不擅自开启。
- 闹钟丢失或进程死亡：启动/开机后重排；同一周期由 `cycleId` 去重，补跑不会重复插卡。
- 会话已删除：保留 pending，在下次有效 Chat 会话激活时发布；不重新创建已删会话。
- 方案在提醒后发生变化：打开时实时重建/复用 30 分钟内同范围草稿；审批仍受现有「只批准用户看过的候选」与迟到保护信号约束。
- API < 30：周期分析与提醒可用，但 AI 方案入口仍遵守现有回收站能力门控；手动入口沿用现有降级删除语义，不扩大行为。

---

## 9. 测试与验收

### 9.1 JVM / shared 测试

- 目录矩阵：每个 App 至少一条真实形态路径；包名完整段、相似字符串反例、大小写、绝对/相对路径、DCIM 截图优先级。
- 角色策略：Received 89/90 天、Saved/Created/Unknown 不预选、Sent 有/无原图、整组 Sent、保护信号、`lastViewedAt`。
- keeper 优先级、媒体互斥、Hero 与方案字节对账、旧 CleanupPlan JSON 无 `origin` 可解码。
- 周期：周/月下届、月末钳制、跨年、DST、开关取消、重复唤醒。
- 提醒：首次阈值、增量阈值、7 天完成抑制、同周期幂等、pending 替换、执行中延后。
- parts 编解码、flattener 分桶、Artifact 映射、publisher 幂等与无效会话。
- 滑动来源过滤、非法路由、空队列；现有清理/回收站测试全回归。

### 9.2 Android 真机验收

1. 首页同时看见 AI 与手动按钮；手动进入全量滑动队列，来源详情进入单来源队列，KEEP/撤销/回收站行为不回归。
2. 构造微信/WhatsApp Received、Sent、Saved、近/过期样本，核对识别、预选和方案分节；Saved 与无原图 Sent 不默认勾选。
3. 设置每周时间后用测试时钟/调试入口触发同一周期两次，Chat 仅一张卡；无增量不新增，忽略与关闭跨重启保持。
4. 点提醒进入最新方案，未点「批准清理」前零媒体写操作；批准仍走既有回收站授权。
5. zh-CN / EN 暗色截图各一组，检查双按钮、来源标签、定期设置和提醒卡；五语资源完整性检查通过。
6. `:androidApp:testDebugUnitTest`、`:androidApp:assembleDebug`、相关 lint/ai-gate 通过；执行既有真机闭环脚本。

### 9.3 发布与 iOS 顺序

1. Android 代码、文档、测试和真机验收完成后，运行既有 `./scripts/ota-publish.sh` 发布 debug 遛狗包。
2. 遛狗链接/版本与验证结果交付用户后，再调用 `/ios-follow`：先固化 `organize.yaml`、Chat reminder spec 与平台差异台账，再做 iOS 对等实现。
3. iOS 不读取 Android 源码翻译；共享纯逻辑优先落 `shared/commonMain`，平台调度分别使用 Android AlarmManager 与 iOS 后台任务能力，提醒语义保持一致。

---

## 10. 文档与交付同步

实施同步：`PRODUCT.md`、`FEATURES.md`、`androidApp/AGENTS.md`、`features/gallery/AGENTS.md`、`shared/AGENTS.md`（shared part）、`CHAT_CARD_CATALOG.md`、`CHAT_PROTOCOL_TECH_SPEC.md`、`organize.yaml`、五语资源。交付合 main 前按沉淀管线删除本 spec 与实施 plan，长期结论留在上述活文档。

**交付红线**

- [PRIVACY] 全部媒体分析端侧；提醒与 LLM 仅接触聚合计数，无 URI/路径/OCR 出端。
- [PERF] 进页复用现有 hub 流；周期重活受充电/息屏守卫，不在主线程汇总。
- [I18N] 新按钮、设置、来源角色、提醒与状态全部五语。
- [AGENT-FIRST] 来源规则、时间计算、提醒策略均为显式模型和纯函数。
- [PARITY] Android 定稿后先 spec 后 iOS；平台差异显式登记。
- 未经用户明确操作，任何周期路径都不得删除媒体。
