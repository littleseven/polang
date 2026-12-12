package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.MessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SourceChipsRowTest {

    @Test
    fun `sourceChipsOf collects contiguous runs resolves labels and guards non-web or missing anchors`() {
        val url1 = MessagePart.SourceUrl(partId = "s1", sourceId = "a", url = "https://example.com/article", title = "Example")
        val doc = MessagePart.SourceDocument(partId = "s2", sourceId = "b", mediaType = "text/html", title = "Report", filename = "report.pdf")
        val url2 = MessagePart.SourceUrl(partId = "s3", sourceId = "c", url = "http://docs.site.org/guide")
        assertEquals(
            listOf(
                SourceChipUi(id = "s1", ordinal = 1, label = "example.com", url = "https://example.com/article"),
                SourceChipUi(id = "s2", ordinal = 2, label = "report.pdf", url = null),
                SourceChipUi(id = "s3", ordinal = 3, label = "docs.site.org", url = "http://docs.site.org/guide"),
            ),
            sourceChipsOf(anchor = url1, parts = listOf(url1, doc, url2)),
        )

        val text = MessagePart.Text(partId = "t1", markdown = "正文")
        assertEquals(listOf("s1"), sourceChipsOf(anchor = url1, parts = listOf(url1, text, url2)).map { it.id })
        assertEquals(emptyList<SourceChipUi>(), sourceChipsOf(anchor = url1, parts = listOf(text)))

        val titleOnlyDoc = MessagePart.SourceDocument(partId = "d1", sourceId = "a", mediaType = "application/pdf", title = "Annual Report", filename = null)
        val docChip = sourceChipsOf(anchor = titleOnlyDoc, parts = listOf(titleOnlyDoc)).single()
        assertEquals("Annual Report", docChip.label)
        assertNull(docChip.url)

        val ftp = MessagePart.SourceUrl(partId = "f1", sourceId = "a", url = "ftp://files.example.com/data")
        val ftpChip = sourceChipsOf(anchor = ftp, parts = listOf(ftp)).single()
        assertEquals("files.example.com", ftpChip.label)
        assertNull(ftpChip.url)

        val bad = MessagePart.SourceUrl(partId = "b1", sourceId = "a", url = "not a url")
        val badChip = sourceChipsOf(anchor = bad, parts = listOf(bad)).single()
        assertEquals("not a url", badChip.label)
        assertNull(badChip.url)
    }
}
