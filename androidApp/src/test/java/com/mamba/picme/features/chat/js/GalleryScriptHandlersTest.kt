package com.mamba.picme.features.chat.js

import com.mamba.picme.agent.core.js.JsBridge
import com.mamba.picme.agent.core.js.JsBridgeException
import com.mamba.picme.agent.core.js.JsCallback
import com.mamba.picme.agent.core.js.JsEngine
import com.mamba.picme.agent.core.js.JsRuntime
import com.mamba.picme.agent.core.js.JsValue
import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.local.entity.TagScanPass
import com.mamba.picme.domain.tag.ControlledVocab
import com.mamba.picme.domain.tag.scan.ScanSessionState
import com.mamba.picme.domain.tag.scan.TagScanSessionProgress
import com.mamba.picme.domain.usecase.GetGallerySummaryUseCase
import com.mamba.picme.domain.usecase.QueryGalleryMediaUseCase
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GalleryScriptHandlersTest {

    private class FakeEngine : JsEngine {
        lateinit var bridge: JsBridge
        override fun eval(script: String): JsValue = JsValue.Null
        override fun callFunction(name: String, vararg args: JsValue): JsValue = JsValue.Null
        override fun installBridge(bridge: JsBridge) {
            this.bridge = bridge
        }
    }

    private data class Fixture(
        val runtime: JsRuntime,
        val bridge: JsBridge,
        val personDao: PersonDao,
        val queryGalleryMediaUseCase: QueryGalleryMediaUseCase,
        val scanProgressHolder: ScanProgressHolder,
    )

    private class ScanProgressHolder {
        var snapshot: TagScanSessionProgress? = null
    }

    private fun newFixture(scope: CoroutineScope): Fixture {
        val engine = FakeEngine()
        val runtime = JsRuntime(engine = engine, scope = scope)
        val personDao = mockk<PersonDao>()
        val queryGalleryMediaUseCase = mockk<QueryGalleryMediaUseCase>()
        val scanProgressHolder = ScanProgressHolder()
        registerGalleryHandlers(
            runtime = runtime,
            getGallerySummaryUseCase = mockk<GetGallerySummaryUseCase>(),
            queryGalleryMediaUseCase = queryGalleryMediaUseCase,
            personDao = personDao,
            controlledVocab = ControlledVocab(scene = listOf("户外"), objects = listOf("猫")),
            scanProgressProvider = { scanProgressHolder.snapshot },
        )
        return Fixture(runtime, engine.bridge, personDao, queryGalleryMediaUseCase, scanProgressHolder)
    }

    private suspend fun JsBridge.callAsync(name: String, args: JsValue): JsValue? {
        val deferred = CompletableDeferred<JsValue?>()
        dispatchAsync(name, args, JsCallback { _, res -> deferred.complete(res) })
        return deferred.await()
    }

    @Test
    fun `registers all 17 handlers enforces async-only and guides Chart direct call`() = runTest {
        val f = newFixture(this)
        val expected = setOf(
            "gallery.summary", "gallery.query", "gallery.tags", "gallery.timeline",
            "gallery.intersect", "gallery.stats_by_tag", "gallery.stats_by_city",
            "media.meta", "media.batch_meta",
            "face.cluster", "tag.audit", "tag.scan_status",
            "Chart.echarts", "Chart.bar", "Chart.line", "Chart.pie", "Chart.timeline",
        )
        assertTrue(f.runtime.handlerNames().containsAll(expected))

        try {
            f.bridge.dispatchSync("gallery.summary", JsValue.Null)
            fail("expected JsBridgeException")
        } catch (e: JsBridgeException) {
            assertEquals(JsBridgeException.HANDLER_NOT_ASYNC_CALLABLE, e.errorCode)
        }

        val deferred = CompletableDeferred<Pair<String?, JsValue?>>()
        f.bridge.dispatchAsync("Chart.echarts", JsValue.Null, JsCallback { err, res ->
            deferred.complete(err?.let { (it as? JsValue.Str)?.value } to res)
        })
        val (err, res) = deferred.await()
        assertEquals(null, res)
        assertTrue(err!!.contains("不是 bridge handler") && err.contains("Chart.echarts(cfg)"))
        f.runtime.close()
    }

    @Test
    fun `face_cluster returns stats selfName outside topN and caps topN at 50`() = runTest {
        val f = newFixture(this)
        coEvery { f.personDao.getPersonCount() } returns 4
        coEvery { f.personDao.getNamedPersonCount() } returns 2
        coEvery { f.personDao.getAllEmbeddingCount() } returns 120
        coEvery { f.personDao.getUnassignedEmbeddingCount() } returns 30
        coEvery { f.personDao.getAllPersons() } returns listOf(
            PersonEntity(personId = 1, name = "小明", coverMediaId = 42, faceCount = 50),
            PersonEntity(personId = 2, name = "测试用户", coverMediaId = null, faceCount = 10, isSelf = true),
        )

        val res = f.bridge.callAsync("face.cluster", JsValue.Obj(linkedMapOf("topN" to JsValue.Num(1.0)))) as JsValue.Obj
        val e = res.entries
        assertEquals(4.0, (e["clusterCount"] as JsValue.Num).value, 0.0)
        assertEquals(2.0, (e["namedCount"] as JsValue.Num).value, 0.0)
        assertEquals(120.0, (e["totalEmbeddings"] as JsValue.Num).value, 0.0)
        assertEquals(30.0, (e["unassignedEmbeddings"] as JsValue.Num).value, 0.0)
        assertEquals("测试用户", (e["selfName"] as JsValue.Str).value)
        assertEquals(1, (e["topPersons"] as JsValue.Arr).items.size)

        coEvery { f.personDao.getAllPersons() } returns (1..60).map { PersonEntity(personId = it.toLong(), faceCount = 60 - it) }
        val capped = f.bridge.callAsync("face.cluster", JsValue.Obj(linkedMapOf("topN" to JsValue.Num(100.0)))) as JsValue.Obj
        assertEquals(50, (capped.entries["topPersons"] as JsValue.Arr).items.size)
        f.runtime.close()
    }

    @Test
    fun `tag_audit stats_by_city and tag_scan_status return expected snapshots`() = runTest {
        val f = newFixture(this)
        coEvery { f.queryGalleryMediaUseCase.tagScanAudit() } returns
            QueryGalleryMediaUseCase.TagScanAudit(100, 40, 25, 1_700_000_000_000L)
        coEvery { f.queryGalleryMediaUseCase.tags(any()) } returns linkedMapOf("户外" to 30, "非标标签甲" to 12, "猫" to 8, "非标标签乙" to 3)
        coEvery { f.queryGalleryMediaUseCase.statsByCity(any()) } returns linkedMapOf("北京" to 120, "上海" to 45)

        val audit = (f.bridge.callAsync("tag.audit", JsValue.Null) as JsValue.Obj).entries
        assertEquals(100.0, (audit["totalMedia"] as JsValue.Num).value, 0.0)
        assertEquals(setOf("非标标签甲", "非标标签乙"), (audit["outOfVocabTags"] as JsValue.Obj).entries.keys)

        val cities = (f.bridge.callAsync("gallery.stats_by_city", JsValue.Obj(linkedMapOf("topN" to JsValue.Num(10.0)))) as JsValue.Obj).entries
        assertEquals(120.0, (cities["北京"] as JsValue.Num).value, 0.0)
        assertEquals(45.0, (cities["上海"] as JsValue.Num).value, 0.0)

        f.scanProgressHolder.snapshot = null
        val idle = (f.bridge.callAsync("tag.scan_status", JsValue.Null) as JsValue.Obj).entries
        assertEquals(false, (idle["active"] as JsValue.Bool).value)
        assertEquals(JsValue.Null, idle["state"])

        f.scanProgressHolder.snapshot = TagScanSessionProgress(
            sessionId = "s-1", state = ScanSessionState.RUNNING, currentPass = TagScanPass.FACE_DETECTION,
            processed = 30, total = 100, pending = 68, failed = 2, estimatedRemainingMs = 60_000L,
        )
        val running = (f.bridge.callAsync("tag.scan_status", JsValue.Null) as JsValue.Obj).entries
        assertEquals(true, (running["active"] as JsValue.Bool).value)
        assertEquals("RUNNING", (running["state"] as JsValue.Str).value)
        assertEquals("FACE_DETECTION", (running["currentPass"] as JsValue.Str).value)

        f.scanProgressHolder.snapshot = TagScanSessionProgress("s-2", ScanSessionState.COMPLETED, processed = 100, total = 100)
        val done = (f.bridge.callAsync("tag.scan_status", JsValue.Null) as JsValue.Obj).entries
        assertEquals(false, (done["active"] as JsValue.Bool).value)
        assertEquals("COMPLETED", (done["state"] as JsValue.Str).value)
        f.runtime.close()
    }
}
