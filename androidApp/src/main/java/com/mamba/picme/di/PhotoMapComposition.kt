package com.mamba.picme.di

import ai.koog.agents.core.tools.ToolBase
import com.mamba.picme.features.chat.mcp.PhotoMapKoogTool

object PhotoMapComposition {
    fun tool(container: AppContainer): ToolBase<*, *> = PhotoMapKoogTool(
        source = container.photoMapRepository,
        artifacts = container.mcpAppArtifactRepository,
    )
}
