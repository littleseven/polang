package com.mamba.picme.agent.core.intent

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

/** 端侧专属请求的判定（AI 清理在云端 Agent 会话里不可用 → 清理类说法一律走本地循环；清理对话的接续指令同理）。 */
class ChatLocalOnlyRequestsTest {

    @Test
    fun `cleanup requests stay on device even when the cloud agent is enabled`() {
        listOf(
            "帮我清理相册",
            "相册太乱了，整理相册",
            "手机空间不够了",
            "帮我腾出空间",
            "释放空间",
            "空间满了，怎么办",
        ).forEach { text -> assertTrue(ChatLocalOnlyRequests.isLocalOnly(text), "应判为端侧处理：$text") }
    }

    @Test
    fun `phrasings the feature itself advertises stay on device`() {
        // 路由器 / 工具描述里引用的说法不带「清理」二字：真机实证云端开关开着时它们被送去云端，只回一段相册盘点
        listOf(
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
    }

    @Test
    fun `other requests are not intercepted`() {
        listOf(
            "找一下去年夏天的照片",
            "给我一份相册健康报告",
            "有多少张照片",
            "把这张图调亮一点",
            "今天天气怎么样",
            "",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isLocalOnly(text), "不应拦截：$text") }
    }

    @Test
    fun `cleanup phrases stay tied to the gallery and leave unrelated tidy-ups alone`() {
        // 「整理照片」是普通相册请求（云端可答）；英文 / 西语 / 法语的说法都带着「我的相册 / 空间」才命中
        listOf(
            "整理照片",
            "clean up this table",
            "tidy up the layout",
            "delete the repeated rows in the sheet",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isLocalOnly(text), "不应拦截：$text") }
    }

    @Test
    fun `chinese go-ahead replies count as follow-ups when the whole sentence is made of go-ahead words`() {
        // 简体 / 繁体：整句都能被「判定词 ∪ 填充词」的词表切开，且至少一个判定词（整句匹配，不看首尾标点与空白）
        listOf(
            "执行吧",
            "好的",
            "可以",
            "行",
            "同意",
            "就按这个方案来",
            "删除吧",
            "对，执行吧",
            "开始",
            "继续",
            "批准",
            "确认",
            "清理",
            "好",
            "是",
            "嗯",
            "執行吧",
            "開始",
            "繼續",
            "確認",
            "刪除吧",
            "  执行吧  ",
            "好的！",
            "～开始～",
            "…继续…",
            "执行吧。",
            "同意—",
        ).forEach { text -> assertTrue(ChatLocalOnlyRequests.isFollowUp(text), "应判为接续指令：$text") }
    }

    @Test
    fun `chinese requests are not follow-ups even when they contain a go-ahead word`() {
        // 「可以帮我P一下这张图吗」（13 字）是修图请求，不是对清理方案的放行；「可以吗」「执行了吗」是问句
        listOf(
            "可以帮我P一下这张图吗",
            "可以吗",
            "执行了吗",
            "好的，帮我把这张图调亮一点",
            "帮我找一下去年夏天在海边拍的照片",
            "把这张照片调亮一点然后裁成正方形",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isFollowUp(text), "不应判为接续指令：$text") }
    }

    @Test
    fun `latin go-ahead replies count as follow-ups only as whole words`() {
        // 英 / 西 / 法：按词整段匹配，不分大小写；「yes please, do it」17 个字符、「OK, go ahead with it」都要算
        listOf(
            "Go ahead",
            "do it",
            "run it",
            "proceed",
            "start",
            "continue",
            "confirm",
            "approve",
            "yes",
            "OK",
            "okay",
            "sure",
            "looks good",
            "sounds good",
            "delete them",
            "go",
            "yes please, do it",
            "OK, go ahead with it",
            "adelante",
            "hazlo",
            "sí",
            "vale",
            "sigue",
            "continúa",
            "limpia",
            "borra",
            "vas-y",
            "fais-le",
            "oui",
            "d'accord",
            "nettoie",
            "allez-y",
        ).forEach { text -> assertTrue(ChatLocalOnlyRequests.isFollowUp(text), "应判为接续指令：$text") }
    }

    @Test
    fun `latin text that merely contains go-ahead letters is not a follow-up`() {
        // 旧规则 contains 子串：「book a flight」命中 ok、「adjust exposure」命中 sure、「yesterday」命中 yes、
        // 「Valencia photos」命中 vale——这些是完整请求，不是接续指令
        listOf(
            "book a flight",
            "adjust exposure",
            "yesterday",
            "Valencia photos",
            "measure this",
            "can you make this photo brighter",
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isFollowUp(text), "不应判为接续指令：$text") }
    }

    @Test
    fun `empty text and longer messages are not follow-ups`() {
        listOf(
            "",
            "   ",
            "好的好的好的好的好的好的好的好的好的好的好的好的好的好的好的", // 30 字：是完整的一句话，不是一句接续指令
        ).forEach { text -> assertFalse(ChatLocalOnlyRequests.isFollowUp(text), "不应判为接续指令：$text") }
    }

    @Test
    fun `follow-ups are cut off by the length caps`() {
        // 中文 ≤ 12 个字：「执行」×6 正好 12 字，加一个「吧」13 字就超了
        val twelveChars = "执行执行执行执行执行执行"
        val thirteenChars = "执行执行执行执行执行执行吧"
        assertEquals(12, twelveChars.length)
        assertEquals(13, thirteenChars.length)
        assertTrue(ChatLocalOnlyRequests.isFollowUp(twelveChars))
        assertFalse(ChatLocalOnlyRequests.isFollowUp(thirteenChars))

        // 拉丁 ≤ 5 个词、≤ 30 个字符：6 个词超了；5 个词但 31 个字符也超了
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
        // 接续指令 + 本会话已有清理方案卡 / 战报卡 → 留在本地（云端没有 execute_cleanup_plan）
        assertTrue(ChatLocalOnlyRequests.staysLocal("执行吧", sessionHasCleanupCards = true))
        assertTrue(ChatLocalOnlyRequests.staysLocal("go ahead", sessionHasCleanupCards = true))
        // 接续指令但没有清理卡：「继续」可能在说别的事 → 照常上云
        assertFalse(ChatLocalOnlyRequests.staysLocal("执行吧", sessionHasCleanupCards = false))
        assertFalse(ChatLocalOnlyRequests.staysLocal("go ahead", sessionHasCleanupCards = false))
        // 清理类说法：有没有卡都留在本地
        assertTrue(ChatLocalOnlyRequests.staysLocal("帮我清理相册", sessionHasCleanupCards = false))
        assertTrue(ChatLocalOnlyRequests.staysLocal("相册太乱了", sessionHasCleanupCards = true))
        // 普通文本：有清理卡也照常上云
        assertFalse(ChatLocalOnlyRequests.staysLocal("找一下去年夏天的照片", sessionHasCleanupCards = true))
    }
}
