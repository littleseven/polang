package com.mamba.picme.agent.core.inference.remote

import com.mamba.picme.agent.core.model.config.AssistantPersona
import com.mamba.picme.agent.core.model.context.RenderEnvironment
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PromptSuffixTest {

    private val today = "2026-08-22"

    @Test
    fun `buildPromptSuffix orders date renderEnvironment persona and reply language segments`() {
        val defaultZh = RemoteChatEngine.buildPromptSuffix(AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE, today)
        assertTrue(defaultZh.contains("当前日期：2026-08-22"))
        assertTrue(defaultZh.contains("始终用简体中文回复"))
        assertFalse(defaultZh.contains("【HTML 卡片渲染环境】"))

        val warmZh = RemoteChatEngine.buildPromptSuffix(AssistantPersona.WARM, ReplyLanguage.SIMPLIFIED_CHINESE, today)
        assertTrue(warmZh.indexOf("温暖贴心") in (warmZh.indexOf("当前日期") + 1) until warmZh.indexOf("始终用简体中文回复"))

        val conciseEn = RemoteChatEngine.buildPromptSuffix(AssistantPersona.CONCISE, ReplyLanguage.ENGLISH, today)
        assertTrue(conciseEn.contains("crisp and efficient") && conciseEn.contains("Always reply to the user in English"))
        assertFalse(conciseEn.contains("简洁干练"))

        val traditional = RemoteChatEngine.buildPromptSuffix(AssistantPersona.DEFAULT, ReplyLanguage.TRADITIONAL_CHINESE, today)
        assertTrue(traditional.contains("始終用繁體中文回覆"))

        val env = RenderEnvironment(
            deviceType = "Android 手机",
            screenWidthDp = 400,
            screenHeightDp = 890,
            screenWidthPx = 1200,
            screenHeightPx = 2670,
            cardContentWidthCssPx = 352,
            cardSuggestedHeightCssPx = 587,
            previewCardHeightCssPx = 445,
            fullpageThresholdCssPx = 890,
        )
        val withEnv = RemoteChatEngine.buildPromptSuffix(
            AssistantPersona.DEFAULT, ReplyLanguage.SIMPLIFIED_CHINESE, today, renderEnvironment = env,
        )
        assertTrue(withEnv.contains("352 CSS px") && withEnv.contains("587 CSS px") && withEnv.contains("445 CSS px") && withEnv.contains("890 CSS px"))
        assertTrue(withEnv.indexOf("【HTML 卡片渲染环境】") in (withEnv.indexOf("当前日期") + 1) until withEnv.indexOf("App 界面语言为简体中文"))
    }
}
