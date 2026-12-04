package com.mamba.picme.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWebViewLibsTest {

    /** 测试用假库源码（生产 = assets 读取，经 context 入口注入）。 */
    private val fakeSource = "/*echarts-stub*/window.echarts={};"

    private fun inject(html: String): String =
        LocalWebViewLibs.injectDeclaredLibs(html) { name ->
            if (name == "echarts") fakeSource else null
        }

    @Test
    fun `no meta declaration leaves html unchanged`() {
        val html = "<html><head></head><body><div>hi</div></body></html>"
        assertEquals(html, inject(html))
        assertTrue(LocalWebViewLibs.declaredLibs(html).isEmpty())
    }

    @Test
    fun `echarts declaration injects inline script after head open tag`() {
        val html = """<html><head><meta name="polang-lib" content="echarts"></head><body></body></html>"""
        val out = inject(html)
        val headEnd = out.indexOf("<head>") + "<head>".length
        assertTrue(out.substring(headEnd).startsWith("<script>/*polang-lib:echarts*/$fakeSource</script>"))
        // meta 声明保留在文档中（落库契约形态），script 为渲染期注入
        assertTrue(out.contains("""<meta name="polang-lib" content="echarts">"""))
    }

    @Test
    fun `declaration with attrs in any order and multiple names`() {
        val html = """<head></head><meta content="echarts" name='polang-lib'>"""
        assertEquals(listOf("echarts"), LocalWebViewLibs.declaredLibs(html))
    }

    @Test
    fun `unknown lib names are ignored`() {
        val html = """<meta name="polang-lib" content="jquery, echarts, react">"""
        assertEquals(listOf("echarts"), LocalWebViewLibs.declaredLibs(html))
    }

    @Test
    fun `duplicate declarations inject only once`() {
        val html = """<head><meta name="polang-lib" content="echarts"><meta name="polang-lib" content="echarts"></head>"""
        val out = inject(html)
        assertEquals(1, out.split(LocalWebViewLibs.libMarker("echarts")).size - 1)
    }

    @Test
    fun `injection is idempotent on already injected html`() {
        val html = """<head><meta name="polang-lib" content="echarts"></head>"""
        val once = inject(html)
        assertEquals(once, inject(once))
    }

    @Test
    fun `fragment without head falls back to body or document start`() {
        val withBody = """<meta name="polang-lib" content="echarts"><body><div>x</div></body>"""
        val outBody = inject(withBody)
        assertTrue(outBody.indexOf(LocalWebViewLibs.libMarker("echarts")) < outBody.indexOf("<body>"))

        val bare = """<meta name="polang-lib" content="echarts"><div>x</div>"""
        assertTrue(inject(bare).startsWith("<script>/*polang-lib:echarts*/$fakeSource</script>"))
    }

    @Test
    fun `lib source read failure degrades to empty script body without blocking page`() {
        val html = """<head><meta name="polang-lib" content="echarts"></head>"""
        val out = LocalWebViewLibs.injectDeclaredLibs(html) { null }
        assertTrue(out.contains("<script>/*polang-lib:echarts*/</script>"))
    }

    @Test
    fun `sanitizer keeps polang-lib meta while stripping script src`() {
        // 契约闭环：LLM 直接手写 script src 被剔除，meta 声明留存供渲染期展开
        val raw = """<meta name="polang-lib" content="echarts"><script src="https://polang-lib.invalid/echarts/echarts.min.js"></script>"""
        val out = (HtmlCardSanitizer.sanitize(raw) as HtmlCardSanitizer.Result.Ok).html
        assertTrue(out.contains("polang-lib"))
        assertFalse(out.contains("<script"))
    }
}
