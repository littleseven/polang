package com.mamba.picme.data.local

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FileByokCatalogCacheStoreTest {
    @Test
    fun `writes and restores opaque catalog snapshot`() = runTest {
        val store = FileByokCatalogCacheStore(ApplicationProvider.getApplicationContext<Context>())
        store.write("{\"catalog\":true}")
        assertEquals("{\"catalog\":true}", store.read())
    }
}
