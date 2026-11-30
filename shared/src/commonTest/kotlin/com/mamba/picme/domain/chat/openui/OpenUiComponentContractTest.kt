package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenUiComponentContractTest {

    @Test
    fun `component kinds cover registry and distinguish stat item`() {
        assertEquals(104, OpenUiLibrary.components.size)
        assertEquals(OpenUiComponentKind.CONTAINER, OpenUiLibrary.components.getValue("Card").kind)
        assertEquals(OpenUiComponentKind.LEAF, OpenUiLibrary.components.getValue("StatItem").kind)
        assertEquals(18, OpenUiLibrary.elementShapeNames.size)
        OpenUiLibrary.elementShapeNames.forEach { name ->
            assertEquals(OpenUiComponentKind.ELEMENT_SHAPE, OpenUiLibrary.components.getValue(name).kind)
        }
        assertFalse("StatItem" in OpenUiLibrary.elementShapeNames)
    }

    @Test
    fun `element shapes declare valid parent slots`() {
        OpenUiLibrary.elementShapeNames.forEach { name ->
            val parents = OpenUiLibrary.components.getValue(name).allowedParents
            assertTrue(parents.isNotEmpty(), "$name 必须声明父槽位")
            parents.forEach { parent -> assertTrue(parent in OpenUiLibrary.components, "$name 的父组件 $parent 未注册") }
        }
        assertEquals(setOf("Tabs"), OpenUiLibrary.components.getValue("TabItem").allowedParents)
        assertEquals(setOf("Accordion"), OpenUiLibrary.components.getValue("AccordionItem").allowedParents)
    }

    @Test
    fun `text role enum matches wire roles including display`() {
        assertEquals(
            OpenUiTextRole.entries.map { it.name }.toSet(),
            OpenUiLibrary.components.getValue("Text").props.first { it.name == "role" }.enumValues?.toSet(),
        )
    }

    @Test
    fun `schema removes dead props and exposes consumed props`() {
        assertNull(OpenUiLibrary.components.getValue("Button").props.firstOrNull { it.name == "size" })
        assertNull(OpenUiLibrary.components.getValue("MarkDownRenderer").props.firstOrNull { it.name == "variant" })
        assertNull(OpenUiLibrary.components.getValue("Input").props.firstOrNull { it.name == "rules" })
        assertNull(OpenUiLibrary.components.getValue("TextArea").props.firstOrNull { it.name == "rules" })
        assertNull(OpenUiLibrary.components.getValue("SwitchGroup").props.firstOrNull { it.name == "variant" })
        assertNull(OpenUiLibrary.components.getValue("Html").props.firstOrNull { it.name == "display" })
        assertNotNull(OpenUiLibrary.components.getValue("DatePicker").props.firstOrNull { it.name == "placeholder" })
        assertFalse(OpenUiLibrary.components.getValue("CompareRow").props.first { it.name == "beforePhoto" }.required)
        assertFalse(OpenUiLibrary.components.getValue("CompareRow").props.first { it.name == "afterPhoto" }.required)
    }

    @Test
    fun `compare row accepts either photo pair or remote pair but rejects missing source`() {
        val photo = "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = CompareRow(photos[0].id, photos[1].id)"
        val remote = "root = CompareRow(beforeSrc = \"https://cdn.invalid/a.jpg\", afterSrc = \"https://cdn.invalid/b.jpg\")"
        val missing = "root = CompareRow(beforeSrc = \"https://cdn.invalid/a.jpg\")"
        assertTrue(RenderOpenUiValidator.validate(photo).isEmpty())
        assertTrue(RenderOpenUiValidator.validate(remote).isEmpty())
        assertTrue(RenderOpenUiValidator.validate(missing).any { "CompareRow" in it })
        assertTrue(RenderOpenUiValidator.validate("root = CompareRow()").any { "CompareRow" in it })
        assertTrue(
            RenderOpenUiValidator.validate("root = CompareRow(\"https://cdn.invalid/a.jpg\", \"https://cdn.invalid/b.jpg\")")
                .any { "CompareRow" in it },
            "两个位置字符串不能被误当成 photo id 对",
        )
    }

    @Test
    fun `legacy dead props remain non fatal when read from storage`() {
        var result: OpenUiResult? = null
        kotlinx.coroutines.test.runTest {
            result = OpenUiSession(
                program = "root = Card([Button(\"继续\", size = \"md\")])",
                tools = OpenUiToolResolver { name, _ -> throw OpenUiToolNotFoundException(name) },
            ).prepare()
        }
        assertTrue(result is OpenUiResult.Rendered, "旧 prop 应非致命，实际 result=$result")
    }
}
