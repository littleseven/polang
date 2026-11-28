package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * FollowupBar 组件注册钉住（2026-11-28 追问选项重设计，spec
 * 《2026-11-28-followup-chips-redesign-design》§3.1）：回复收尾的追问选项条，
 * `items` 收 Button 列表（与 Buttons.buttons 同构；端侧左标签右 chevron，LLM 只写
 * label + action）。项数 ≤3 / 仅 @ToAssistant / 标签宽度 ≤12 汉字位（CJK 计 2、拉丁
 * 计 1，共 24 宽度单位）的硬校验在 shared 校验层（RenderOpenUiValidator），端侧 schema
 * 不拦。白名单 103→104，componentNames 自动派生、server ALLOWED_COMPONENTS 同源跟随。
 * 校验入口沿用 OpenUiSession.prepare() 会话口径（OpenUiLibraryHtmlTest 同形态）。
 */
class OpenUiLibraryFollowupBarTest {

    private val noTools = OpenUiToolResolver { name, _ ->
        throw OpenUiToolNotFoundException(name)
    }

    private fun rendered(result: OpenUiResult): OpenUiResult.Rendered {
        assertIs<OpenUiResult.Rendered>(result)
        return result
    }

    @Test
    fun `followup bar registered with items component list prop`() {
        val comp = OpenUiLibrary.components["FollowupBar"]
        assertNotNull(comp, "FollowupBar 必须注册进 OpenUiLibrary")
        assertEquals(1, comp.props.size)
        val items = comp.props.single { prop -> prop.name == "items" }
        assertEquals(OpenUiPropType.COMPONENT_LIST, items.type)
        assertTrue(items.required, "items 是必填 prop")
    }

    @Test
    fun `component count grows to 104`() {
        assertEquals(104, OpenUiLibrary.componentNames.size)
    }

    @Test
    fun `followup bar validates with inline to-assistant items`() = runTest {
        // 合法：items 内联 Button 列表，每项 label + @ToAssistant——不报 unknown-component，
        // items 物化为 ComponentVal 数组（Button 子节点原样入树，渲染层只消费 label + action）
        val result = rendered(
            OpenUiSession(
                """root = FollowupBar([Button("挑最佳镜头", @ToAssistant("从上周的照片里挑出最佳镜头"))])""",
                noTools,
            ).prepare(),
        )
        assertEquals(emptyList(), result.errors)
        assertEquals("FollowupBar", result.root.type)
        val items = assertIs<OpenUiValue.Arr>(result.root.props["items"])
        val item = assertIs<OpenUiValue.ComponentVal>(items.v.single())
        assertEquals("Button", item.type)
        assertEquals(OpenUiValue.Str("挑最佳镜头"), item.props["label"])
        assertIs<OpenUiValue.ActionVal>(item.props["action"])
    }

    @Test
    fun `followup bar missing required items is dropped`() = runTest {
        // 非法：缺必填 items → missing-required，丢组件不炸卡（§8.2 既有口径）
        val result = rendered(
            OpenUiSession("""root = Card([FollowupBar(), Text("ok")])""", noTools).prepare(),
        )
        val children = assertIs<OpenUiValue.Arr>(result.root.props["children"]).v
        assertEquals(1, children.size)
        assertTrue(result.errors.any { error -> error.code == "missing-required" })
    }
}
