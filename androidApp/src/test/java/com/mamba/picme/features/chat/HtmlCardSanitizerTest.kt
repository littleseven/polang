package com.mamba.picme.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlCardSanitizerTest {

    @Test
    fun `blank and oversize html are rejected while safe inline and remote media and css pass through`() {
        assertTrue(HtmlCardSanitizer.sanitize("  ") is HtmlCardSanitizer.Result.Rejected)
        val big = "<div>" + "x".repeat(HtmlCardSanitizer.MAX_HTML_BYTES) + "</div>"
        assertTrue(HtmlCardSanitizer.sanitize(big) is HtmlCardSanitizer.Result.Rejected)

        val safeCases = listOf(
            """<div style="color:red">hi</div><script>var a=1;document.title='t'+a;</script>""",
            """<img src="https://cdn.example.com/a.png"><img src="data:image/png;base64,xx"><a href="https://example.com">x</a>""",
            """<style>@import url("https://cdn.example.com/a.css");.x{background:url('https://cdn.example.com/b.png')}</style>""",
        )
        safeCases.forEach { html ->
            val result = HtmlCardSanitizer.sanitize(html)
            assertTrue(result is HtmlCardSanitizer.Result.Ok)
            assertEquals(html, (result as HtmlCardSanitizer.Result.Ok).html)
        }
    }

    @Test
    fun `external script meta refresh iframe and frameset are stripped while link stylesheet stays`() {
        val scriptHtml = """<div>a</div><script src="https://evil.com/x.js"></script><div>b</div>"""
        val scriptOut = (HtmlCardSanitizer.sanitize(scriptHtml) as HtmlCardSanitizer.Result.Ok).html
        assertFalse(scriptOut.contains("evil.com"))
        assertTrue(scriptOut.contains("<div>a</div><div>b</div>"))

        val mixed = """<link rel="stylesheet" href="https://cdn.example.com/a.css">""" +
            """<meta http-equiv="refresh" content="0;url=https://evil.com">""" +
            """<iframe src="https://evil.com"></iframe><p>ok</p>"""
        val mixedOut = (HtmlCardSanitizer.sanitize(mixed) as HtmlCardSanitizer.Result.Ok).html
        assertTrue(mixedOut.contains("cdn.example.com"))
        assertFalse(mixedOut.contains("evil.com"))
        assertFalse(mixedOut.contains("<iframe"))
        assertTrue(mixedOut.contains("<p>ok</p>"))

        val framesetHtml = """<p>a</p><frameset><frame src="https://evil.com"></frameset><p>b</p>"""
        val framesetOut = (HtmlCardSanitizer.sanitize(framesetHtml) as HtmlCardSanitizer.Result.Ok).html
        assertEquals("<p>a</p><p>b</p>", framesetOut)
    }

    @Test
    fun `huge dangerous blocks strip without stack overflow and unclosed script keeps regex parity`() {
        val hugeScriptBody = "var x = 1;".repeat(10_000)
        val hugeScript = "<p>a</p><script src=\"https://cdn.example.com/lib.js>" +
            "$hugeScriptBody</script><p>b</p>"
        val hugeScriptOut = (HtmlCardSanitizer.sanitize(hugeScript) as HtmlCardSanitizer.Result.Ok).html
        assertEquals("<p>a</p><p>b</p>", hugeScriptOut)

        val unclosed = "<p>a</p><script src=\"https://cdn.example.com/lib.js>" + "x".repeat(60_000)
        assertEquals(unclosed, (HtmlCardSanitizer.sanitize(unclosed) as HtmlCardSanitizer.Result.Ok).html)

        val hugeBody = "<div>ab</div>".repeat(5_000)
        val hugeDangerous = "<p>a</p><iframe src=\"https://evil.com\">$hugeBody</iframe><form action=\"https://evil.com\">$hugeBody</form><p>b</p>"
        assertEquals("<p>a</p><p>b</p>", (HtmlCardSanitizer.sanitize(hugeDangerous) as HtmlCardSanitizer.Result.Ok).html)
    }
}
