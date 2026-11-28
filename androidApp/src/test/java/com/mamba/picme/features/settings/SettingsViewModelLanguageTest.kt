package com.mamba.picme.features.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.download.LlmModelDownloadManager
import com.mamba.picme.data.download.ModelMarketData
import com.mamba.picme.data.preferences.UserPreferencesRepository
import com.mamba.picme.domain.model.AppLanguage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsViewModelLanguageTest {

    @Test
    fun appLanguageStartsWithPersistedValue() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = UserPreferencesRepository(context)
        repository.updateAppLanguage(AppLanguage.ENGLISH)
        val downloadManager = mockk<LlmModelDownloadManager>(relaxed = true)
        every { downloadManager.downloadStates } returns MutableStateFlow(emptyMap())
        coEvery { downloadManager.loadMarketData() } returns ModelMarketData(emptyList(), emptyMap())
        coEvery { downloadManager.getDownloadedModels() } returns emptyList()

        val viewModel = SettingsViewModel(repository, downloadManager, context)

        assertEquals(AppLanguage.ENGLISH, viewModel.appLanguage.value)
    }
}
