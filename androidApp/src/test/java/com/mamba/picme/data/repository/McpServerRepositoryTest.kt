package com.mamba.picme.data.repository

import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class McpServerRepositoryTest {
    @Test
    fun upsertAndRemoveRoundTripThroughDataStore() = runTest {
        val repository = McpServerRepository(UserPreferencesRepository(ApplicationProvider.getApplicationContext()))
        val config = McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp")

        repository.upsert(config)
        assertEquals(listOf(config), repository.configs.first())
        repository.upsert(config.copy(enabled = false))
        assertEquals(false, repository.configs.first().single().enabled)
        repository.remove(config.id)
        assertEquals(emptyList<McpServerConfig>(), repository.configs.first())
    }
}
