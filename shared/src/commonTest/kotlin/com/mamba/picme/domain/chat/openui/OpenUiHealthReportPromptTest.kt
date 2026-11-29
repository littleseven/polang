package com.mamba.picme.domain.chat.openui

import kotlin.test.Test
import kotlin.test.assertTrue

class OpenUiHealthReportPromptTest {
    @Test
    fun healthReportsLeadWithScoreAndProgressBeforeDetails() {
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("健康/评分报告"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("评分值 + Progress(评分)"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("不得只罗列统计和警告"))
        assertTrue(OpenUiPromptAssets.DSL_RULES.contains("无现成评分时"))
    }
}
