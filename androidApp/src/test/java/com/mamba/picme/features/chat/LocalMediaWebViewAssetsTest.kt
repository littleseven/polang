package com.mamba.picme.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMediaWebViewAssetsTest {

    @Test
    fun `rewriteMediaRefs extractMediaIds and reserved invalid host enforce media sandbox`() {
        assertTrue(LocalMediaWebViewAssets.MEDIA_HOST.endsWith(".invalid"))
        assertEquals("https://" + LocalMediaWebViewAssets.MEDIA_HOST, LocalMediaWebViewAssets.MEDIA_URL_PREFIX)

        val rewritten = LocalMediaWebViewAssets.rewriteMediaRefs(
            """<img src="media://123"><video src="media://456" poster="media://789"></video><img src="media://-10000211391">"""
        )
        assertTrue(rewritten.contains("""src="https://polang-media.invalid/media/123""""))
        assertTrue(rewritten.contains("""src="https://polang-media.invalid/media/456""""))
        assertTrue(rewritten.contains("""poster="https://polang-media.invalid/media/789""""))
        assertTrue(rewritten.contains("""src="https://polang-media.invalid/media/-10000211391""""))
        assertFalse(rewritten.contains("media://"))
        assertEquals(rewritten, LocalMediaWebViewAssets.rewriteMediaRefs(rewritten))

        listOf(
            """<div><img src="https://example.com/a.png"></div>""",
            """<img src="media://abc"><img src="media://">""",
            """<img src="media://123abc">""",
        ).forEach { unchanged ->
            assertEquals(unchanged, LocalMediaWebViewAssets.rewriteMediaRefs(unchanged))
        }

        assertEquals(
            listOf(7L, -3L),
            LocalMediaWebViewAssets.extractMediaIds("""<img src="media://7"><img src="media://-3"><video src="media://7"></video><img src="media://12abc">"""),
        )
        assertEquals(emptyList<Long>(), LocalMediaWebViewAssets.extractMediaIds("<div>hello</div>"))
    }

    @Test
    fun `parseMediaId and parseMediaRefId accept valid ids and reject malformed or overflowing inputs`() {
        mapOf(
            "123" to 123L,
            "-10000211391" to -10000211391L,
            "123/" to 123L,
            "123//" to 123L,
            "007" to 7L,
            "/123" to null,
            "a/123" to null,
            "99999999999999999999" to null,
            "abc" to null,
            "" to null,
        ).forEach { (raw, expected) ->
            assertEquals("parseMediaId($raw)", expected, LocalMediaWebViewAssets.parseMediaId(raw))
        }

        mapOf(
            "media://123" to 123L,
            "media://-10000211391" to -10000211391L,
            "media://123/" to 123L,
            "media://abc" to null,
            "media://" to null,
            "media://99999999999999999999" to null,
            "https://polang-media.invalid/media/123" to null,
        ).forEach { (raw, expected) ->
            assertEquals("parseMediaRefId($raw)", expected, LocalMediaWebViewAssets.parseMediaRefId(raw))
        }
    }

    @Test
    fun `mediaViewUrl and parseMediaViewId round-trip valid ids and reject malformed urls`() {
        assertEquals("polang-media-view://42", LocalMediaWebViewAssets.mediaViewUrl(42))
        assertEquals(123L, LocalMediaWebViewAssets.parseMediaViewId(LocalMediaWebViewAssets.mediaViewUrl(123)))
        assertEquals(-10000211391L, LocalMediaWebViewAssets.parseMediaViewId(LocalMediaWebViewAssets.mediaViewUrl(-10000211391)))

        listOf(
            "polang-media-view://abc",
            "polang-media-view://",
            "https://polang-media.invalid/media/123",
            "media://123",
        ).forEach { bad ->
            assertEquals("url=$bad", null, LocalMediaWebViewAssets.parseMediaViewId(bad))
        }
    }
}
