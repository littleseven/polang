package com.mamba.picme.features.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.remote.config.AgentRuntimeModelTarget
import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.agent.core.remote.config.RemoteModelConfigs
import com.mamba.picme.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RemoteModelSelectionRepositoryTest {

    @Test
    fun `persists independent runtime overrides`() = runTest {
        val repository = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        val a = config("a")
        val b = config("b")
        repository.updateAiAgentRemoteModelConfigs(RemoteModelConfigs.toJson(RemoteModelConfigs(listOf(a, b))))
        repository.updateAiAgentSelectedRemoteModel(a.uniqueKey)
        repository.updateLocalAgentModelOverride(b.uniqueKey)
        repository.updateCloudAgentModelOverride(b.uniqueKey)

        assertEquals(b.uniqueKey, repository.localAgentModelOverrideFlow.first())
        assertEquals(b.uniqueKey, repository.cloudAgentModelOverrideFlow.first())
        assertEquals("b", repository.resolveAgentModel(AgentRuntimeModelTarget.LOCAL)?.modelId)
        assertEquals("b", repository.resolveAgentModel(AgentRuntimeModelTarget.CLOUD)?.modelId)
    }

    @Test
    fun `local only plan is blocked from cloud`() = runTest {
        val repository = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        val plan = config("plan", cloudAllowed = false)
        repository.updateAiAgentRemoteModelConfigs(RemoteModelConfigs.toJson(RemoteModelConfigs(listOf(plan))))
        repository.updateAiAgentSelectedRemoteModel(plan.uniqueKey)
        repository.updateCloudAgentModelOverride(plan.uniqueKey)

        assertEquals("plan", repository.resolveAgentModel(AgentRuntimeModelTarget.LOCAL)?.modelId)
        assertNull(repository.resolveAgentModel(AgentRuntimeModelTarget.CLOUD))
    }

    private fun config(id: String, cloudAllowed: Boolean = true) = RemoteModelConfig(
        modelId = id,
        providerId = "provider",
        baseUrl = "https://example.com/v1/",
        apiKey = "key",
        cloudAgentAllowed = cloudAllowed,
    )
}
