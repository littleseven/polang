package com.mamba.picme.server.agent

import com.mamba.picme.agent.core.model.context.ReplyLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回合原生（turn-native）系统提示词契约 + 终结消息兜底变换测试。
 */
class OpenUiTurnNativeTest {

    private val echartsBody =
        "<meta name='polang-lib' content='echarts'>" +
            "<div id='c' style='width:100%;height:260px'></div>" +
            "<script>(function(){var el=document.getElementById('c');" +
            "if(typeof echarts==='undefined'){el.innerHTML='图表库未加载';return;}" +
            "var chart=echarts.init(el);chart.setOption({tooltip:{trigger:'axis'}," +
            "xAxis:{type:'category',data:['6月','7月','8月']},yAxis:{type:'value'}," +
            "series:[{name:'照片',type:'bar',data:[320,452,601]}]});})();</script>"

    @Test
    fun `ensureValidProgram passes valid programs, strips dsml, and survives huge html`() {
        val simple = "root = Card([Text(\"hi\")])"
        assertEquals(simple, OpenUiTurnNative.ensureValidProgram(simple))

        val dsml = "// summary: 行程\nroot = Card([Text(\"行程\", \"HEADLINE\")])\n</｜｜DSML｜｜ parameter>\n</｜｜DSML｜｜ invoke>\n</｜｜DSML｜｜ calls>"
        assertEquals("// summary: 行程\nroot = Card([Text(\"行程\", \"HEADLINE\")])", OpenUiTurnNative.ensureValidProgram(dsml))

        val echarts = "// summary: 相册月度趋势\nroot = Card([Text(\"相册月度趋势\", \"HEADLINE\"), Text(\"点柱子看每月数值\", \"CAPTION\"), Html(html = \"$echartsBody\")])"
        assertEquals(echarts, OpenUiTurnNative.ensureValidProgram(echarts))

        val cdn = echartsBody.replace("<meta name='polang-lib' content='echarts'>", "<script src='https://cdn.jsdelivr.net/npm/echarts@5.6.0/dist/echarts.min.js'></script>")
        val cdnProgram = "// summary: 相册月度趋势\nroot = Card([Html(html = \"$cdn\")])"
        assertEquals(cdnProgram, OpenUiTurnNative.ensureValidProgram(cdnProgram))

        val body = buildString {
            append("<html><body>")
            var i = 0
            while (length < 60_000) {
                append("<div class=\\\"r\\\" data-i=\\\"").append(i % 10).append("\\\">x</div>")
                i++
            }
            append("</body></html>")
        }
        val huge = "// summary: 演示\nroot = Html(\"$body\")"
        assertEquals(huge, OpenUiTurnNative.ensureValidProgram(huge))
    }

    @Test
    fun `ensureValidProgram wraps invalid text, hard-fails on local media uris, and follows reply language`() {
        val wrapped = OpenUiTurnNative.ensureValidProgram("就是一句 \"闲聊\"\n第二行")
        assertTrue(wrapped.startsWith("// summary:") && wrapped.contains("root = Markdown(\""))
        assertNull(RenderOpenUiValidator.validateProgramToError(wrapped))

        val wrappedEs = OpenUiTurnNative.ensureValidProgram("plain chat text", ReplyLanguage.SPANISH)
        assertTrue(wrappedEs.startsWith("// summary: Respuesta de texto\n"))
        assertNull(RenderOpenUiValidator.validateProgramToError(wrappedEs))

        val fileUri = echartsBody.replace("<meta name='polang-lib' content='echarts'>", "<script src='file:///android_asset/polang-lib/echarts.min.js'></script>")
        val contentUri = echartsBody + "<img src='content://media/external/images/12345'>"
        listOf(fileUri, contentUri).forEach { bad ->
            assertEquals(
                "// summary: 错误\nroot = Markdown(\"回复生成失败，请重试\")",
                OpenUiTurnNative.ensureValidProgram("// summary: 相册月度趋势\nroot = Card([Html(html = \"$bad\")])"),
            )
        }

        val contentProg = "// summary: 相册月度趋势\nroot = Card([Html(html = \"$contentUri\")])"
        assertEquals(
            "// summary: Error\nroot = Markdown(\"Failed to generate the reply, please try again\")",
            OpenUiTurnNative.ensureValidProgram(contentProg, ReplyLanguage.ENGLISH),
        )
        assertEquals(
            "// summary: Erreur\nroot = Markdown(\"Échec de la génération de la réponse, veuillez réessayer\")",
            OpenUiTurnNative.ensureValidProgram(contentProg, ReplyLanguage.FRENCH),
        )
    }

    @Test
    fun `system prompt embeds full component allowlist and valid chat golden`() {
        val prompt = OpenUiTurnNative.SYSTEM_PROMPT
        RenderOpenUiValidator.ALLOWED_COMPONENTS.forEach { name ->
            assertTrue("系统提示词缺组件 $name", prompt.contains(name))
        }
        assertTrue(prompt.contains(OpenUiTurnNative.GOLDEN_CHAT_PROGRAM))
        assertNull(RenderOpenUiValidator.validateProgramToError(OpenUiTurnNative.GOLDEN_CHAT_PROGRAM))
    }
}
