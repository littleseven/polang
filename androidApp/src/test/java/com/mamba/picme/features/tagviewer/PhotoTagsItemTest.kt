package com.mamba.picme.features.tagviewer

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoTagsItemTest {

    private fun item(parsed: ParsedTags?) = PhotoTagsItem(
        mediaId = 0,
        uri = "",
        fileName = "x",
        parsed = parsed,
        rawJson = ""
    )

    @Test
    fun `labelSummary follows scene then tags then objects fallback order`() {
        val cases = listOf(
            ParsedTags(scene = "海滩", tags = listOf("夏天")) to "海滩",
            ParsedTags(scene = "", tags = listOf("夏天", "度假"), objects = listOf("人")) to "夏天 · 度假",
            ParsedTags(scene = "", objects = listOf("伞", "人")) to "伞 · 人",
            null to "",
            ParsedTags() to "",
        )
        cases.forEach { (parsed, expected) ->
            assertEquals(expected, item(parsed).labelSummary)
        }
    }
}
