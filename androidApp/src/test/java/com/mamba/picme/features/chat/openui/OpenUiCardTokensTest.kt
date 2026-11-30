package com.mamba.picme.features.chat.openui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.core.designsystem.OpenUiCardTokens as OpenUiTokenValues
import com.mamba.picme.domain.chat.openui.OpenUiTextRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenUI 卡内 token 钉值（v16「克制的深色」风格模板，设计语言 `OPENUI_CARD_DESIGN_LANGUAGE.md` §1.2 / §2 / §3 / §5）：
 * 七级字阶纯值（StatRow 数字 = DISPLAY 28/36、Callout 动作 12/18）、表面阶梯几何（hairline 1dp、Progress 4dp、
 * Tabs 容器 / 控件圆角、Tag 内边距）、图表皮肤（主色优先色板、未选中柱 0.30、绘图区 84dp）与 [OpenUiCardTokens.markdownTypography]
 * 的卡内 / 卡外切换。组合期字阶（[OpenUiCardTokens.textStyle] / [OpenUiCardTokens.microStyle]）依赖主题，不在 JUnit 钉值面。
 * 皮肤接线归渲染层：卡内 CAPTION 的「何时次级」归 [OpenUiCardTokens.isSecondaryCaption]、「怎么画」归 [OpenUiSecondaryCaptionText]。
 */
class OpenUiCardTokensTest {

    @Test
    fun `alpha tokens are pinned`() {
        assertEquals(0.62f, OpenUiCardTokens.secondaryTextAlpha, 0f)
        assertEquals(0.12f, OpenUiCardTokens.tagSoftAlpha, 0f)
        assertEquals(0.3f, OpenUiCardTokens.barUnselectedAlpha, 0f)
    }

    @Test
    fun `stat value style equals display scale 28sp bold tnum with 36sp line height`() {
        val style = OpenUiCardTokens.statValueStyle
        assertEquals(28.sp, style.fontSize)
        assertEquals(36.sp, style.lineHeight)
        assertEquals(OpenUiTokenValues.displayFontSize, style.fontSize)
        assertEquals(OpenUiTokenValues.displayLineHeight, style.lineHeight)
        assertEquals("tnum", style.fontFeatureSettings)
        assertEquals(FontWeight.Bold, style.fontWeight)
        assertEquals(0.sp, style.letterSpacing)
        assertEquals(FontFamily.Default, style.fontFamily)
    }

    @Test
    fun `seven level type scale raw values are pinned`() {
        assertEquals(28.sp, OpenUiTokenValues.displayFontSize)
        assertEquals(36.sp, OpenUiTokenValues.displayLineHeight)
        assertEquals(17.sp, OpenUiTokenValues.headlineFontSize)
        assertEquals(24.sp, OpenUiTokenValues.headlineLineHeight)
        assertEquals(14.sp, OpenUiTokenValues.subheadFontSize)
        assertEquals(20.sp, OpenUiTokenValues.subheadLineHeight)
        assertEquals(14.sp, OpenUiTokenValues.bodyFontSize)
        assertEquals(22.sp, OpenUiTokenValues.bodyLineHeight)
        assertEquals(12.sp, OpenUiTokenValues.captionFontSize)
        assertEquals(18.sp, OpenUiTokenValues.captionLineHeight)
        assertEquals(11.sp, OpenUiTokenValues.microFontSize)
        assertEquals(16.sp, OpenUiTokenValues.microLineHeight)
        assertEquals(20.sp, OpenUiTokenValues.bannerTitleFontSize)
        assertEquals(28.sp, OpenUiTokenValues.bannerTitleLineHeight)
    }

    @Test
    fun `stat autosize divider geometry and row padding are pinned`() {
        assertEquals(20.sp, OpenUiCardTokens.statAutoSizeMin)
        assertEquals(2.sp, OpenUiCardTokens.statAutoSizeStep)
        assertEquals(36.dp, OpenUiCardTokens.statDividerHeight)
        assertEquals(8.dp, OpenUiCardTokens.statCellPadding)
        assertEquals(1.dp, OpenUiCardTokens.statDividerThickness)
        assertEquals(2.dp, OpenUiCardTokens.statRowVerticalPadding)
    }

