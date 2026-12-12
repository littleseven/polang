package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiStreamingBudgetTest {

    @Test
    fun `shouldContinuePreviewParsing enforces inclusive budget boundary`() {
        assertEquals(24_000, PREVIEW_PARSE_BUDGET_CHARS)
        assertTrue(shouldContinuePreviewParsing(PREVIEW_PARSE_BUDGET_CHARS - 1))
        assertTrue(shouldContinuePreviewParsing(PREVIEW_PARSE_BUDGET_CHARS))
        assertFalse(shouldContinuePreviewParsing(PREVIEW_PARSE_BUDGET_CHARS + 1))
        assertTrue(shouldContinuePreviewParsing(programLength = 10, budgetChars = 10))
        assertFalse(shouldContinuePreviewParsing(programLength = 11, budgetChars = 10))
    }
}
