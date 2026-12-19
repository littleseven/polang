package com.mamba.picme.agent.core.inference.remote.tool

import ai.koog.agents.core.tools.annotations.LLMDescription
import com.mamba.picme.agent.core.inference.remote.react.RemoteReActAgentConfig
import org.junit.Assert.assertFalse
import org.junit.Test

class CameraNavigationContractRemovalTest {

    @Test
    fun chatNavigationDescriptionsDoNotAdvertiseCamera() {
        val method = ChatToolService::class.java.getDeclaredMethod(
            "navigateTo",
            String::class.java,
            kotlin.coroutines.Continuation::class.java,
        )
        val methodDescription = method.getAnnotation(LLMDescription::class.java)?.value.orEmpty()
        val parameterDescription = method.parameters
            .firstOrNull { it.name == "destination" }
            ?.getAnnotation(LLMDescription::class.java)
            ?.value
            .orEmpty()

        assertFalse(methodDescription.contains("camera"))
        assertFalse(parameterDescription.contains("camera"))
    }

    @Test
    fun remoteImPromptDoesNotInvokeUnavailableCameraTools() {
        val prompt = RemoteReActAgentConfig.DEFAULT_SYSTEM_PROMPT
        val unavailableContracts = listOf(
            "capture():",
            "flip_camera():",
            "switch_filter(filter):",
            "navigate_to(destination=\"camera\")",
            "navigate_to(camera)",
        )

        unavailableContracts.forEach { contract ->
            assertFalse("Remote IM prompt still exposes $contract", prompt.contains(contract))
        }
    }
}
