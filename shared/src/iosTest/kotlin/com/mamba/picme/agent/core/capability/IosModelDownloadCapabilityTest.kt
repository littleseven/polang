package com.mamba.picme.agent.core.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.data.IosModelDownloadBridge
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private class FakeModelDownloadBridge : IosModelDownloadBridge {
    val downloadedIds = mutableListOf<String>()
    var requiredDownloadCount = 0
    var acceptedIds = setOf("face-det-retina500m-mnn")

    override fun downloadModel(modelId: String): Boolean {
        if (modelId !in acceptedIds) return false
        downloadedIds += modelId
        return true
    }

    override fun downloadAllRequired(): Int {
        requiredDownloadCount += 1
        return 2
    }
}

class IosModelDownloadCapabilityTest {
    private val context = AgentContext(scene = AgentScene.CHAT)

    @Test
    fun `blank model id downloads all required models`() = runTest {
        val bridge = FakeModelDownloadBridge()

        val result = IosModelDownloadCapability(bridge).execute(
            AgentCommand.DownloadModel(modelId = " "), context, null)

        assertIs<AgentAction.Success>(result.getOrThrow())
        assertEquals(1, bridge.requiredDownloadCount)
        assertEquals(emptyList(), bridge.downloadedIds)
    }

    @Test
    fun `explicit model id starts its download task`() = runTest {
        val bridge = FakeModelDownloadBridge()

        val result = IosModelDownloadCapability(bridge).execute(
            AgentCommand.DownloadModel(modelId = "face-det-retina500m-mnn"), context, null)

        assertIs<AgentAction.Success>(result.getOrThrow())
        assertEquals(listOf("face-det-retina500m-mnn"), bridge.downloadedIds)
        assertEquals(0, bridge.requiredDownloadCount)
    }

    @Test
    fun `unknown model id returns invalid params`() = runTest {
        val result = IosModelDownloadCapability(FakeModelDownloadBridge()).execute(
            AgentCommand.DownloadModel(modelId = "unknown"), context, null)

        val error = assertIs<AgentAction.Error>(result.getOrThrow())
        assertEquals(AgentErrorCode.INVALID_PARAMS, error.errorCode)
    }
}
