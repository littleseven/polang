package com.mamba.picme.features.debug.pexels

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PexelsKeyStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun cleanUp() {
        PexelsKeyStore(context).clear()
    }

    @Test
    fun `keyStore handles absent trimmed blank and cleared keys`() {
        val store = PexelsKeyStore(context)
        assertNull(store.getKey())

        store.saveKey("  abc123  ")
        assertEquals("abc123", PexelsKeyStore(context).getKey())

        store.saveKey("   ")
        assertNull(PexelsKeyStore(context).getKey())

        store.saveKey("abc123")
        store.clear()
        assertNull(store.getKey())
    }
}
