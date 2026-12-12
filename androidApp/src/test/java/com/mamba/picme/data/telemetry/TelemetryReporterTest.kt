package com.mamba.picme.data.telemetry

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.remote.picme.TelemetrySender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TelemetryReporterTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var bufferFile: File

    @Before
    fun setUp() {
        bufferFile = File(context.cacheDir, "test-telemetry/${System.nanoTime()}/pending.jsonl")
        context.getSharedPreferences("telemetry_flags", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private class FakeSender(var succeed: Boolean = true) : TelemetrySender {
        val sentBatches = mutableListOf<Pair<List<String>, String>>()
        override suspend fun send(eventLines: List<String>, deviceId: String): Result<Unit> {
            sentBatches.add(eventLines to deviceId)
            return if (succeed) Result.success(Unit) else Result.failure(RuntimeException("boom"))
        }
    }

    private fun reporter(
        sender: TelemetrySender,
        deviceId: String? = "dev-test",
        networkAvailable: Boolean = true,
    ) = TelemetryReporter(
        appContext = context,
        deviceIdProvider = { deviceId },
        appVersion = "0.9.52",
        channel = "debug",
        client = sender,
        buffer = TelemetryEventBuffer(bufferFile),
        scope = CoroutineScope(Dispatchers.IO),
        networkTypeProvider = { "wifi" },
        networkAvailableProvider = { networkAvailable },
        regionProvider = { "CN" },
        timeZoneProvider = { "Asia/Shanghai" },
    )

    @Test
    fun `buffer enforces capacity and prefix removal, and reporter builds model-failed and one-shot models-ready events`() {
        val buffer = TelemetryEventBuffer(bufferFile, maxEvents = 3)
        repeat(5) { buffer.append("""{"n":$it}""") }
        assertEquals(3, buffer.readAll().size)
        assertTrue(buffer.readAll().first().contains("\"n\":2"))
        buffer.removeFirst(2)
        assertEquals(listOf("""{"n":4}"""), buffer.readAll())
        buffer.removeFirst(99)
        assertTrue(!bufferFile.exists())

        val offline = reporter(FakeSender(), networkAvailable = false)
        offline.reportModelFailed("florence2_base", bytes = 278936295, durationMs = 61000, errorClass = "integrity", resumed = false, source = "modelscope")
        offline.reportModelsReadyOnce(7)
        offline.reportModelsReadyOnce(7)

        val lines = TelemetryEventBuffer(bufferFile).readAll()
        assertEquals(2, lines.size)
        val failEvent = JSONObject(lines[0])
        assertEquals(TelemetryReporter.EVENT_TYPE_MODEL_DOWNLOAD, failEvent.getString("type"))
        val payload = failEvent.getJSONObject("payload")
        assertEquals("florence2_base", payload.getString("modelId"))
        assertEquals("failed", payload.getString("outcome"))
        assertEquals("integrity", payload.getString("errorClass"))
        assertEquals("CN", payload.getString("region"))
        assertEquals(TelemetryReporter.EVENT_TYPE_MODELS_READY, JSONObject(lines[1]).getString("type"))
    }

    @Test
    fun `flushPending clears buffer only on success and retains on offline, failure, or missing or blank deviceId`() = runBlocking {
        val sender = FakeSender(succeed = true)
        val offline = reporter(sender, networkAvailable = false)
        offline.reportModelCompleted("m", bytes = 100, durationMs = 10, resumed = false, source = "modelscope")

        offline.flushPending()
        assertEquals(0, sender.sentBatches.size)
        assertEquals(1, TelemetryEventBuffer(bufferFile).readAll().size)

        reporter(sender, deviceId = null).flushPending()
        reporter(sender, deviceId = "  ").flushPending()
        assertEquals(0, sender.sentBatches.size)
        assertEquals(1, TelemetryEventBuffer(bufferFile).readAll().size)

        val failing = FakeSender(succeed = false)
        reporter(failing).flushPending()
        assertEquals(1, failing.sentBatches.size)
        assertEquals(1, TelemetryEventBuffer(bufferFile).readAll().size)

        reporter(sender).flushPending()
        assertEquals(1, sender.sentBatches.size)
        assertEquals("dev-test", sender.sentBatches.first().second)
        assertEquals(0, TelemetryEventBuffer(bufferFile).readAll().size)
    }
}
