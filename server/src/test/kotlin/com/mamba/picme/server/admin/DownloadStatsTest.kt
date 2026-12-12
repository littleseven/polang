package com.mamba.picme.server.admin

import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.TelemetryEvents
import com.mamba.picme.server.routes.TELEMETRY_TYPE_GALLERY_SCAN
import com.mamba.picme.server.routes.TELEMETRY_TYPE_MODELS_READY
import com.mamba.picme.server.routes.TELEMETRY_TYPE_MODEL_DOWNLOAD
import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStatsTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `parseModelDownloadEvent parses full, defaulted, and rejects malformed payloads`() {
        val full = parseModelDownloadEvent(
            """{"modelId":"florence2_base","outcome":"failed","errorClass":"integrity",""" +
                """"bytes":278936295,"durationMs":61000,"networkType":"wifi","region":"CN",""" +
                """"appVersion":"0.9.52","channel":"release","source":"modelscope"}""",
        )!!
        assertEquals("florence2_base", full.modelId)
        assertEquals("failed", full.outcome)
        assertEquals("integrity", full.errorClass)
        assertEquals(278936295L, full.bytes)
        assertEquals("modelscope", full.source)

        val minimal = parseModelDownloadEvent("""{"modelId":"m","outcome":"completed"}""")!!
        assertEquals("unknown", minimal.region)
        assertEquals("other", minimal.networkType)
        assertNull(minimal.errorClass)
        assertNull(minimal.source)

        listOf(null, "", "not json", """{"outcome":"completed"}""", """{"modelId":"x"}""").forEach { bad ->
            assertNull("应返回 null: $bad", parseModelDownloadEvent(bad))
        }
    }

    @Test
    fun `modelDownloadStats and modelDownloadStatsByModel compute rates, duration, speed, and sources`() = runBlocking {
        TestDb.init(TelemetryEvents)
        insert(now, """{"modelId":"a","outcome":"completed","bytes":104857600,"durationMs":50000,"region":"CN","source":"modelscope"}""")
        insert(now, """{"modelId":"a","outcome":"completed","bytes":209715200,"durationMs":100000,"region":"CN","source":"hf-mirror"}""")
        insert(now, """{"modelId":"a","outcome":"failed","errorClass":"integrity","region":"CN"}""")
        insert(now, """{"modelId":"b","outcome":"cancelled","region":"CN"}""")
        insert(now, """{"modelId":"a","outcome":"failed","errorClass":"http","region":"US"}""")
        insert(now - 40L * 86_400_000, """{"modelId":"a","outcome":"completed","region":"CN"}""")
        insert(now, """{"foo":1}""", type = "other_event")

        val byRegion = AdminQueries.modelDownloadStats(days = 30, now = now)
        assertEquals(2, byRegion.size)
        val cn = byRegion.first { it.region == "CN" }
        assertEquals(2L, cn.completed)
        assertEquals(1L, cn.failed)
        assertEquals(1L, cn.cancelled)
        assertEquals(1L, cn.integrityFailed)
        assertEquals(2.0 / 3.0, cn.successRate, 0.0001)
        assertEquals(2048.0, cn.avgSpeedKbps, 1.0)

        val byModel = AdminQueries.modelDownloadStatsByModel(days = 30, now = now)
        assertEquals(listOf("a" to "CN", "a" to "US", "b" to "CN"), byModel.map { it.modelId to it.region })
        assertEquals(75000L, byModel[0].avgDurationMs)
        assertEquals(209715200L, byModel[0].sizeBytes)
        assertEquals(listOf("hf-mirror", "modelscope"), byModel[0].sources)
        assertEquals(emptyList<String>(), byModel[2].sources)
    }

    @Test
    fun `telemetryFunnel and telemetryFunnelDrill compute stage conversions and dropped devices`() = runBlocking {
        TestDb.init(TelemetryEvents)
        insert(now, """{"modelId":"a","outcome":"completed","region":"CN","appVersion":"0.9.53"}""", type = TELEMETRY_TYPE_MODEL_DOWNLOAD, deviceId = "dev-1")
        insert(now, """{"requiredCount":7}""", type = TELEMETRY_TYPE_MODELS_READY, deviceId = "dev-1")
        insert(now, """{"phase":"started","total":500}""", type = TELEMETRY_TYPE_GALLERY_SCAN, deviceId = "dev-1")
        insert(now, """{"phase":"completed","processed":500,"total":500}""", type = TELEMETRY_TYPE_GALLERY_SCAN, deviceId = "dev-1")
        insert(now - 1000, """{"modelId":"a","outcome":"failed","region":"US","appVersion":"0.9.52"}""", type = TELEMETRY_TYPE_MODEL_DOWNLOAD, deviceId = "dev-2")
        insert(now, """{"modelId":"b","outcome":"completed","region":"CN","appVersion":"0.9.53"}""", type = TELEMETRY_TYPE_MODEL_DOWNLOAD, deviceId = "dev-3")
        insert(now, """{"requiredCount":7}""", type = TELEMETRY_TYPE_MODELS_READY, deviceId = "dev-3")
        insert(now, """{"modelId":"a","outcome":"completed"}""", type = TELEMETRY_TYPE_MODEL_DOWNLOAD) // no deviceId ignored

        val funnel = AdminQueries.telemetryFunnel()
        assertEquals(listOf(3L, 2L, 1L, 1L), funnel.map { it.devices })
        assertEquals(2.0 / 3.0, funnel[1].conversionFromPrev!!, 0.0001)

        val drill = AdminQueries.telemetryFunnelDrill("ready")!!
        assertEquals(3L, drill.reachedPrev)
        assertEquals(2L, drill.reachedThis)
        assertEquals(1, drill.devices.size)
        assertEquals("US", drill.devices[0].region)
        assertFalse(drill.devicesTruncated)

        val firstStage = AdminQueries.telemetryFunnelDrill("download")!!
        assertNull(firstStage.prevStage)
        assertEquals(3L, firstStage.reachedThis)
        assertNull(AdminQueries.telemetryFunnelDrill("bogus"))
    }

    @Test
    fun `downloadStatsPage and funnelDrillPage render funnel, tables, and empty states`() {
        val drill = FunnelDrillRow(
            "ready", "必备模型就绪", "download", "开始下载模型", 3, 2,
            listOf(FunnelDrillRegionRow("CN", 2, 2), FunnelDrillRegionRow("US", 1, 0)),
            listOf(FunnelDrillDeviceRow("dev-12••••3456", "US", listOf("qwen3_vl_2b"), "0.9.52", 1_700_000_000_000L)),
            devicesTruncated = false,
        )
        val drillHtml = AdminViews.funnelDrillPage(drill, days = 30)
        assertTrue(drillHtml.contains("66.7%") && drillHtml.contains("流失设备清单") && drillHtml.contains("dev-12••••3456"))
        val firstHtml = AdminViews.funnelDrillPage(drill.copy(stage = "download", prevStage = null, prevLabel = null, reachedThis = 3), days = 30)
        assertTrue(firstHtml.contains("到达设备清单"))

        val statsHtml = AdminViews.downloadStatsPage(
            listOf(DownloadRegionStatRow("CN", 9, 1, 2, 1, 2048.0)),
            listOf(DownloadModelStatRow("qwen3_vl_2b", "CN", 8, 1, 0, 61000, 2048.0, 209715200, listOf("modelscope"))),
            listOf(FunnelRow("download", "开始下载模型", 100, null), FunnelRow("ready", "必备模型就绪", 60, 0.6)),
            days = 30,
        )
        assertTrue(statsHtml.contains("funnel-fill") && statsHtml.contains("/admin/telemetry/downloads/funnel/ready?days=30") && statsHtml.contains("200.00 MB"))
        val empty = AdminViews.downloadStatsPage(emptyList(), emptyList(), emptyList(), days = 30)
        assertTrue(empty.contains("暂无下载遥测数据") && empty.contains("暂无分模型数据"))
    }

    private fun insert(at: Long, payload: String, type: String = TELEMETRY_TYPE_MODEL_DOWNLOAD, deviceId: String? = null) {
        transaction(Db.instance) {
            TelemetryEvents.insert {
                it[TelemetryEvents.type] = type
                it[payloadJson] = payload
                it[TelemetryEvents.deviceId] = deviceId
                it[createdAt] = at
            }
        }
    }
}
