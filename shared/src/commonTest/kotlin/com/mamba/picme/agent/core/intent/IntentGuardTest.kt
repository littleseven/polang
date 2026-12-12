package com.mamba.picme.agent.core.intent

import com.mamba.picme.agent.core.model.command.AgentCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * [IntentGuard] 单测：锁死导航守卫规则的判定边界。
 */
class IntentGuardTest {

    @Test
    fun `isExplicitNavigationRequest distinguishes explicit from fuzzy phrases`() {
        listOf("去相机", "打开设置", "返回", "上一页", "帮我打开相机", "去 相机").forEach { phrase ->
            assertTrue(IntentGuard.isExplicitNavigationRequest(phrase), "应放行: $phrase")
        }
        listOf("我想看看相册", "想去拍照", "", "   ").forEach { phrase ->
            assertFalse(IntentGuard.isExplicitNavigationRequest(phrase), "应拦截: $phrase")
        }
    }

    @Test
    fun `sanitizeNavigationCommands replaces only fuzzy navigation commands`() {
        val navCommands = listOf(AgentCommand.NavigateTo(destination = "camera"))
        assertEquals(navCommands, IntentGuard.sanitizeNavigationCommands(navCommands, "去相机", BLOCKED))

        val fuzzyNav = listOf(AgentCommand.NavigateTo(destination = "gallery"), AgentCommand.GoBack())
        val sanitized = IntentGuard.sanitizeNavigationCommands(fuzzyNav, "我想看看相册", BLOCKED)
        assertEquals(2, sanitized.size)
        sanitized.forEach { command ->
            assertEquals(BLOCKED, assertIs<AgentCommand.TextReply>(command).message)
        }

        val textOnly = listOf(AgentCommand.TextReply(message = "你好"))
        assertEquals(textOnly, IntentGuard.sanitizeNavigationCommands(textOnly, "我想看看相册", BLOCKED))
        assertEquals(emptyList(), IntentGuard.sanitizeNavigationCommands(emptyList(), "去相机", BLOCKED))
    }

    private companion object {
        const val BLOCKED = "已在聊天页，未执行跳转"
    }
}
