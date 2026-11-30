package com.mamba.picme.domain.chat

/**
 * Chat 消息渲染 kind 枚举（双端 SSOT；Android 直接 import 本类，iOS 经 SharedKit 消费）。
 *
 * 纯 kind 枚举（9 值）——role 由消息级 [ChatMessage.role] 独立表达，枚举不带
 * USER_/AGENT_ 前缀变体；[IMAGE_TEXT] 保留独立 kind：图文混排气泡布局需要，role 恒 user。
 *
 * 消息语义枚举（渲染分支用）；part 级 4+1 分类线分类法住在 parts 层（15 值，含
 * `data_cleanup_report` / `data_cleanup_plan`）（[MessagePart] serialName）。Room `type` 列写的是
 * wire 字符串（part 鉴别值口径），不经本枚举——枚举仅在 UI 投影（toUiModel / iOS `uiTypeOf`）
 * 与渲染分支消费。
 */
enum class ChatMessageType {
    TEXT,
    IMAGE,
    IMAGE_TEXT,
    EDIT_RESULT,
    CHART,
    HTML_CARD,
    TASK_CARD,
    OPTIMIZE_CANDIDATES,
    OPENUI_CARD,
}
