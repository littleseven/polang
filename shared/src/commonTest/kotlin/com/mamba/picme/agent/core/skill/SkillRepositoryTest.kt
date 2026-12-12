package com.mamba.picme.agent.core.skill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * SkillRepository 同步/缓存/降级/编解码不变式测试。
 */
class SkillRepositoryTest {

    private class FakeTransport(
        var manifestJson: String? = null,
        val skills: MutableMap<String, String> = mutableMapOf(),
    ) : SkillTransport {
        var manifestCalls = 0
        val skillCalls = mutableListOf<String>()

        override suspend fun fetchManifestJson(): String? {
            manifestCalls++
            return manifestJson
        }

        override suspend fun fetchSkillJson(name: String): String? {
            skillCalls += name
            return skills[name]
        }
    }

    private class FakeStore : SkillCacheStore {
        var json: String? = null
        override suspend fun read(): String? = json
        override suspend fun write(snapshotJson: String) {
            json = snapshotJson
        }
    }

    private var now = 1_000_000L

    private fun repo(
        transport: FakeTransport,
        store: FakeStore = FakeStore(),
        ttl: Long = SkillRepository.DEFAULT_SYNC_TTL_MS,
    ) = SkillRepository(transport, store, nowMs = { now }, syncTtlMs = ttl)

    private fun manifestJson(vararg entries: Triple<String, String, String>): String =
        entries.joinToString(prefix = "{\"skills\":[", postfix = "]}") { (name, desc, version) ->
            """{"name":"$name","description":"$desc","version":"$version"}"""
        }

    private fun skillJson(name: String, content: String, version: String): String =
        """{"name":"$name","content":"$content","version":"$version"}"""

    @Test
    fun `syncIfStale downloads persists reuses unchanged versions refetches changed and removes disappeared`() = runTest {
        val transport = FakeTransport(
            manifestJson = manifestJson(
                Triple("html-card", "HTML 规范", "v1"),
                Triple("old-skill", "旧技能", "v1"),
            ),
            skills = mutableMapOf(
                "html-card" to skillJson("html-card", "正文 v1", "v1"),
                "old-skill" to skillJson("old-skill", "旧正文", "v1"),
            ),
        )
        val store = FakeStore()
        val repo = repo(transport, store)

        repo.syncIfStale()
        assertEquals(listOf("html-card", "old-skill"), transport.skillCalls.sorted())
        assertEquals("正文 v1", repo.content("html-card"))
        assertEquals("正文 v1", SkillRepository(transport, store, nowMs = { now }).content("html-card"))

        // 版本不变：TTL 到期后只拉清单不重下载正文
        now += SkillRepository.DEFAULT_SYNC_TTL_MS + 1
        transport.skillCalls.clear()
        repo.syncIfStale()
        assertEquals(2, transport.manifestCalls)
        assertEquals(emptyList(), transport.skillCalls)

        // 版本变更重拉 + 清单消失剔除
        now += SkillRepository.DEFAULT_SYNC_TTL_MS + 1
        transport.manifestJson = manifestJson(Triple("html-card", "HTML 规范", "v2"))
        transport.skills["html-card"] = skillJson("html-card", "正文 v2", "v2")
        repo.syncIfStale(force = true)
        assertEquals(listOf("html-card"), transport.skillCalls)
        assertEquals("正文 v2", repo.content("html-card"))
        assertTrue(repo.promptSection().contains("html-card") && !repo.promptSection().contains("old-skill"))
    }

    @Test
    fun `sync failure keeps stale cache throttles retries and preserves old body on 404`() = runTest {
        val transport = FakeTransport(
            manifestJson = manifestJson(Triple("html-card", "HTML 规范", "v1")),
            skills = mutableMapOf("html-card" to skillJson("html-card", "正文 v1", "v1")),
        )
        val repo = repo(transport)
        repo.syncIfStale()

        // 清单拉取失败：保留旧缓存 + 节流重试
        now += SkillRepository.DEFAULT_SYNC_TTL_MS + 1
        transport.manifestJson = null
        repo.syncIfStale()
        assertEquals("正文 v1", repo.content("html-card"))
        val callsAfterFailure = transport.manifestCalls
        repo.syncIfStale()
        assertEquals(callsAfterFailure, transport.manifestCalls)

        // 节流期过后版本变了但正文 404：保留旧版正文不下线
        now += SkillRepository.RETRY_INTERVAL_MS + 1
        transport.manifestJson = manifestJson(Triple("html-card", "HTML 规范", "v2"))
        transport.skills.remove("html-card")
        repo.syncIfStale()
        assertTrue(transport.manifestCalls > callsAfterFailure)
        assertEquals("正文 v1", repo.content("html-card"))
    }

    @Test
    fun `content falls through on cache miss and rejects unknown or malformed names`() = runTest {
        val transport = FakeTransport(
            manifestJson = null,
            skills = mutableMapOf("html-card" to skillJson("html-card", "HTML 正文", "v1")),
        )
        val repo = repo(transport)

        assertEquals("HTML 正文", repo.content("html-card"))
        assertEquals("HTML 正文", repo.content("html-card"))
        assertEquals(listOf("html-card"), transport.skillCalls)

        assertNull(repo.content("no-such-skill"))
        assertNull(repo.content("../etc"))
        assertNull(repo.content("HTML-CARD"))
        assertEquals(emptyList(), transport.skillCalls.filter { it.contains("..") })
    }

    @Test
    fun `promptSection and SkillCodec format skills and skip malformed entries`() = runTest {
        val transport = FakeTransport(
            manifestJson = manifestJson(Triple("html-card", "HTML 沙箱卡撰写规范", "v1")),
            skills = mutableMapOf("html-card" to skillJson("html-card", "正文", "v1")),
        )
        val repo = repo(transport)
        assertEquals("", repo.cachedPromptSection())

        repo.syncIfStale()
        val section = repo.promptSection()
        assertTrue(section.contains("load_skill") && section.contains("- html-card: HTML 沙箱卡撰写规范"))
        assertEquals(section, repo.cachedPromptSection())
        assertEquals("", AgentSkillContract.buildPromptSection(emptyList()))

        val parsed = SkillCodec.parseManifest(
            """{"skills":[{"name":"ok","description":"d","version":"v1","future":"x"},{"name":"Bad_Name","description":"d"},{"name":"no-desc","description":""}]}""",
        )
        assertEquals(listOf(SkillMeta("ok", "d", "v1")), parsed)
        assertNull(SkillCodec.parseManifest("not json"))
        assertNull(SkillCodec.parseSkillContent("{}"))
    }
}
