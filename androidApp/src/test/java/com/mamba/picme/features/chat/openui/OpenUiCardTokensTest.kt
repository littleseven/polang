package com.mamba.picme.features.chat.openui

import androidx.compose.ui.text.TextStyle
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
 * 以及卡内 CAPTION 字阶合成 [OpenUiCardTokens.captionTextStyle]（纯函数：base 只叠字号 / 行高 13/17，
 * 字重 / 字距 / 字体族随 base）与 [OpenUiCardTokens.markdownTypography] 的卡内 / 卡外切换。
 * 皮肤接线已随 v14 落到渲染层：卡内 CAPTION 的「何时次级」归 [OpenUiCardTokens.isSecondaryCaption]、
 * 「怎么画」归 [OpenUiSecondaryCaptionText] 一处，这里只钉数值不钉渲染。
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
    fun `stat autosize divider geometry and row padding are pinned`() {
        assertEquals(20.sp, OpenUiCardTokens.statAutoSizeMin)
        assertEquals(2.sp, OpenUiCardTokens.statAutoSizeStep)
        assertEquals(36.dp, OpenUiCardTokens.statDividerHeight)
        assertEquals(8.dp, OpenUiCardTokens.statCellPadding)
        assertEquals(1.dp, OpenUiCardTokens.statDividerThickness)
        // StatRow 整体上下呼吸（原渲染侧写死 padding(vertical = 2.dp)）
        assertEquals(2.dp, OpenUiCardTokens.statRowVerticalPadding)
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

    // v14 评审修复 C：captionStyle(inCard) / outOfCardCaptionStyle 无生产调用方、已删——卡外 CAPTION 12/16 只在
    // textStyle(CAPTION) 定义一次；卡内 = base 叠 inCardCaptionStyle（captionTextStyle），base 的字重 / 字距 / 字体族保留
    @Test
    fun `caption text style bumps only size and line height to 13sp 17sp in card`() {
        // base = 主题 labelSmall 的 JUnit 替身（12 / 16 / Medium / 0.5sp 字距 / SansSerif）
        val base = TextStyle(
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.5.sp,
            fontFamily = FontFamily.SansSerif,
        )
        val inCard = OpenUiCardTokens.captionTextStyle(base = base, inCard = true)
        assertEquals(13.sp, inCard.fontSize)
        assertEquals(17.sp, inCard.lineHeight)
        // base 的字重 / 字距 / 字体族原样保留（merge 只写 [inCardCaptionStyle] 的字号 / 行高）
        assertEquals(FontWeight.Medium, inCard.fontWeight)
        assertEquals(0.5.sp, inCard.letterSpacing)
        assertEquals(FontFamily.SansSerif, inCard.fontFamily)
        // 叠进去的正是 inCardCaptionStyle 那份 13/17
        assertEquals(OpenUiCardTokens.inCardCaptionStyle.fontSize, inCard.fontSize)
        assertEquals(OpenUiCardTokens.inCardCaptionStyle.lineHeight, inCard.lineHeight)
    }

    @Test
    fun `caption text style returns the base unchanged out of card`() {
        val base = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
        assertEquals(base, OpenUiCardTokens.captionTextStyle(base = base, inCard = false))
        // 卡外 CAPTION 字阶仍是 12/16（与 textStyle(CAPTION) 同值；不再有独立的 outOfCard 值）
        assertEquals(12.sp, base.fontSize)
        assertEquals(16.sp, base.lineHeight)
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
