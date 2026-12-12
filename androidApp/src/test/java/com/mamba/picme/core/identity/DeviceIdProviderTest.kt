package com.mamba.picme.core.identity

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeviceIdProviderTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun clearAndroidId() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "")
    }

    @Test
    fun `returns valid ANDROID_ID or falls back to stable persisted uuid on blank or known-bad id`() = runBlocking {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "abc123def456")
        assertEquals("abc123def456", DeviceIdProvider(context).get())

        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "9774d56d682e549c")
        val badFallback = DeviceIdProvider(context).get()
        assertTrue(badFallback.startsWith("uuid-"))

        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "")
        val p1 = DeviceIdProvider(context)
        val first = p1.get()
        assertTrue(first.startsWith("uuid-"))
        assertEquals(first, p1.get())
        assertEquals(first, DeviceIdProvider(context).get())
    }
}
