package com.mamba.picme.features.chat

import com.mamba.picme.domain.chat.HtmlCardDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlCardDisplayTest {

    @Test
    fun `resolveDisplayMode and isDeclaredFullpage handle declaration height threshold and fallbacks`() {
        val threshold = 800
        val cases = listOf(
            Triple("fullpage", 200 to threshold, HtmlCardDisplayMode.FULLPAGE),
            Triple("fullpage", 0 to threshold, HtmlCardDisplayMode.FULLPAGE),
            Triple(" FullPage ", 100 to threshold, HtmlCardDisplayMode.FULLPAGE),
            Triple(null, 801 to threshold, HtmlCardDisplayMode.FULLPAGE),
            Triple("inline", 5000 to threshold, HtmlCardDisplayMode.FULLPAGE),
            Triple(null, threshold to threshold, HtmlCardDisplayMode.INLINE),
            Triple(null, 799 to threshold, HtmlCardDisplayMode.INLINE),
            Triple(null, 0 to threshold, HtmlCardDisplayMode.INLINE),
            Triple(null, -1 to threshold, HtmlCardDisplayMode.INLINE),
            Triple(null, 9999 to 0, HtmlCardDisplayMode.INLINE),
            Triple("banner", 100 to threshold, HtmlCardDisplayMode.INLINE),
            Triple("banner", 5000 to threshold, HtmlCardDisplayMode.FULLPAGE),
        )
        cases.forEach { (declared, heights, expected) ->
            assertEquals(
                "declared=$declared heights=$heights",
                expected,
                HtmlCardDisplay.resolveDisplayMode(declared, measuredHeightPx = heights.first, fullpageThresholdPx = heights.second),
            )
        }

        assertEquals(true, HtmlCardDisplay.isDeclaredFullpage("fullpage"))
        assertEquals(true, HtmlCardDisplay.isDeclaredFullpage(" FULLPAGE"))
        assertEquals(false, HtmlCardDisplay.isDeclaredFullpage("inline"))
        assertEquals(false, HtmlCardDisplay.isDeclaredFullpage(null))
    }
}
