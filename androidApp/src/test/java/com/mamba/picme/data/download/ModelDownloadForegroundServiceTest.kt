package com.mamba.picme.data.download

import android.app.Application
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.PoLangApplication
import com.mamba.picme.di.AppContainer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.lang.reflect.Proxy
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService

@Implements(ModelDownloadForegroundService::class)
class RejectingForegroundShadow : ShadowService() {
    @Implementation
    override fun startForeground(id: Int, notification: Notification) {
        throw SecurityException("Foreground start rejected")
    }

    @Implementation
    override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
        throw SecurityException("Foreground start rejected")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [RejectingForegroundShadow::class])
class ModelDownloadForegroundServiceTest {

    @Test
    fun `foreground start failure keeps manager available for command and cleanup`() {
        val downloadManager = mockk<LlmModelDownloadManager>(relaxUnitFun = true) {
            every { snapshotDownloadingStates() } returns emptyList()
        }
        val container = mockk<AppContainer> {
            every { llmModelDownloadManager } returns downloadManager
        }
        val application = mockk<PoLangApplication>(relaxed = true) {
            every { this@mockk.container } returns container
        }
        val service = ModelDownloadForegroundService()
        attach(service, application, activityManagerStub())

        service.onCreate()
        service.onStartCommand(Intent(ModelDownloadForegroundService.ACTION_START_OR_UPDATE), 0, 1)
        service.onDestroy()

        verify(exactly = 1) { downloadManager.snapshotDownloadingStates() }
        verify(exactly = 1) { downloadManager.onServiceStopped() }
    }

    private fun attach(
        service: Service,
        application: Application,
        activityManager: Any,
    ) {
        Service::class.java.getDeclaredMethod(
            "attach",
            Context::class.java,
            Class.forName("android.app.ActivityThread"),
            String::class.java,
            IBinder::class.java,
            Application::class.java,
            Any::class.java,
        ).apply {
            isAccessible = true
        }.invoke(
            service,
            ApplicationProvider.getApplicationContext(),
            null,
            service.javaClass.name,
            null,
            application,
            activityManager,
        )
    }

    private fun activityManagerStub(): Any {
        val interfaceClass = Class.forName("android.app.IActivityManager")
        return Proxy.newProxyInstance(
            interfaceClass.classLoader,
            arrayOf(interfaceClass),
        ) { _, method, _ ->
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                else -> null
            }
        }
    }
}
