package com.mamba.picme.agent.core.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.PageContext
import com.mamba.picme.agent.core.runtime.state.SceneManager
import com.mamba.picme.data.IosModelDownloadBridge
import kotlinx.coroutines.CancellationException

class IosModelDownloadCapability(
    private val bridge: IosModelDownloadBridge?,
) : BaseCapability() {
    override val name: String = "ios_model_download"
    override val description: String = "启动指定模型或全部必需模型的下载任务"

    override fun activeScenes(): List<SceneManager.Scene> = listOf(SceneManager.Scene.CHAT)

    override fun supportedCommands(): List<String> = listOf(COMMAND_DOWNLOAD_MODEL)

    override fun isAvailable(): Boolean = bridge != null

    override suspend fun execute(
        command: AgentCommand,
        context: AgentContext,
        pageContext: PageContext?,
    ): Result<AgentAction> = try {
        when (command) {
            is AgentCommand.DownloadModel -> handleDownload(command)
            else -> Result.success(
                AgentAction.Error(
                    command.commandId,
                    AgentErrorCode.METHOD_NOT_FOUND,
                    "IosModelDownloadCapability 不支持此命令",
                )
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.success(
            AgentAction.Error(
                command.commandId,
                AgentErrorCode.INTERNAL_ERROR,
                "模型下载任务启动失败：${e.message ?: "未知错误"}",
            )
        )
    }

    private fun handleDownload(command: AgentCommand.DownloadModel): Result<AgentAction> {
        val downloader = bridge ?: return Result.success(
            AgentAction.Error(
                command.commandId,
                AgentErrorCode.CAPABILITY_UNAVAILABLE,
                "模型下载暂不可用",
            )
        )
        val accepted = if (command.modelId.isBlank()) {
            downloader.downloadAllRequired() >= 0
        } else {
            downloader.downloadModel(command.modelId)
        }
        return if (accepted) {
            Result.success(AgentAction.Success(commandId = command.commandId, command = command))
        } else {
            Result.success(
                AgentAction.Error(
                    command.commandId,
                    AgentErrorCode.INVALID_PARAMS,
                    "未知模型 ID：${command.modelId}",
                )
            )
        }
    }

    private companion object {
        const val COMMAND_DOWNLOAD_MODEL = "download_model"
    }
}
