package com.mamba.picme.domain.search

import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSynonymsTest {

    @Test
    fun `expand includes original query, gender aliases, animal labels, and preserves unknown terms`() {
        val female = SearchSynonyms.expand("女性")
        assertTrue(female.contains("女性") && female.contains("女"))
        assertTrue(SearchSynonyms.expand("男人").contains("男"))

        val animal = SearchSynonyms.expand("动物")
        assertTrue(animal.contains("cat") || animal.contains("dog") || animal.contains("bird"))

        assertTrue(SearchSynonyms.expand("某随机词").contains("某随机词"))
    }
}
