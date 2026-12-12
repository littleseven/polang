package com.mamba.picme.server.agent

import com.mamba.picme.domain.chat.openui.OpenUiResult
import com.mamba.picme.domain.chat.openui.OpenUiSession
import com.mamba.picme.domain.chat.openui.OpenUiValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenUI prompt 资产守卫：验证黄金程序通过协议/布局门禁、规范化不动点及 shared 引擎完整求值。
 */
class OpenUiPromptAssetsTest {

    @Test
    fun `golden programs pass protocol, layout, normalizer, and lint gates`() {
        listOf(
            OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM,
            OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
            OpenUiPromptAssets.GOLDEN_GROUP_PHOTO_PROGRAM,
        ).forEach { golden ->
            assertNull("协议校验应过：$golden", RenderOpenUiValidator.validateToError(golden))
            assertTrue("布局门禁应过：$golden", OpenUiLayoutValidator.validate(golden).isEmpty())
            assertTrue("黄金程序不应被矫正改写", OpenUiLayoutNormalizer.normalize(golden) == golden)
        }
        assertNull(RenderOpenUiValidator.validateProgramToError(OpenUiPromptAssets.GOLDEN_ALBUM_STATS))
        assertTrue(RenderOpenUiValidator.lintComposition(OpenUiPromptAssets.GOLDEN_ALBUM_STATS).isEmpty())
    }

    @Test
    fun `album stats and follow-up golden programs evaluate in shared engine`() {
        val albumResult = runBlocking {
            OpenUiSession(OpenUiPromptAssets.GOLDEN_ALBUM_STATS, tools = { _, _ -> OpenUiValue.Null }).prepare()
        } as OpenUiResult.Rendered
        assertTrue("黄金示例不应有求值错误：${albumResult.errors}", albumResult.errors.isEmpty())
        assertEquals("Column", albumResult.root.type)
        val children = (albumResult.root.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
        assertEquals(2, children.size)
        val card = children[0] as? OpenUiValue.ComponentVal
        assertEquals("Card", card?.type)
        val cardChildren = (card?.props?.get("children") as? OpenUiValue.Arr)?.v.orEmpty()
            .filterIsInstance<OpenUiValue.ComponentVal>()
        assertEquals(
            listOf("Row", "StatRow", "Text", "Row", "Progress", "Row", "Progress", "Callout", "BarChart"),
            cardChildren.map { it.type },
        )
        assertEquals("SUBHEAD", (cardChildren[2].props["role"] as? OpenUiValue.Str)?.v)
        assertEquals(3, (cardChildren.single { it.type == "StatRow" }.props["items"] as? OpenUiValue.Arr)?.v.orEmpty().size)
        assertEquals(6, (cardChildren.single { it.type == "BarChart" }.props["buckets"] as? OpenUiValue.Arr)?.v.orEmpty().size)

        val followupResult = runBlocking {
            OpenUiSession(OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM, tools = { _, _ -> OpenUiValue.Null }).prepare()
        } as OpenUiResult.Rendered
        assertEquals("Column", followupResult.root.type)
        val followupBar2 = (followupResult.root.props["children"] as? OpenUiValue.Arr)?.v?.get(1) as? OpenUiValue.ComponentVal

        listOf(children[1] as? OpenUiValue.ComponentVal, followupBar2).forEach { followupBar ->
            assertEquals("FollowupBar", followupBar?.type)
            val items = (followupBar?.props?.get("items") as? OpenUiValue.Arr)?.v.orEmpty()
            assertEquals(3, items.size)
            items.forEach { item ->
                val button = item as? OpenUiValue.ComponentVal
                assertEquals("Button", button?.type)
                assertTrue(button?.props?.containsKey("action") == true)
            }
        }
    }

    @Test
    fun `group photo golden program evaluates the complete native card`() {
        val photoRefs = OpenUiValue.Arr(
            List(12) { index ->
                OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(index.toDouble()), "date" to OpenUiValue.Str("2026-02-01")))
            },
        )
        val result = runBlocking {
            OpenUiSession(OpenUiPromptAssets.GOLDEN_GROUP_PHOTO_PROGRAM, tools = { _, _ -> photoRefs }).prepare()
        } as OpenUiResult.Rendered
        assertEquals("Card", result.root.type)
        val children = (result.root.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            .filterIsInstance<OpenUiValue.ComponentVal>()
        assertEquals(listOf("Row", "Text", "PhotoGrid"), children.map { it.type })
        val titleRow = (children[0].props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            .filterIsInstance<OpenUiValue.ComponentVal>()
        assertEquals(listOf("Text", "Text"), titleRow.map { it.type })
        assertEquals("郭帅 & 大宝 合影", (titleRow[0].props["text"] as? OpenUiValue.Str)?.v)
        assertEquals("12 张", (titleRow[1].props["text"] as? OpenUiValue.Str)?.v)
        assertEquals("按时间倒序 · 2024.02 → 2026.02", (children[1].props["text"] as? OpenUiValue.Str)?.v)
    }
}
