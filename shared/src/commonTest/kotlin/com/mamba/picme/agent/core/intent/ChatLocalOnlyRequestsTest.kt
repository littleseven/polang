package com.mamba.picme.agent.core.intent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 端侧专属请求的判定（AI 清理在云端 Agent 会话里不可用 → 清理类说法一律走本地循环；清理对话的接续指令同理）。 */
class ChatLocalOnlyRequestsTest {

    @Test
    fun `isLocalOnly matches gallery cleanup phrasings and ignores unrelated requests`() {
        listOf(
            "帮我清理相册",
            "相册太乱了，整理相册",
            "手机空间不够了",
            "帮我腾出空间",
            "释放空间",
            "空间满了，怎么办",
            "相册太乱",
            "相册太乱了",
            "删掉重复照片",
            "删除重复的照片",
            "重复照片太多了",
            "空间去哪了",
            "手机空间被什么占了",
            "存储被照片占满了",
            "Clean up my gallery",
            "clean up my photos",
            "tidy up my album",
            "free up space",
            "Free up storage on my phone",
            "remove duplicate photos",
            "libera espacio",
            "limpiar mi galería",
            "limpiar el álbum",
            "hacer sitio",
            "nettoyer mon album",
            "nettoyer la galerie",
            "libérer de l'espace",
            "faire de la place",
        ).forEach { text -> assertTrue(ChatLocalOnlyRequests.isLocalOnly(text), "应判为端侧处理：$text") }

        listOf(
            "找一下去年夏天的照片",
            "给我一份相册健康报告",
            "有多少张照片",
            "把这张图调亮一点",
            "今天天气怎么样",
            "",
            "整理照片",
            "clean up this table",
            "tidy up the layout",
            "delete the repeated rows in the sheet",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isLocalOnly(text), "不应拦截：$text") }
    }

    @Test
    fun `isFollowUp matches chinese and latin go-ahead phrases within length caps`() {
        listOf(
            "执行吧", "好的", "可以", "行", "同意", "就按这个方案来", "删除吧", "对，执行吧",
            "开始", "继续", "批准", "确认", "清理", "好", "是", "嗯",
            "執行吧", "開始", "繼續", "確認", "刪除吧",
            "  执行吧  ", "好的！", "～开始～", "…继续…", "执行吧。", "同意—",
            "Go ahead", "do it", "run it", "proceed", "start", "continue", "confirm", "approve",
            "yes", "OK", "okay", "sure", "looks good", "sounds good", "delete them", "go",
            "yes please, do it", "OK, go ahead with it",
            "adelante", "hazlo", "sí", "vale", "sigue", "continúa", "limpia", "borra",
            "vas-y", "fais-le", "oui", "d'accord", "nettoie", "allez-y",
        ).forEach { text -> assertTrue(ChatLocalOnlyRequests.isFollowUp(text), "应判为接续指令：$text") }

        listOf(
            "可以帮我P一下这张图吗", "可以吗", "执行了吗", "好的，帮我把这张图调亮一点",
            "帮我找一下去年夏天在海边拍的照片", "把这张照片调亮一点然后裁成正方形",
            "book a flight", "adjust exposure", "yesterday", "Valencia photos",
            "measure this", "can you make this photo brighter",
            "", "   ", "好的好的好的好的好的好的好的好的好的好的好的好的好的好的好的",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isFollowUp(text), "不应判为接续指令：$text") }

        val twelveChars = "执行执行执行执行执行执行"
        val thirteenChars = "执行执行执行执行执行执行吧"
        assertEquals(12, twelveChars.length)
        assertEquals(13, thirteenChars.length)
        assertTrue(ChatLocalOnlyRequests.isFollowUp(twelveChars))
        assertFalse(ChatLocalOnlyRequests.isFollowUp(thirteenChars))

        val sixWords = "yes please do it right now"
        val thirtyOneChars = "please go ahead immediately now"
        assertEquals(6, sixWords.split(" ").size)
        assertTrue(ChatLocalOnlyRequests.isFollowUp("yes please do it right"))
        assertEquals(5, thirtyOneChars.split(" ").size)
        assertEquals(31, thirtyOneChars.length)
        assertTrue(ChatLocalOnlyRequests.isFollowUp("please go ahead immediately"))
        assertFalse(ChatLocalOnlyRequests.isFollowUp(sixWords))
        assertFalse(ChatLocalOnlyRequests.isFollowUp(thirtyOneChars))
    }

    @Test
    fun `staysLocal keeps a follow-up local only when the session already has cleanup cards`() {
        assertTrue(ChatLocalOnlyRequests.staysLocal("执行吧", sessionHasCleanupCards = true))
        assertTrue(ChatLocalOnlyRequests.staysLocal("go ahead", sessionHasCleanupCards = true))
        assertFalse(ChatLocalOnlyRequests.staysLocal("执行吧", sessionHasCleanupCards = false))
        assertFalse(ChatLocalOnlyRequests.staysLocal("go ahead", sessionHasCleanupCards = false))
        assertTrue(ChatLocalOnlyRequests.staysLocal("帮我清理相册", sessionHasCleanupCards = false))
        assertTrue(ChatLocalOnlyRequests.staysLocal("相册太乱了", sessionHasCleanupCards = true))
        assertFalse(ChatLocalOnlyRequests.staysLocal("找一下去年夏天的照片", sessionHasCleanupCards = true))
    }
}
