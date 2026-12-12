package com.mamba.picme.server.agent

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SkillCenterTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = kotlin.io.path.createTempDirectory(prefix = "skill-center-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun writeSkill(dirName: String, content: String) {
        val dir = File(root, dirName).apply { mkdirs() }
        File(dir, SkillCenter.SKILL_FILE).writeText(content)
    }

    private fun validSkill(name: String, description: String = "测试技能 $name", body: String = "正文指令") =
        "---\nname: $name\ndescription: $description\n---\n$body"

    private fun draft(name: String, description: String = "草稿 $name", body: String = "草稿正文") =
        SkillCenter.SkillDetail(SkillCenter.SkillMeta(name, description), body, updatedAtMs = 0L, rawChars = body.length)

    @Test
    fun `manifest, content, and promptSection load valid skills, reject traversal, and truncate`() {
        val center = SkillCenter(root)
        assertEquals("", center.promptSection())

        writeSkill("beta-skill", validSkill("beta-skill"))
        writeSkill("alpha-skill", validSkill("alpha-skill", description = "HTML 沙箱卡撰写规范", body = "第一段\n\n第二段"))
        writeSkill("no-frontmatter", "直接正文")
        writeSkill("name-mismatch", validSkill("other-name"))
        writeSkill("missing-description", "---\nname: missing-description\n---\n正文")
        writeSkill("big-skill", validSkill("big-skill", body = "x".repeat(SkillCenter.MAX_CONTENT_CHARS + 100)))

        assertEquals(listOf("alpha-skill", "beta-skill", "big-skill"), center.manifest().map { it.name })
        assertEquals("第一段\n\n第二段", center.content("alpha-skill"))

        listOf("no-such-skill", "../etc", "ALPHA-SKILL", "alpha_skill", "").forEach { bad ->
            assertNull("应拒绝: $bad", center.content(bad))
        }

        val big = center.content("big-skill")!!
        assertTrue(big.length < SkillCenter.MAX_CONTENT_CHARS + 100)
        assertTrue(big.endsWith("[truncated: skill big-skill exceeds ${SkillCenter.MAX_CONTENT_CHARS} chars]"))

        val section = center.promptSection()
        assertTrue(section.contains("load_skill") && section.contains("- alpha-skill: HTML 沙箱卡撰写规范"))
    }

    @Test
    fun `upsert, detail, and delete manage skills and reject invalid input`() {
        val center = SkillCenter(root)
        assertNotNull(center.upsert("Bad_Name", "d", "b"))
        assertNotNull(center.upsert("../escape", "d", "b"))
        assertNotNull(center.upsert("ok-name", "", "b"))
        assertNotNull(center.upsert("ok-name", "多行\n描述", "b"))
        assertNotNull(center.upsert("ok-name", "d", "  "))
        assertTrue(center.manifest().isEmpty())

        assertNull(center.upsert("vote-card", "投票卡撰写规范", "正文 v1"))
        assertEquals("正文 v1", center.content("vote-card"))
        assertNull(center.upsert("vote-card", "投票卡撰写规范 v2", "正文 v2"))
        assertEquals("正文 v2", center.content("vote-card"))
        assertEquals("投票卡撰写规范 v2", center.manifest().single().description)

        val detail = center.detail("vote-card")
        assertNotNull(detail)
        assertEquals("正文 v2", detail!!.body)
        assertTrue(detail.rawChars > 0)
        assertNull(center.detail("missing"))

        assertTrue(center.delete("vote-card"))
        assertTrue(center.manifest().isEmpty())
        assertTrue(!center.delete("vote-card"))
        assertTrue(!center.delete("../x"))
    }

    @Test
    fun `versionedManifest and versionOf track content hash changes`() {
        writeSkill("beta-skill", validSkill("beta-skill"))
        writeSkill("alpha-skill", validSkill("alpha-skill", body = "正文 v1"))
        writeSkill("bad-skill", "无 frontmatter")
        val center = SkillCenter(root)

        val versioned = center.versionedManifest()
        assertEquals(listOf("alpha-skill", "beta-skill"), versioned.map { it.name })
        assertTrue(versioned.all { it.version.length == 16 })

        val v1 = center.versionOf("alpha-skill")!!
        writeSkill("alpha-skill", validSkill("alpha-skill", body = "正文 v1"))
        assertEquals(v1, center.versionOf("alpha-skill"))
        writeSkill("alpha-skill", validSkill("alpha-skill", body = "正文 v2"))
        val v2 = center.versionOf("alpha-skill")!!
        assertTrue(v1 != v2)
        writeSkill("alpha-skill", validSkill("alpha-skill", description = "新描述", body = "正文 v2"))
        assertTrue(v2 != center.versionOf("alpha-skill"))

        assertNull(center.versionOf("no-such-skill"))
        assertNull(center.versionOf("../etc"))
    }

    @Test
    fun `OverlaySkillCenter overrides or adds drafts without touching disk and truncates`() {
        writeSkill("html-card", validSkill("html-card", description = "磁盘版描述", body = "磁盘版正文"))
        val base = SkillCenter(root)

        val replaced = OverlaySkillCenter(base, draft("html-card", description = "草稿版描述", body = "草稿版正文"))
        assertEquals(listOf("html-card"), replaced.manifest().map { it.name })
        assertEquals("草稿版描述", replaced.manifest().single().description)
        assertEquals("草稿版正文", replaced.content("html-card"))
        assertTrue(replaced.promptSection().contains("- html-card: 草稿版描述"))
        assertEquals("磁盘版正文", base.content("html-card"))

        val added = OverlaySkillCenter(base, draft("vote-card"))
        assertEquals(listOf("html-card", "vote-card"), added.manifest().map { it.name })
        assertEquals("磁盘版正文", added.content("html-card"))
        assertEquals("草稿正文", added.content("vote-card"))

        val big = OverlaySkillCenter(base, draft("big-skill", body = "x".repeat(SkillCenter.MAX_CONTENT_CHARS + 100))).content("big-skill")!!
        assertTrue(big.length < SkillCenter.MAX_CONTENT_CHARS + 100)
        assertTrue(big.endsWith("[truncated: skill big-skill exceeds ${SkillCenter.MAX_CONTENT_CHARS} chars]"))
    }
}
