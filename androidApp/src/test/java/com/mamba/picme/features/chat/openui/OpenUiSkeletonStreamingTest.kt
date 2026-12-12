package com.mamba.picme.features.chat.openui

import com.mamba.picme.domain.chat.openui.OpenUiResult
import com.mamba.picme.domain.chat.openui.OpenUiSession
import com.mamba.picme.domain.chat.openui.OpenUiToolResolver
import com.mamba.picme.domain.chat.openui.OpenUiValue
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiSkeletonStreamingTest {

    private val emptyResolver = OpenUiToolResolver { _, _ -> OpenUiValue.Null }

    private suspend fun previewChildren(program: String): List<OpenUiValue> {
        val session = OpenUiSession(program, emptyResolver, forwardRefSkeletons = true)
        val result = session.prepare()
        return ((result as OpenUiResult.Rendered).root.props["children"] as OpenUiValue.Arr).v
    }

    @Test
    fun `streaming mode keeps skeleton slots until definition arrives while terminal mode yields none`() = runTest {
        val allSkeletons = previewChildren("root = Card([header, chart, footer])")
        assertEquals(
            listOf("header", "chart", "footer"),
            allSkeletons.filterIsInstance<OpenUiValue.Skeleton>().map { it.refName },
        )

        val partial = previewChildren("root = Card([header, footer])\nfooter = Text(\"共 3 张\", \"CAPTION\")")
        assertEquals(2, partial.size)
        assertEquals("header", (partial[0] as OpenUiValue.Skeleton).refName)
        val arrived = partial[1] as OpenUiValue.ComponentVal
        assertEquals("Text", arrived.type)
        assertEquals("共 3 张", (arrived.props["text"] as OpenUiValue.Str).v)

        val terminalResult = OpenUiSession("root = Card([header, body])", emptyResolver).prepare()
        assertTrue(terminalResult is OpenUiResult.Rendered)
        assertTrue(((terminalResult as OpenUiResult.Rendered).root.props["children"] as OpenUiValue.Arr).v.isEmpty())
    }
}
