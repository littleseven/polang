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
    fun `quote json-encodes hostile text`() {
        val hostile = "a\"); alert(1); ("
        val quoted = BrowserScripts.quote(hostile)
        assertEquals(hostile, JSONTokener(quoted).nextValue()) // 往返一致：注入文本只是字符串字面量内容
        // 只有首尾两个未转义引号——内部引号全部被转义，无法闭合字面量逃逸到代码区
        assertEquals(2, Regex("(?<!\\\\)\"").findAll(quoted).count())
    }

    @Test
    fun `extract snippet has caps and tagging attribute and no caller input`() {
        val js = BrowserScripts.extractJs(60, 4000)
        assertTrue(js.contains("Math.min(nodes.length, 60)"))
        assertTrue(js.contains("slice(0, 4000)"))
        assertTrue(js.contains(BrowserScripts.ELEMENT_ATTR))
        assertTrue(js.contains("removeAttribute(attr)")) // 清旧标记，防止上次 extract 的序号残留
    }

    @Test
    fun `locate snippet targets by attribute index or json-quoted text or selector`() {
        assertTrue(BrowserScripts.locateJs(3, null, null).contains("[data-polang-el=\"3\"]"))
        val byText = BrowserScripts.locateJs(null, "Sign \"in\"", null)
        assertTrue(byText.contains("\"Sign \\\"in\\\"\""))
        assertTrue(byText.contains("getBoundingClientRect()"))
        assertTrue(byText.contains("isLink: !!a")) // 链接判定同步在定位片段里完成（hit test 异步不可靠）
        assertTrue(BrowserScripts.locateJs(null, null, "#submit").contains("\"#submit\""))
    }

    @Test
    fun `fallback click and focus snippets reuse the same locator`() {
        assertTrue(BrowserScripts.jsClickJs(1, null, null).contains("el.click()"))
        assertTrue(BrowserScripts.focusClearJs(1, null, null).contains("el.focus()"))
        assertTrue(BrowserScripts.focusClearJs(1, null, null).contains("execCommand('delete')"))
    }

    @Test
    fun `insert text snippet quotes the text`() {
        assertEquals("document.execCommand('insertText', false, \"h\\\"i\")", BrowserScripts.insertTextJs("h\"i"))
    }

    @Test
    fun `scroll snippet passes numeric deltas`() {
        assertEquals("window.scrollBy(0.0, -300.5)", BrowserScripts.scrollByJs(0.0, -300.5))
    }

    @Test
    fun `frame to css is identity at one px per css px and scales otherwise`() {
        assertEquals(10.0 to 20.0, BrowserScripts.frameToCss(10.0, 20.0, 1280, 1280))
        assertEquals(720.0 to 405.0, BrowserScripts.frameToCss(640.0, 360.0, 1440, 1280))
        assertEquals(5.0 to 5.0, BrowserScripts.frameToCss(5.0, 5.0, 0, 0)) // 未知视口不缩放
    }

    @Test
    fun `unwrap evaluate decodes json literals`() {
        assertNull(BrowserScripts.unwrapEvaluate(null))
        assertNull(BrowserScripts.unwrapEvaluate("null"))
        assertEquals("{\"x\":1}", BrowserScripts.unwrapEvaluate("\"{\\\"x\\\":1}\""))
        assertEquals(true, BrowserScripts.unwrapEvaluate("true"))
        assertEquals(42, BrowserScripts.unwrapEvaluate("42"))
        assertEquals("plain", BrowserScripts.unwrapEvaluate("\"plain\""))
    }

    @Test
    fun `key whitelist is closed`() {
        assertEquals(setOf("Enter", "Tab", "Escape"), BrowserScripts.KEY_WHITELIST)
        assertFalse("F5" in BrowserScripts.KEY_WHITELIST)
    }
}
