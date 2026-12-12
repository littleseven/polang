package com.mamba.picme.features.chat.openui

import androidx.compose.ui.unit.dp
import com.mamba.picme.core.designsystem.Spacing
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenUiSpacingTokensTest {

    @Test
    fun `spacingDpOf maps official tiers legacy aliases and fallbacks`() {
        val cases = listOf(
            "none" to 0.dp,
            "xs" to Spacing.xs,
            "s" to Spacing.sm,
            "m" to Spacing.md,
            "l" to Spacing.lg,
            "xl" to Spacing.xl,
            "2xl" to Spacing.xxl,
            "COMPACT" to Spacing.xs,
            "STANDARD" to Spacing.md,
            "COMFORTABLE" to Spacing.lg,
            null to Spacing.md,
            "huge" to Spacing.md,
        )
        cases.forEach { (token, expected) ->
            assertEquals("token=$token", expected, OpenUiCardTokens.spacingDpOf(token))
        }
    }
}
