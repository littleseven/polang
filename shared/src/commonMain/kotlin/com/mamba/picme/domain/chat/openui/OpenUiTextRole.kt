package com.mamba.picme.domain.chat.openui

/**
 * OpenUI 文本语义层级——LLM 只声明意图层级，端侧映射 Design Token（PARITY）。
 */
enum class OpenUiTextRole {
    /** 卡片主标题（最大字号） */
    HEADLINE,

    /** 区块副标题 */
    SUBHEAD,

    /** 正文内容 */
    BODY,

    /** 辅助说明/脚注 */
    CAPTION,

    /** 独立统计大数字 */
    DISPLAY,
}
