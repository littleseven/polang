# 移除 specialUse 与悬浮聊天设计

- **日期**：2026-12-18
- **状态**：用户明确 specialUse 不需要，自动执行
- **分支**：`fix/remove-special-use-floating-chat`

## 决策

`FOREGROUND_SERVICE_SPECIAL_USE` 仅服务于 `FloatingChatBubbleService`。用户不需要该权限，因此完整移除悬浮聊天功能，而不是保留一个会在启动时失败的服务声明。

## 范围

- 清单移除 `FOREGROUND_SERVICE_SPECIAL_USE`、`SYSTEM_ALERT_WINDOW` 与 FloatingChatBubbleService。
- 设置 → 系统页移除悬浮聊天开关及 ActivityResult 启动器。
- 删除 FloatingChatBubbleService 与五语 floating_chat_* 资源。
- 更新隐私政策、能力目录、App/Settings 文档及 iOS 差异说明中的现存功能描述。
- 保留 dataSync 及模型下载、打标、去重服务。

## 发布影响

已推送的 1.0.138 不改写。移除后使用 1.0.139（10139）重新构建 AAB，并创建新的 Play edit 上传；旧 edit 06488096096402384243 未 commit，不作为新代码载体。

## 验证

- 编译与测试确认无悬浮服务引用残留。
- 清单守卫确认不再有 specialUse、悬浮服务或悬浮聊天设置入口。
- 运行 App 测试、release AAB 构建和文档检查。
