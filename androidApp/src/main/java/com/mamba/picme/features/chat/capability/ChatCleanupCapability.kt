@file:Suppress("TooGenericExceptionCaught") // 通用兜底：catch(Exception) 转 Error action，已记录日志
package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.capability.BaseCapability
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.PageContext
import com.mamba.picme.agent.core.runtime.state.SceneManager
import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.cleanup.ChatCleanupGateway
import com.mamba.picme.domain.cleanup.CleanupToolOutcomeTexts
import com.mamba.picme.domain.cleanup.CleanupToolResult
import kotlin.coroutines.cancellation.CancellationException

/**
 * Chat 场景 AI 清理 Capability（Agent 清理 spec §10）：把三个工具命令交给 [ChatCleanupGateway]。
 * 构造注入（容器装配），直接持有执行面——它是应用级对象，不像 `ChatViewModel` delegate 那样
 * 绑着页面生命周期，所以不用 WeakReference。方案卡由执行面直接写进会话
 * （`context.memorySessionId` = 当轮聊天会话）。
 */
class ChatCleanupCapability(private val tools: ChatCleanupGateway) : BaseCapability() {

    override val name: String = "chat_cleanup"
    override val description: String = "AI 清理：生成清理方案、续跑已批准的方案、查询存储空间叙事"

    override fun activeScenes(): List<SceneManager.Scene> = listOf(SceneManager.Scene.CHAT)

    override fun supportedCommands(): List<String> = listOf(METHOD_PREPARE, METHOD_EXECUTE, METHOD_STORY)

    override fun getCommandDescription(command: String): String = when (command) {
        METHOD_PREPARE -> "生成（或复用 30 分钟内的）AI 清理方案并把方案卡插入聊天。不删除任何照片。"
        METHOD_EXECUTE -> "续跑已批准 / 被中断的清理方案。参数: plan_id（空串 = 最近一份未结束的方案；被停止的方案要先向用户确认，确认后带 plan_id）"
        METHOD_STORY -> "查询存储空间叙事（照片 / 视频 / 截图占用、来源账本、预计可释放）"
        else -> "未知命令"
    }

    override suspend fun execute(
        command: AgentCommand,
        context: AgentContext,
        pageContext: PageContext?
    ): Result<AgentAction> {
        val action: AgentAction = try {
            dispatch(command, context, tools)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "Cleanup tool failed", e)
            AgentAction.Error(
                commandId = command.commandId,
                errorCode = AgentErrorCode.INTERNAL_ERROR,
                // 错误观察会进 LLM 上下文：只带异常类名，不带原始 message（可能含 content:// uri，[PRIVACY]）
                message = CleanupToolOutcomeTexts.failed("AI 清理", e),
            )
        }
        return Result.success(action)
    }

    private suspend fun dispatch(
        command: AgentCommand,
        context: AgentContext,
        tools: ChatCleanupGateway,
    ): AgentAction {
        val result = when (command) {
            is AgentCommand.PrepareCleanupPlan -> tools.prepare(context.memorySessionId)
            is AgentCommand.ExecuteCleanupPlan -> tools.execute(command.planId, context.memorySessionId)
            is AgentCommand.GetStorageStory -> tools.storageStory()
            else -> return AgentAction.Error(
                commandId = command.commandId,
                errorCode = AgentErrorCode.METHOD_NOT_FOUND,
                message = "ChatCleanupCapability 不支持此命令",
            )
        }
        return when (result) {
            is CleanupToolResult.Reply -> AgentAction.TextReply(commandId = command.commandId, message = result.text)
            is CleanupToolResult.Failure -> AgentAction.Error(
                commandId = command.commandId,
                errorCode = AgentErrorCode.INTERNAL_ERROR,
                message = result.message,
            )
        }
    }

    companion object {
        const val METHOD_PREPARE = "prepare_cleanup_plan"
        const val METHOD_EXECUTE = "execute_cleanup_plan"
        const val METHOD_STORY = "get_storage_story"
        private const val TAG = "ChatCleanupCapability"
    }
}
