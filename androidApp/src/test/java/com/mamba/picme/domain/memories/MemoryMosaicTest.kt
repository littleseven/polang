package com.mamba.picme.domain.memories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryMosaicTest {

    private val uris = (1..20).map { index -> "content://media/$index" }

    @Test
    fun `layout preserves uri order, respects block capacities, avoids adjacent same orientation, and handles empty or short tails`() {
        assertTrue(MemoryMosaic.layout("on_this_day:05-18", emptyList()).isEmpty())

        val blocks = MemoryMosaic.layout("city:hangzhou", uris)
        assertEquals(uris, blocks.flatMap { it.uris })
        blocks.dropLast(1).forEach { block -> assertEquals(block.type.capacity, block.uris.size) }
        assertTrue(blocks.last().uris.size <= blocks.last().type.capacity)

        listOf("on_this_day:01-01", "recent:2026-09", "person:7", "city:tokyo", "city:paris").forEach { id ->
            MemoryMosaic.layout(id, uris).zipWithNext().forEach { (prev, next) ->
                if (prev.type.orientation != MosaicOrientation.NONE) {
                    assertNotEquals("adjacent same orientation in $id", prev.type.orientation, next.type.orientation)
                }
            }
        }

        (1..3).forEach { tailSize ->
            val tailBlocks = MemoryMosaic.layout("person:42", uris.take(tailSize))
            assertEquals(1, tailBlocks.size)
            assertEquals(MosaicBlockType.SQUARE_ROW, tailBlocks[0].type)
            assertEquals(tailSize, tailBlocks[0].uris.size)
        }
    }

    @Test
    fun `layout and fnv1a32 are deterministic for same id and vary across distinct ids`() {
        assertEquals(MemoryMosaic.layout("person:42", uris), MemoryMosaic.layout("person:42", uris))

        val signatures = (0..9).map { idx ->
            MemoryMosaic.layout("person:$idx", uris).map { it.type }.joinToString(",")
        }
        assertTrue("expected at least 2 distinct sequences", signatures.toSet().size >= 2)

        assertEquals(MemoryMosaic.fnv1a32("person:42"), MemoryMosaic.fnv1a32("person:42"))
        assertNotEquals(MemoryMosaic.fnv1a32("person:42"), MemoryMosaic.fnv1a32("person:43"))
        assertNotEquals(MemoryMosaic.fnv1a32("person:42"), MemoryMosaic.fnv1a32("city:42"))
    }
}
