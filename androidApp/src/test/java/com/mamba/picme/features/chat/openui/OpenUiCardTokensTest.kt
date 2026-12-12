package com.mamba.picme.features.chat.openui

import androidx.compose.ui.unit.sp
import com.mamba.picme.domain.chat.openui.OpenUiTextRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenUI 卡内排版与次级说明判定逻辑测试。
 */
class OpenUiCardTokensTest {

    @Test
    fun `markdown typography switches between out of card and in card body scale`() {
        val outOfCard = OpenUiCardTokens.markdownTypography(inCard = false)
        assertEquals(16.sp, outOfCard.fontSize)
        assertEquals(24.sp, outOfCard.lineHeight)

        val inCard = OpenUiCardTokens.markdownTypography(inCard = true)
        assertEquals(14.sp, inCard.fontSize)
        assertEquals(22.sp, inCard.lineHeight)
    }

    @Test
    fun `secondary caption applies only in card to CAPTION without explicit colorRole`() {
        assertTrue(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = OpenUiTextRole.CAPTION, colorRole = null))
        assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = false, role = OpenUiTextRole.CAPTION, colorRole = null))

        OpenUiColorRole.entries.forEach { colorRole ->
            assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = OpenUiTextRole.CAPTION, colorRole = colorRole))
        }

        listOf(OpenUiTextRole.HEADLINE, OpenUiTextRole.SUBHEAD, OpenUiTextRole.BODY, null).forEach { role ->
            assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = role, colorRole = null))
        }
    }
}
