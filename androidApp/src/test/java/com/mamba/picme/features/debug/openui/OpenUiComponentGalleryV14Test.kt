package com.mamba.picme.features.debug.openui

import com.mamba.picme.domain.chat.openui.OpenUiLayoutValidator
import com.mamba.picme.domain.chat.openui.OpenUiResult
import com.mamba.picme.domain.chat.openui.OpenUiSession
import com.mamba.picme.domain.chat.openui.OpenUiValue
import com.mamba.picme.domain.chat.openui.RenderOpenUiValidator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 调试画廊 v14 样例守卫：确保所有画廊样例名唯一、能通过 shared 引擎求值且满足服务端协议与布局门禁。
 */
class OpenUiComponentGalleryV14Test {

    @Test
    fun `v14 demos have unique names evaluate cleanly and pass protocol and layout gates`() = runTest {
        val allNames = openUiDemoGroups.flatMap { group -> group.demos.map { entry -> entry.name } }
        assertEquals("画廊样例名须唯一", allNames.size, allNames.distinct().size)

        openUiComponentDemosV14.forEach { entry ->
            val result = OpenUiSession(entry.program, tools = { _, _ -> OpenUiValue.Null }).prepare()
            assertTrue("引擎求值应成功：${entry.name}: $result", result is OpenUiResult.Rendered)
            val rendered = result as OpenUiResult.Rendered
            assertTrue("样例不应有求值错误：${entry.name}: ${rendered.errors}", rendered.errors.isEmpty())

            val protocolError = RenderOpenUiValidator.validateToError(entry.program)
            assertNull("协议校验应过：${entry.name}：$protocolError", protocolError)
            val layoutViolations = OpenUiLayoutValidator.validate(entry.program)
            assertTrue("布局门禁应过：${entry.name}：$layoutViolations", layoutViolations.isEmpty())
        }
    }
}
