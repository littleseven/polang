package com.mamba.picme.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWebViewLibsTest {

    private val fakeSource = "/*echarts-stub*/window.echarts={};"

    private fun inject(html: String): String =
        LocalWebViewLibs.injectDeclaredLibs(html) { name ->
            if (name == "echarts") fakeSource else null
        }

    @Test
    fun `declaredLibs and injectDeclaredLibs handle head placement dedup idempotency fallbacks and read failure`() {
        val plain = "<html><head></head><body><div>hi</div></body></html>"
        assertEquals(plain, inject(plain))
        assertTrue(LocalWebViewLibs.declaredLibs(plain).isEmpty())

        assertEquals(listOf("echarts"), LocalWebViewLibs.declaredLibs("""<head></head><meta content="echarts" name='polang-lib'>"""))
        assertEquals(listOf("echarts"), LocalWebViewLibs.declaredLibs("""<meta name="polang-lib" content="jquery, echarts, react">"""))

        val withHead = """<html><head><meta name="polang-lib" content="echarts"></head><body></body></html>"""
        val injected = inject(withHead)
        val headEnd = injected.indexOf("<head>") + "<head>".length
        assertTrue(injected.substring(headEnd).startsWith("<script>/*polang-lib:echarts*/$fakeSource</script>"))
        assertTrue(injected.contains("""<meta name="polang-lib" content="echarts">"""))
        assertEquals(injected, inject(injected))

        val dup = """<head><meta name="polang-lib" content="echarts"><meta name="polang-lib" content="echarts"></head>"""
        assertEquals(1, inject(dup).split(LocalWebViewLibs.libMarker("echarts")).size - 1)

        val withBody = """<meta name="polang-lib" content="echarts"><body><div>x</div></body>"""
        val outBody = inject(withBody)
        assertTrue(outBody.indexOf(LocalWebViewLibs.libMarker("echarts")) < outBody.indexOf("<body>"))

        val bare = """<meta name="polang-lib" content="echarts"><div>x</div>"""
        assertTrue(inject(bare).startsWith("<script>/*polang-lib:echarts*/$fakeSource</script>"))

        val failedRead = LocalWebViewLibs.injectDeclaredLibs("""<head><meta name="polang-lib" content="echarts"></head>""") { null }
        assertTrue(failedRead.contains("<script>/*polang-lib:echarts*/</script>"))
    }

    @Test
    fun `sanitizer keeps polang-lib meta while stripping script src`() {
        val raw = """<meta name="polang-lib" content="echarts"><script src="https://polang-lib.invalid/echarts/echarts.min.js"></script>"""
        val out = (HtmlCardSanitizer.sanitize(raw) as HtmlCardSanitizer.Result.Ok).html
        assertTrue(out.contains("polang-lib"))
        assertFalse(out.contains("<script"))
    }
}
