package com.mamba.picme.core.browser

import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 内置浏览器固定 JS 片段：无任意 JS 注入面、参数 JSON 编码、坐标映射与求值结果解包。 */
class BrowserScriptsTest {

    @Test
    fun `quote, key whitelist, and script builders prevent injection and emit expected snippets`() {
        val hostile = "a\"); alert(1); ("
        val quoted = BrowserScripts.quote(hostile)
        assertEquals(hostile, JSONTokener(quoted).nextValue())
        assertEquals(2, Regex("(?<!\\\\)\"").findAll(quoted).count())

        assertEquals(setOf("Enter", "Tab", "Escape"), BrowserScripts.KEY_WHITELIST)
        assertFalse("F5" in BrowserScripts.KEY_WHITELIST)

        val extract = BrowserScripts.extractJs(60, 4000)
        assertTrue(extract.contains("Math.min(nodes.length, 60)"))
        assertTrue(extract.contains("slice(0, 4000)"))
        assertTrue(extract.contains(BrowserScripts.ELEMENT_ATTR))
        assertTrue(extract.contains("removeAttribute(attr)"))

        assertTrue(BrowserScripts.locateJs(3, null, null).contains("[data-polang-el=\"3\"]"))
        val byText = BrowserScripts.locateJs(null, "Sign \"in\"", null)
        assertTrue(byText.contains("\"Sign \\\"in\\\"\""))
        assertTrue(byText.contains("getBoundingClientRect()") && byText.contains("isLink: !!a"))
        assertTrue(BrowserScripts.locateJs(null, null, "#submit").contains("\"#submit\""))

        assertTrue(BrowserScripts.jsClickJs(1, null, null).contains("el.click()"))
        assertTrue(BrowserScripts.focusClearJs(1, null, null).contains("el.focus()"))
        assertTrue(BrowserScripts.focusClearJs(1, null, null).contains("execCommand('delete')"))
        assertEquals("document.execCommand('insertText', false, \"h\\\"i\")", BrowserScripts.insertTextJs("h\"i"))
        assertEquals("window.scrollBy(0.0, -300.5)", BrowserScripts.scrollByJs(0.0, -300.5))
    }

    @Test
    fun `frameToCss scales viewport coordinates and unwrapEvaluate decodes JSON literals`() {
        assertEquals(10.0 to 20.0, BrowserScripts.frameToCss(10.0, 20.0, 1280, 1280))
        assertEquals(720.0 to 405.0, BrowserScripts.frameToCss(640.0, 360.0, 1440, 1280))
        assertEquals(5.0 to 5.0, BrowserScripts.frameToCss(5.0, 5.0, 0, 0))

        assertNull(BrowserScripts.unwrapEvaluate(null))
        assertNull(BrowserScripts.unwrapEvaluate("null"))
        assertEquals("{\"x\":1}", BrowserScripts.unwrapEvaluate("\"{\\\"x\\\":1}\""))
        assertEquals(true, BrowserScripts.unwrapEvaluate("true"))
        assertEquals(42, BrowserScripts.unwrapEvaluate("42"))
        assertEquals("plain", BrowserScripts.unwrapEvaluate("\"plain\""))
    }
}
