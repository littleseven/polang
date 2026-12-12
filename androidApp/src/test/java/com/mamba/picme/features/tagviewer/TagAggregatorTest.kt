package com.mamba.picme.features.tagviewer

import org.junit.Assert.assertEquals
import org.junit.Test

class TagAggregatorTest {

    private fun item(parsed: ParsedTags?): PhotoTagsItem =
        PhotoTagsItem(mediaId = 0, uri = "", fileName = "x", parsed = parsed, rawJson = "")

    @Test
    fun `aggregate handles empty unparsed blank labels accumulation and descending sort`() {
        val empty = TagAggregator.aggregate(emptyList())
        assertEquals(0, empty.scenes.size)
        assertEquals(0, empty.objects.size)
        assertEquals(0, empty.tags.size)

        assertEquals(0, TagAggregator.aggregate(listOf(item(null), item(null))).scenes.size)

        val p1 = ParsedTags(scene = "海滩", objects = listOf("伞"), tags = listOf("夏天", "稀有"))
        val p2 = ParsedTags(scene = "海滩", objects = listOf("伞", "人"), tags = listOf("夏天", "夏天", "度假", ""))
        val p3 = ParsedTags(scene = "  ", tags = listOf("度假"))
        val result = TagAggregator.aggregate(listOf(item(p1), item(p2), item(p3), item(null)))

        assertEquals(listOf(TagCount("海滩", 2)), result.scenes)
        assertEquals(listOf(TagCount("伞", 2), TagCount("人", 1)), result.objects)
        assertEquals(listOf(TagCount("夏天", 3), TagCount("度假", 2), TagCount("稀有", 1)), result.tags)
    }
}
