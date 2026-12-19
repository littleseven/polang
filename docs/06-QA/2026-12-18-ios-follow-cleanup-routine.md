# iOS follow：本地相册精细清理（2026-12-18）

## 结论

**FAIL（实现已提交前审查，标准工程验证与真机验收未完成）**。Android 定稿与遛狗包不在本报告范围内。

## 🔴 阻断

- 当前分支原始 `DesignTokens.swift` 缺少 `MemoryPageTokens.sectionTitleSpacing/cardWidth/cardHeight`，标准 Xcode 编译在既有 `MemoriesView.swift` 失败。仅在诊断/验证期间临时补这三个同批实现值，随后已恢复；未把无关 token 修改带入交付。
- 模拟器在既有真机专用 MNN 链接阶段失败（x86_64 undefined symbols），XCTest 未能在模拟器执行。
- 真机 `00008120-000105443AD2201E` 被 `devicectl` 报告为 `unavailable`，闭环脚本的测试、安装、启动、截图和深浅色 SSIM 均未完成。
- 全量测试包编译仍有 4 个既有错误：`LegacyArtifactMigrationTests.swift:42`（`HtmlCardMeta()` 不可用）及 `ChatConversationStoreTests.swift:51/58/80`（SharedKit 接口漂移）。本次新增 XCTest 已无编译错误，不修改这些无关测试。

## 🟡 待真机终验

- 相簿名/原始文件名在真实微信、WhatsApp 等数据上的识别率与保守降级。
- 全量与单来源滑动队列、KEEP/撤销、系统删除确认与恢复、默认勾选、30 分钟勾选复用。
- BGProcessingTask 实际唤醒、前台/Chat 补跑、同周期一卡、忽略/关闭跨重启。
- 英文长文案、深浅色截图与 Android 基线 SSIM >= 0.80。

## ✅ 已验证

- `JITPACK=true ./gradlew :shared:jvmTest` 通过。
- 真机目标（`generic/platform=iOS`，免签名）在上述临时既有 token 替身下编译链接通过；最终产品源码的新增 Swift 类型检查通过。
- 纯逻辑实际执行 9 项断言通过：周/月调度边界、提醒状态持久化、幂等发布、来源预选、Origin 分节、同来源重复组唯一 section ID。
- 新增测试包编译错误清零；剩余错误均位于上述既有测试文件。
- 32 个新增 UI 文案引用键五语齐全；全批同步 75 个键，无新增用户可见硬编码。
- 应用包 `Info.plist` 含 `BGTaskSchedulerPermittedIdentifiers=com.mamba.picme.cleanup.routine` 和 `UIBackgroundModes=processing`。
- `check_doc_sync.py`、`gen-design-tokens.py --check`、`git diff --check` 通过。

## 审查修复

- 同一 App × Origin 的多个重复组由重复 section 改为聚合唯一 section，补回归断言。
- 系统删除确认期间页面销毁时，先复位/完成周期执行状态，再更新页面，避免永久卡在 executing。
- 关闭周期时同步终止当前 pending 的发布资格；旧周期动作状态不被新 pending 覆盖。
- 普通相簿多值合并，避免同一资产多个相簿时任意首个相簿掩盖 App 来源；无法可靠识别仍落 OTHER/UNKNOWN。

## 范围边界

- 周期仅本地分析和 Chat 提醒；不自动删除、不自动批准、不调用 LLM、不发系统通知。
- iOS 使用 30 分钟最小草稿、Origin 分节、默认勾选与系统删除确认；未扩展完整 M2 的任务中心、LLM 工具和后台去重刷新。
