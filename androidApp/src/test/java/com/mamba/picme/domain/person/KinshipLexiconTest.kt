package com.mamba.picme.domain.person

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [KinshipLexicon] 单测（纯 JVM）。
 */
class KinshipLexiconTest {

    @Test
    fun `predicateFor and queryPredicatesFor map specific, general, non-family, and unknown terms`() {
        val predicates = listOf(
            "儿子" to RelationPredicate.SON,
            "女儿" to RelationPredicate.DAUGHTER,
            "闺女" to RelationPredicate.DAUGHTER,
            "爸爸" to RelationPredicate.FATHER,
            "父亲" to RelationPredicate.FATHER,
            "妈妈" to RelationPredicate.MOTHER,
            "哥哥" to RelationPredicate.ELDER_BROTHER,
            "姐姐" to RelationPredicate.ELDER_SISTER,
            "弟弟" to RelationPredicate.YOUNGER_BROTHER,
            "妹妹" to RelationPredicate.YOUNGER_SISTER,
            "爷爷" to RelationPredicate.GRANDFATHER,
            "外公" to RelationPredicate.GRANDFATHER,
            "奶奶" to RelationPredicate.GRANDMOTHER,
            "外婆" to RelationPredicate.GRANDMOTHER,
            "孩子" to RelationPredicate.CHILD,
            "小孩" to RelationPredicate.CHILD,
            "父母" to RelationPredicate.PARENT,
            "兄弟姐妹" to RelationPredicate.SIBLING,
            "祖辈" to RelationPredicate.GRANDPARENT,
            "爷爷奶奶" to RelationPredicate.GRANDPARENT,
        )
        for ((term, expected) in predicates) {
            assertEquals("term=$term", expected, KinshipLexicon.predicateFor(term))
        }

        val expansions = listOf(
            "女儿" to setOf(RelationPredicate.DAUGHTER, RelationPredicate.CHILD),
            "爸爸" to setOf(RelationPredicate.FATHER, RelationPredicate.PARENT),
            "姐姐" to setOf(RelationPredicate.ELDER_SISTER, RelationPredicate.SIBLING),
            "外公" to setOf(RelationPredicate.GRANDFATHER, RelationPredicate.GRANDPARENT),
            "孩子" to setOf(RelationPredicate.SON, RelationPredicate.DAUGHTER, RelationPredicate.CHILD),
            "父母" to setOf(RelationPredicate.FATHER, RelationPredicate.MOTHER, RelationPredicate.PARENT),
            "兄弟姐妹" to setOf(
                RelationPredicate.ELDER_BROTHER, RelationPredicate.ELDER_SISTER,
                RelationPredicate.YOUNGER_BROTHER, RelationPredicate.YOUNGER_SISTER,
                RelationPredicate.SIBLING
            ),
            "祖辈" to setOf(RelationPredicate.GRANDFATHER, RelationPredicate.GRANDMOTHER, RelationPredicate.GRANDPARENT),
            "老婆" to setOf(RelationPredicate.SPOUSE),
        )
        for ((term, expected) in expansions) {
            assertEquals("expand=$term", expected, KinshipLexicon.queryPredicatesFor(term))
        }
        assertNull(KinshipLexicon.queryPredicatesFor("表妹"))
    }

    @Test
    fun `scan deduplicates shorter terms covered by longer hit`() {
        assertEquals(listOf("爸爸"), KinshipLexicon.scan("我爸爸的照片").map { (term, _) -> term })
        assertEquals(setOf("爸", "妈"), KinshipLexicon.scan("我爸和我妈的合照").map { (term, _) -> term }.toSet())
        assertEquals(listOf("爷爷奶奶"), KinshipLexicon.scan("爷爷奶奶的老照片").map { (term, _) -> term })
    }
}
