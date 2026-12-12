package com.mamba.picme.features.chat

import com.mamba.picme.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserActionFormatterTest {

    @Test
    fun `browserActionSpec maps actions truncates long args and guards null placeholder`() {
        assertEquals(BrowserActionSpec(R.string.browser_action_open, "https://a.com"), browserActionSpec("open", null, "https://a.com"))
        assertEquals(BrowserActionSpec(R.string.browser_action_navigate, "https://b.com"), browserActionSpec("navigate", null, "https://b.com"))
        assertEquals(BrowserActionSpec(R.string.browser_action_click, "button.x"), browserActionSpec("click", "button.x", null))
        assertEquals(BrowserActionSpec(R.string.browser_action_type, "hello"), browserActionSpec("type", "input", "hello"))
        assertEquals(BrowserActionSpec(R.string.browser_action_extract, null), browserActionSpec("extract", null, null))
        assertEquals(BrowserActionSpec(R.string.browser_action_screenshot, null), browserActionSpec("screenshot", null, null))
        assertEquals(BrowserActionSpec(R.string.browser_action_navigate, null), browserActionSpec("hover", null, null))

        val long = "x".repeat(100)
        val truncated = browserActionSpec("type", "input", long)
        assertEquals(24, truncated.arg!!.length)
        assertTrue(truncated.arg!!.endsWith("..."))
        assertEquals(long.take(21), truncated.arg!!.take(21))

        val exact = "y".repeat(24)
        assertEquals(exact, browserActionSpec("navigate", null, exact).arg)

        val nullClick = browserActionSpec("click", null, null)
        assertEquals(R.string.browser_action_click, nullClick.templateRes)
        assertNull(nullClick.arg)
        val source = java.io.File("src/main/java/com/mamba/picme/features/chat/BrowserActionFormatter.kt").readText()
        assertTrue(source.contains("?: context.getString(spec.templateRes, \"\")"))
    }
}