    @Test
    fun `surface ladder geometry is pinned`() {
        // hairline 分隔线 = 1dp（颜色由渲染侧取 outlineVariant）
        assertEquals(1.dp, OpenUiCardTokens.dividerThickness)
        // Tabs 分段控件：容器内边距 3 / 块间 2 / 圆角 10
        assertEquals(3.dp, OpenUiCardTokens.tabsContainerPadding)
        assertEquals(2.dp, OpenUiCardTokens.tabsItemGap)
        assertEquals(10.dp, OpenUiCardTokens.tabsCornerRadius)
        // 控件圆角 8 / 列表行圆角 12 + 内边距 12 / 追问行内边距 14 × 12
        assertEquals(8.dp, OpenUiCardTokens.controlCornerRadius)
        assertEquals(12.dp, OpenUiCardTokens.listRowCornerRadius)
        assertEquals(12.dp, OpenUiCardTokens.listRowPadding)
        assertEquals(14.dp, OpenUiCardTokens.followupRowPaddingH)
        assertEquals(12.dp, OpenUiCardTokens.followupRowPaddingV)
        // Tag 胶囊内边距 10 / 6
        assertEquals(10.dp, OpenUiCardTokens.tagPaddingH)
        assertEquals(6.dp, OpenUiCardTokens.tagPaddingV)
    }

    @Test
    fun `callout rail progress and bar plot sizes are pinned`() {
        assertEquals(3.dp, OpenUiCardTokens.calloutRailWidth)
        assertEquals(14.dp, OpenUiCardTokens.calloutContentPaddingH)
        assertEquals(12.dp, OpenUiCardTokens.calloutContentPaddingV)
        assertEquals(6.dp, OpenUiCardTokens.calloutBodyGap)
        assertEquals(4.dp, OpenUiCardTokens.progressHeight)
        assertEquals(2.dp, OpenUiCardTokens.progressCornerRadius)
        assertEquals(84.dp, OpenUiCardTokens.barPlotHeight)
    }

    @Test
    fun `callout surface geometry and action label style are pinned`() {
        assertEquals(12.dp, OpenUiCardTokens.calloutCornerRadius)
        assertEquals(6.dp, OpenUiCardTokens.calloutIconTitleGap)
        val style = OpenUiCardTokens.calloutActionStyle
        assertEquals(12.sp, style.fontSize)
        assertEquals(18.sp, style.lineHeight)
        assertEquals(FontWeight.SemiBold, style.fontWeight)
    }

    @Test
    fun `chart palette leads with primary then amber and gray`() {
        val palette = OpenUiCardTokens.chartPalette
        assertEquals(6, palette.size)
        assertEquals(OpenUiTokenValues.chartPrimary, palette[0])
        assertEquals(OpenUiTokenValues.chartAmber, palette[1])
        assertEquals(OpenUiTokenValues.chartGray, palette[2])
        assertEquals(palette.first(), OpenUiCardTokens.chartSingleSeries)
    }

    @Test
    fun `markdown typography keeps 16sp 24sp out of card and equals body scale in card`() {
        val outOfCard = OpenUiCardTokens.markdownTypography(inCard = false)
        assertEquals(16.sp, outOfCard.fontSize)
        assertEquals(24.sp, outOfCard.lineHeight)

        // 卡内 = BODY 14/22（v16 七级归一，原 15/22 中间值退役）
        val inCard = OpenUiCardTokens.markdownTypography(inCard = true)
        assertEquals(14.sp, inCard.fontSize)
        assertEquals(22.sp, inCard.lineHeight)
    }

    @Test
    fun `secondary caption applies only in card to CAPTION without explicit colorRole`() {
        assertTrue(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = OpenUiTextRole.CAPTION, colorRole = null))

        assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = false, role = OpenUiTextRole.CAPTION, colorRole = null))

        // 显式 colorRole 一律胜出（含 SURFACE 这一弱色角色）
        OpenUiColorRole.entries.forEach { colorRole ->
            assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = OpenUiTextRole.CAPTION, colorRole = colorRole))
        }

        listOf(OpenUiTextRole.HEADLINE, OpenUiTextRole.SUBHEAD, OpenUiTextRole.BODY, null).forEach { role ->
            assertFalse(OpenUiCardTokens.isSecondaryCaption(inCard = true, role = role, colorRole = null))
        }
    }
}
