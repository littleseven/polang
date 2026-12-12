package com.mamba.picme.agent.core.intent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 路由器纯函数内核测试：门控 / pattern 捷径（含负面样例防劫持）/ 浏览器捷径 / 容错解析。
 */
class IntentRouterCoreTest {

    @Test
    fun `gating passes gallery queries and rejects chit-chat or bare view verbs`() {
        listOf(
            "找照片",
            "帮我统计一下截图数量",
            "打开相机",
            "看下我儿子的照片",
            "找一下视频",
        ).forEach { query ->
            assertTrue(IntentRouterCore.shouldRoute(query), "应放行: $query")
        }

        listOf(
            "今天天气怎么样",
            "你好",
            "给我讲个笑话",
            "你看这事怎么办",
            "帮我找个理由",
        ).forEach { query ->
            assertFalse(IntentRouterCore.shouldRoute(query), "应直通: $query")
        }
    }

    @Test
    fun `pattern shortcut matches view phrases and rejects negative or incomplete queries`() {
        listOf("看下我儿子的照片", "给我看去年夏天的照片", "找一下合照", "搜照片").forEach { query ->
            val hit = IntentRouterCore.matchPatternShortcut(query)
            assertNotNull(hit, "应命中捷径: $query")
            assertEquals(IntentId.VIEW_PHOTOS, hit.deliverable)
            assertEquals(1.0, hit.confidence)
        }

        listOf(
            "看看照片里有没有糊的",
            "照片有多少张",
            "把照片画成图",
            "照片清晰度怎么样",
            "今天天气怎么样",
            "照片",
            "看一下",
        ).forEach { query ->
            assertNull(IntentRouterCore.matchPatternShortcut(query), "不应命中捷径: $query")
        }
    }

    @Test
    fun `photo map shortcut targets map intent only for gallery map requests`() {
        val hit = IntentRouterCore.matchPhotoMapShortcut("在地图上看看我的照片")
        assertEquals(IntentId.PHOTO_MAP, hit?.deliverable)
        assertNull(IntentRouterCore.matchPhotoMapShortcut("今天天气地图怎么样"))
        assertNull(IntentRouterCore.matchPhotoMapShortcut("怎么接入地图服务"))
        assertEquals(IntentId.PHOTO_MAP, IntentRouterCore.matchPhotoMapShortcut("打开照片地图")?.deliverable)
        assertEquals(IntentId.PHOTO_MAP, IntentRouterCore.matchPhotoMapShortcut("用地图看看我的全部照片")?.deliverable)
    }

    @Test
    fun `photo map shortcut does not hijack filtered search or other intents`() {
        listOf(
            "找一下地图截图",
            "看看景区地图照片",
            "找上海地铁地图图片",
            "高德地图截图",
            "在地图上看看我儿子的照片",
            "在地图上找去年在上海拍的照片",
            "地图截图有多少张",
            "删掉地图照片",
            "把这张地图照片调亮",
            "为什么地图上看不到照片",
            "打开地图查这个地点",
            "打开地图定位",
            "去设置打开地图定位",
        ).forEach { query ->
            assertNull(IntentRouterCore.matchPhotoMapShortcut(query), "不应命中照片地图捷径: $query")
        }
    }

    @Test
    fun `browser shortcut matches urls and phrases while rejecting media nouns and negations`() {
        listOf(
            "用浏览器打开新浪体育 https://sports.sina.com.cn",
            "打开 https://example.com 看看",
            "https://sina.com 有什么新闻",
            "帮我看看 www.weibo.com 热搜",
            "用浏览器打开新浪体育",
            "打开网页版微博",
            "访问这个网站",
            "浏览一下网页",
            "用浏览器打开新浪体育吗",
        ).forEach { query ->
            val hit = IntentRouterCore.matchBrowserShortcut(query)
            assertNotNull(hit, "应命中浏览器捷径: $query")
            assertEquals(IntentId.BROWSE_WEB, hit.deliverable)
            assertEquals(1.0, hit.confidence)
            assertNull(hit.secondary)
            assertNull(hit.person)
            assertFalse(hit.isRefinement)
        }

        listOf(
            "看看浏览器截图的照片",
            "打开相册里的网页截图",
            "找一下存的产品图片 https://example.com",
            "看看浏览器里存的相片",
            "找一下浏览器下载的影片",
            "把相片上传到 https://example.com",
            "为什么打不开网页",
            "浏览器怎么用不了",
            "如何访问这个网站",
            "网页无法访问",
            "打开相机",
            "今天天气怎么样",
        ).forEach { query ->
            assertNull(IntentRouterCore.matchBrowserShortcut(query), "不应命中浏览器捷径: $query")
        }
    }

    @Test
    fun `parseRouterOutput parses valid payloads and rejects malformed inputs`() {
        val valid = IntentRouterCore.parseRouterOutput(
            """{"deliverable":"VIEW_PHOTOS","confidence":0.95,"isRefinement":false,""" +
                """"secondary":null,"person":"儿子","fromMs":null,"toMs":null,"label":null,"constraint":null}""",
        )
        assertNotNull(valid)
        assertEquals(IntentId.VIEW_PHOTOS, valid.deliverable)
        assertEquals(0.95, valid.confidence)
        assertEquals("儿子", valid.person)
        assertFalse(valid.isRefinement)
        assertNull(valid.secondary)

        val noisy = IntentRouterCore.parseRouterOutput("""好的，分类结果如下：{"deliverable":"OPEN_QA","confidence":0.9} 完毕""")
        assertNotNull(noisy)
        assertEquals(IntentId.OPEN_QA, noisy.deliverable)

        val withFace = IntentRouterCore.parseRouterOutput(
            """{"deliverable":"VIEW_PHOTOS","confidence":0.95,"isRefinement":false,""" +
                """"secondary":null,"person":null,"fromMs":null,"toMs":null,"label":null,"constraint":null,"hasFace":true}""",
        )
        assertNotNull(withFace)
        assertEquals(true, withFace.hasFace)

        val withoutFace = IntentRouterCore.parseRouterOutput("""{"deliverable":"VIEW_PHOTOS","confidence":0.9}""")
        assertNotNull(withoutFace)
        assertNull(withoutFace.hasFace)

        listOf(
            """{"deliverable":"FLY_TO_MOON","confidence":0.9}""",
            """{"deliverable":"VIEW_PHOTOS","confidence":0.9,"secondary":"DRAW_CHRT"}""",
            """{"deliverable":"OPEN_QA","confidence":1.5}""",
            """{"deliverable":"OPEN_QA","confidence":-0.1}""",
            """{"deliverable":"OPEN_QA"}""",
            "VIEW_PHOTOS",
            "",
        ).forEach { raw ->
            assertNull(IntentRouterCore.parseRouterOutput(raw), "应拒绝非法输出: $raw")
        }
    }
}
