package com.mamba.picme.agent.core.intent

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

/** 端侧专属请求的判定（AI 清理在云端 Agent 会话里不可用 → 清理类说法一律走本地循环）。 */
class ChatLocalOnlyRequestsTest {

    @Test
    fun `cleanup requests stay on device even when the cloud agent is enabled`() {
        listOf(
            "帮我清理相册",
            "相册太乱了，整理相册",
            "手机空间不够了",
            "帮我腾出空间",
            "释放空间",
            "空间满了，怎么办",
        ).forEach { text -> assertTrue(ChatLocalOnlyRequests.isLocalOnly(text), "应判为端侧处理：$text") }
    }

    @Test
    fun `other requests are not intercepted`() {
        listOf(
            "找一下去年夏天的照片",
            "给我一份相册健康报告",
            "有多少张照片",
            "把这张图调亮一点",
            "今天天气怎么样",
            "",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isLocalOnly(text), "不应拦截：$text") }
    }
}
