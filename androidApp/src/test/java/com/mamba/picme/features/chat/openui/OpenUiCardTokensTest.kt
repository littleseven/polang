package com.mamba.picme.features.chat.openui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.domain.chat.openui.OpenUiTextRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v14 卡精致化 token 钉值（2026-11-29，spec《openui-card-refinement-design》§3 字阶 / §4 皮肤表）：
 * 卡内次级文字 alpha、StatRow 数字字阶与分隔线几何、Callout 导轨、Progress 轨道、柱图画布高，
 * 以及 [OpenUiCardTokens.captionStyle] / [OpenUiCardTokens.markdownTypography] 两个纯函数的
 * 卡内 / 卡外字阶切换。皮肤本身（哪个组件换用哪个 token）由后续任务接线，这里只钉数值不钉渲染。
 */
class OpenUiCardTokensTest {

    @Test
    fun `v14 alpha tokens are pinned`() {
        assertEquals(0.62f, OpenUiCardTokens.secondaryTextAlpha, 0f)
        assertEquals(0.8f, OpenUiCardTokens.calloutBodyAlpha, 0f)
        assertEquals(0.12f, OpenUiCardTokens.progressTrackAlpha, 0f)
    }

    @Test
    fun `stat value style is 28sp bold tnum with 34sp line height`() {
        val style = OpenUiCardTokens.statValueStyle
        assertEquals(28.sp, style.fontSize)
        assertEquals(34.sp, style.lineHeight)
        assertEquals("tnum", style.fontFeatureSettings)
        // 与 displayStyle 同源：Bold / 字距 0 / 默认字体族 / tnum 等宽数字
        assertEquals(FontWeight.Bold, style.fontWeight)
        assertEquals(0.sp, style.letterSpacing)
        assertEquals(FontFamily.Default, style.fontFamily)
    }

    @Test
    fun `stat autosize and divider geometry are pinned`() {
        assertEquals(20.sp, OpenUiCardTokens.statAutoSizeMin)
        assertEquals(2.sp, OpenUiCardTokens.statAutoSizeStep)
        assertEquals(36.dp, OpenUiCardTokens.statDividerHeight)
        assertEquals(8.dp, OpenUiCardTokens.statCellPadding)
        assertEquals(1.dp, OpenUiCardTokens.statDividerThickness)
    }

    @Test
    fun `callout rail progress and bar plot sizes are pinned`() {
        assertEquals(3.dp, OpenUiCardTokens.calloutRailWidth)
        assertEquals(6.dp, OpenUiCardTokens.progressHeight)
        assertEquals(3.dp, OpenUiCardTokens.progressCornerRadius)
        assertEquals(72.dp, OpenUiCardTokens.barPlotHeight)
    }

    @Test
    fun `callout surface geometry and action label style are pinned`() {
        assertEquals(12.dp, OpenUiCardTokens.calloutCornerRadius)
        assertEquals(6.dp, OpenUiCardTokens.calloutIconTitleGap)
        val style = OpenUiCardTokens.calloutActionStyle
        assertEquals(13.sp, style.fontSize)
        assertEquals(18.sp, style.lineHeight)
        assertEquals(FontWeight.SemiBold, style.fontWeight)
    }

    @Test
    fun `in card caption style is 13sp with 17sp line height`() {
        val style = OpenUiCardTokens.inCardCaptionStyle
        assertEquals(13.sp, style.fontSize)
        assertEquals(17.sp, style.lineHeight)
    }

    @Test
    fun `caption style keeps 12sp 16sp out of card and switches to 13sp 17sp in card`() {
        val outOfCard = OpenUiCardTokens.captionStyle(inCard = false)
        assertEquals(12.sp, outOfCard.fontSize)
        assertEquals(16.sp, outOfCard.lineHeight)

        val inCard = OpenUiCardTokens.captionStyle(inCard = true)
        assertEquals(13.sp, inCard.fontSize)
        assertEquals(17.sp, inCard.lineHeight)
        assertEquals(OpenUiCardTokens.inCardCaptionStyle, inCard)
    }

    @Test
    fun `markdown typography keeps 16sp 24sp out of card and switches to 15sp 22sp in card`() {
        val outOfCard = OpenUiCardTokens.markdownTypography(inCard = false)
        assertEquals(16.sp, outOfCard.fontSize)
        assertEquals(24.sp, outOfCard.lineHeight)

        val inCard = OpenUiCardTokens.markdownTypography(inCard = true)
        assertEquals(15.sp, inCard.fontSize)
        assertEquals(22.sp, inCard.lineHeight)
    }

    @Test
    fun `secondary caption applies only in card to CAPTION without explicit colorRole`() {
        // 卡内 CAPTION 且未显式声明 colorRole → 卡内次级字阶 / 颜色
        assertTrue(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = OpenUiTextRole.CAPTION, colorRole = null))

        // 卡外：维持现状（12/16 + onSurfaceVariant）
        assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = false, role = OpenUiTextRole.CAPTION, colorRole = null))

        // 显式 colorRole 一律胜出（含 SURFACE 这一弱色角色）：维持 12/16 + 映射色
        OpenUiColorRole.entries.forEach { colorRole ->
            assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = OpenUiTextRole.CAPTION, colorRole = colorRole))
        }

        // 非 CAPTION 角色与缺省角色（null → BODY）不受影响
        listOf(OpenUiTextRole.HEADLINE, OpenUiTextRole.SUBHEAD, OpenUiTextRole.BODY, null).forEach { role ->
            assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = role, colorRole = null))
        }
    }
}
