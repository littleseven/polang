package com.mamba.picme.features.gallery.dedup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeCategorizer
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.organize.SourceTier
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.organize.defaultTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageStorySourceListEntryTest {

    private fun item(uri: String, relativePath: String) = OrganizeItem(
        uri = uri,
        isVideo = false,
        captureDate = 1_000L,
        sizeBytes = 1_000_000L,
        relativePath = relativePath,
        ocrText = null,
        pixelArea = 12_000_000L,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
    )

    private fun storyOf(vararg items: OrganizeItem): StorageStory {
        val now = 1_000_000L
        return StorageStory.of(items.toList(), OrganizeCategorizer.board(items.toList(), now), now)
    }

    @Test
    fun `shouldShowSourceListEntry requires total sources including OTHER to exceed three`() {
        val fourWithOther = storyOf(
            item("c1", "DCIM/Camera/"),
            item("s1", "Pictures/Screenshots/"),
            item("d1", "Download/"),
            item("o1", "Pictures/random/"),
        )
        assertTrue(fourWithOther.sourceLedgers.none { it.source.defaultTier == SourceTier.LOW_VALUE })
        assertTrue(fourWithOther.sourceLedgers.any { it.source == AppSource.OTHER })

        val onlyOther = storyOf(item("o1", "Pictures/random/"), item("o2", "Movies/clips/"))
        assertTrue(onlyOther.sourceLedgers.none { it.source != AppSource.OTHER })

        val cases = listOf(
            fourWithOther to true,
            storyOf(item("c1", "DCIM/Camera/"), item("s1", "Pictures/Screenshots/"), item("d1", "Download/")) to false,
            storyOf(item("c1", "DCIM/Camera/"), item("s1", "Pictures/Screenshots/"), item("o1", "Pictures/random/")) to false,
            onlyOther to false,
        )
        cases.forEach { (story, expected) ->
            assertEquals(expected, shouldShowSourceListEntry(story.sourceLedgers))
        }
    }
}
