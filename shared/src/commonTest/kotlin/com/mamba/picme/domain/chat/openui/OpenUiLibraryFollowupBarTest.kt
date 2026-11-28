package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * FollowupBar 组件注册钉住（2026-11-28 追问选项重设计，spec
 * 《2026-11-28-followup-chips-redesign-design》§3.1）：回复收尾的追问选项条，
 * `items` 收 Button 列表（与 Buttons.buttons 同构；端侧左标签右 chevron，LLM 只写
 * label + action）。项数 ≤3 / 仅 @ToAssistant / 标签 ≤12 字的硬校验在 server 校验层
 * （RenderOpenUiValidator），端侧 schema 不拦。白名单 103→104，componentNames 自动
 * 派生、server ALLOWED_COMPONENTS 同源跟随。
 */
class OpenUiLibraryFollowupBarTest {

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
}
