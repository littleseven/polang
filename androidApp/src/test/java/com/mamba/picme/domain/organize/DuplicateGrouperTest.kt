package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DuplicateGrouperTest {

    private fun row(uri: String, md5: String? = null, phash: Long? = null) =
        DuplicateGrouper.HashInput(uri = uri, md5 = md5, phash = phash)

    @Test
    fun `exact grouping assigns size and shared md5 key only to grouped members`() {
        val groups = DuplicateGrouper.group(
            listOf(row("a", md5 = "x"), row("b", md5 = "x"), row("c", md5 = "y"), row("d"))
        )
        assertEquals(2, groups.getValue("a").exactGroupSize)
        assertEquals(2, groups.getValue("b").exactGroupSize)
        assertEquals(0, groups.getValue("c").exactGroupSize)
        assertEquals(0, groups.getValue("d").exactGroupSize)
        assertEquals("x", groups.getValue("a").exactGroupKey)
        assertEquals("x", groups.getValue("b").exactGroupKey)
        assertNull(groups.getValue("c").exactGroupKey)
        assertNull(groups.getValue("d").exactGroupKey)
    }

    @Test
    fun `similar grouping clusters by hamming threshold, chains transitively, shares key, and coexists with exact`() {
        val base = 0b11110000111100001111000011110000111100001111000011110000L
        val b = base xor 0b1111L
        val c = b xor 0b11110000L
        val far = base xor 0xFFFF0000L
        val groups = DuplicateGrouper.group(
            listOf(
                row("a", phash = base),
                row("b", phash = b),
                row("c", phash = c),
                row("d", md5 = "x", phash = base),
                row("e", md5 = "x"),
                row("far", phash = far),
                row("none"),
            )
        )
        for (uri in listOf("a", "b", "c", "d")) {
            assertEquals("size for $uri", 4, groups.getValue(uri).similarGroupSize)
            assertEquals("key for $uri", "a", groups.getValue(uri).similarGroupKey)
        }
        assertEquals(2, groups.getValue("d").exactGroupSize)
        assertEquals(0, groups.getValue("a").exactGroupSize)
        assertEquals(0, groups.getValue("far").similarGroupSize)
        assertNull(groups.getValue("far").similarGroupKey)
        assertEquals(0, groups.getValue("none").similarGroupSize)
    }
}
