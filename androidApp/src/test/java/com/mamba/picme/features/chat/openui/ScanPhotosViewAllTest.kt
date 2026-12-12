package com.mamba.picme.features.chat.openui

import com.mamba.picme.data.local.HandleLookup
import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.OpenUiValue
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanPhotosViewAllTest {

    @Test
    fun `parseScanPhotoIds and handle and projected id extractors handle valid legacy and invalid inputs`() {
        listOf(null, "not-json", "{\"unexpected\":true}", "[]").forEach { payload ->
            assertNull("payload=$payload", parseScanPhotoIds(payload))
        }

        val fullPayload = (1L..150L).joinToString(prefix = "[", postfix = "]") { id ->
            """{"id":$id,"captureDate":1700000000000,"mediaType":"PHOTO"}"""
        }
        val ids = parseScanPhotoIds(fullPayload)
        assertEquals(150, ids?.size)
        assertEquals(1L, ids?.first())
        assertEquals(150L, ids?.last())

        assertEquals(listOf(7L), parseScanPhotoIds("""[{"id":7,"captureDate":1700000000000}]"""))

        val program = """
            photos = Query("local_handle", { handle: "local://scan/5e2de79235c6#photos" }, [])
            videos = Query("local_handle", { handle: "local://scan/a1b2c3d4e5f6#videos" }, [])
            buckets = Query("local_handle", { handle: "local://scan/0000000000ab#histogram" }, [])
        """.trimIndent()
        assertEquals(listOf("5e2de79235c6"), extractScanPhotoHandleIds(program))
        assertEquals(emptyList<String>(), extractScanPhotoHandleIds("root = Card([])"))

        val values = listOf(
            OpenUiValue.Arr(
                listOf(
                    OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(11.0), "date" to OpenUiValue.Str("2026-06"))),
                    OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(22.0))),
                    OpenUiValue.Str("not-an-object"),
                ),
            ),
            OpenUiValue.Arr(listOf(OpenUiValue.Obj(mapOf("id" to OpenUiValue.Num(11.0))))),
        )
        assertEquals(listOf(11L, 22L), extractProjectedPhotoIds(values))
    }

    @Test
    fun `resolveCardFullPhotoUris prefers handle entries over projection and falls back when missing`() = runTest {
        val payload = (1L..139L).joinToString(prefix = "[", postfix = "]") { id ->
            """{"id":$id,"captureDate":1700000000000,"mediaType":"PHOTO"}"""
        }
        val resolver = object : OpenUiPhotoResolver {
            override suspend fun resolve(photoId: Long): OpenUiPhoto =
                OpenUiPhoto(uri = "content://media/$photoId", faceFocusY = null)
        }
        val hitLookup = object : HandleLookup {
            override suspend fun payloadOf(domain: String, handleId: String): String? =
                if (domain == OpenUiContract.DOMAIN_SCAN && handleId == "5e2de79235c6") payload else null
        }
        val uris = resolveCardFullPhotoUris(
            handleLookup = hitLookup,
            photoResolver = resolver,
            programText = """photos = Query("local_handle", { handle: "local://scan/5e2de79235c6#photos" }, [])""",
            projectedIds = listOf(1L, 2L),
        )
        assertEquals(139, uris.size)
        assertEquals("content://media/1", uris.first())
        assertEquals("content://media/139", uris.last())

        val missLookup = object : HandleLookup {
            override suspend fun payloadOf(domain: String, handleId: String): String? = null
        }
        val fallbackUris = resolveCardFullPhotoUris(
            handleLookup = missLookup,
            photoResolver = resolver,
            programText = """photos = Query("local_handle", { handle: "local://scan/deadbeef0000#photos" }, [])""",
            projectedIds = listOf(7L, 8L),
        )
        assertEquals(listOf("content://media/7", "content://media/8"), fallbackUris)
    }
}
