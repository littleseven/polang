package com.mamba.picme.features.chat

import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OptimizeCandidateGroupTest {

    private fun group() = OptimizeCandidateGroup(
        sourceImageUri = "content://media/1",
        scene = "GENERAL",
        recommendedIndex = 1,
        candidates = listOf(
            OptimizeCandidateGroup.Candidate("base", "file:///a.jpg", 6.0f, rejected = false),
            OptimizeCandidateGroup.Candidate("warm", "file:///b.jpg", nimaScore = null, rejected = true)
        ),
        usedFingerprints = listOf("fp1", "fp2"),
        drawIndex = 2
    )

    @Test
    fun `toJson fromJson roundtrip preserves all fields null nimaScore and keepOriginal index`() {
        val restored = OptimizeCandidateGroup.fromJson(group().toJson())!!
        assertEquals("content://media/1", restored.sourceImageUri)
        assertEquals("GENERAL", restored.scene)
        assertEquals(1, restored.recommendedIndex)
        assertEquals(2, restored.drawIndex)
        assertEquals(listOf("fp1", "fp2"), restored.usedFingerprints)
        assertEquals(2, restored.candidates.size)
        assertEquals("base", restored.candidates[0].direction)
        assertEquals("file:///a.jpg", restored.candidates[0].thumbPath)
        assertEquals(6.0f, restored.candidates[0].nimaScore!!, 0.001f)
        assertEquals(false, restored.candidates[0].rejected)
        assertNull(restored.candidates[1].nimaScore)
        assertEquals(true, restored.candidates[1].rejected)

        assertEquals(-1, OptimizeCandidateGroup.fromJson(group().copy(recommendedIndex = -1).toJson())!!.recommendedIndex)
    }

    @Test
    fun `fromJson rejects invalid inputs and tolerates missing or corrupt optional fields`() {
        listOf(null, "", "   ", "{not json").forEach { raw ->
            assertNull("raw=$raw", OptimizeCandidateGroup.fromJson(raw))
        }

        val minimal = OptimizeCandidateGroup.fromJson("""{"sourceImageUri":"content://x","candidates":[]}""")!!
        assertEquals("content://x", minimal.sourceImageUri)
        assertEquals("", minimal.scene)
        assertEquals(-1, minimal.recommendedIndex)
        assertEquals(1, minimal.drawIndex)
        assertEquals(emptyList<String>(), minimal.usedFingerprints)

        val corruptScore = OptimizeCandidateGroup.fromJson(
            """{"sourceImageUri":"content://x","scene":"GENERAL","recommendedIndex":0,"candidates":[""" +
                """{"direction":"base","thumbPath":"file:///a.jpg","nimaScore":"high","rejected":false}]}"""
        )!!
        assertNull(corruptScore.candidates[0].nimaScore)
        assertEquals("base", corruptScore.candidates[0].direction)
    }
}
