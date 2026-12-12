package com.mamba.picme.domain.tag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 小簇跨簇合并判定（[decideSmallClusterMerge]）的纯逻辑单测。
 */
class MergeDecisionTest {

    private val thr = 0.65f
    private fun cand(id: Long, name: String? = null, isSelf: Boolean = false, count: Int = 1) =
        MergeCandidate(id, name, isSelf, count)

    @Test
    fun `skips merge when below threshold or both clusters are named`() {
        assertNull(decideSmallClusterMerge(cand(44), cand(144, count = 7), 0.64f, thr))
        assertNull(decideSmallClusterMerge(cand(44, "阿明"), cand(144, "明明", count = 7), 0.9f, thr))
    }

    @Test
    fun `picks survivor by priority self then named then larger size then smaller id`() {
        val cases = listOf(
            "self beats named" to Triple(cand(44, isSelf = true), cand(144, "阿明", count = 7), 44L to 144L),
            "small named beats anon" to Triple(cand(44, "阿明"), cand(144, count = 7), 44L to 144L),
            "neighbor named beats anon" to Triple(cand(44), cand(144, "阿明", count = 7), 144L to 44L),
            "blank names treated as anon" to Triple(cand(44, "  "), cand(144, "", count = 7), 144L to 44L),
            "larger anon wins" to Triple(cand(44), cand(144, count = 7), 144L to 44L),
            "anon tie goes to smaller id" to Triple(cand(144), cand(44, count = 1), 44L to 144L),
        )
        for ((name, triple) in cases) {
            val (a, b, expected) = triple
            val d = decideSmallClusterMerge(a, b, 0.85f, thr)!!
            assertEquals("$name survivor", expected.first, d.survivor.personId)
            assertEquals("$name absorbed", expected.second, d.absorbed.personId)
        }
    }
}
