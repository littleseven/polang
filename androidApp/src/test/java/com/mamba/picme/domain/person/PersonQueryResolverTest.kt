package com.mamba.picme.domain.person

import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.repository.CustomLabelHit
import com.mamba.picme.data.repository.PersonRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PersonQueryResolver] 单测（纯 JVM，PersonRepository 用 MockK 替身）。
 */
class PersonQueryResolverTest {

    private val repository = mockk<PersonRepository>()
    private val resolver = PersonQueryResolver(repository)

    private fun person(id: Long, name: String?, isSelf: Boolean = false) =
        PersonEntity(personId = id, name = name, isSelf = isSelf)

    private fun stubDefaults(
        named: List<PersonEntity> = emptyList(),
        kinship: Map<String, List<PersonEntity>> = emptyMap(),
        customLabels: List<CustomLabelHit> = emptyList(),
        self: PersonEntity? = null
    ) {
        coEvery { repository.getNamedPersons() } returns named
        coEvery { repository.resolveByKinship(any()) } answers {
            kinship[firstArg<String>()].orEmpty()
        }
        coEvery { repository.resolveByCustomLabels(any()) } returns customLabels
        coEvery { repository.getSelfPerson() } returns self
    }

    @Test
    fun `resolves kinship, named person, deduplication, fallback-by-name, zero hit, and matchedTerms`() = runTest {
        stubDefaults(
            named = listOf(person(1, "小宝"), person(2, "阿珍")),
            kinship = mapOf("女儿" to listOf(person(1, "小宝")))
        )

        val kinshipHit = resolver.resolve("我女儿的照片")
        assertEquals(setOf(1L), kinshipHit.personIds)
        assertFalse(kinshipHit.isAmbiguous)
        assertTrue(kinshipHit.descriptions.single().contains("女儿"))
        assertTrue("女儿" in kinshipHit.matchedTerms)

        val nameHit = resolver.resolve("小宝去海边的照片")
        assertEquals(setOf(1L), nameHit.personIds)
        assertEquals(setOf("小宝"), nameHit.matchedTerms)

        val dedupHit = resolver.resolve("我女儿小宝的照片")
        assertEquals(setOf(1L), dedupHit.personIds)
        assertFalse(dedupHit.isAmbiguous)

        val miss = resolver.resolve("猫咪的照片")
        assertTrue(miss.personIds.isEmpty())
        assertFalse(miss.isAmbiguous)

        stubDefaults(named = listOf(person(7, "大儿子")))
        val fallbackByName = resolver.resolve("我儿子的照片")
        assertEquals(setOf(7L), fallbackByName.personIds)
        assertTrue("儿子" in fallbackByName.matchedTerms)
    }

    @Test
    fun `unions and marks ambiguous when kinship or name matches multiple persons`() = runTest {
        stubDefaults(kinship = mapOf("女儿" to listOf(person(1, "大宝"), person(2, "二宝"))))
        val kinshipAmbig = resolver.resolve("我女儿的单人照")
        assertEquals(setOf(1L, 2L), kinshipAmbig.personIds)
        assertTrue(kinshipAmbig.isAmbiguous)
        assertTrue(kinshipAmbig.descriptions.single().contains("并集"))

        stubDefaults(named = listOf(person(1, "小宝"), person(2, "小宝")))
        val nameAmbig = resolver.resolve("小宝的照片")
        assertEquals(setOf(1L, 2L), nameAmbig.personIds)
        assertTrue(nameAmbig.isAmbiguous)
    }

    @Test
    fun `custom labels suppress covered kinship terms and longer kinship suppresses shorter`() = runTest {
        stubDefaults(
            named = listOf(person(1, "大宝"), person(2, "二宝"), person(3, "小宝")),
            kinship = mapOf("儿子" to listOf(person(1, "大宝"), person(2, "二宝"), person(3, "小宝"))),
            customLabels = listOf(CustomLabelHit(label = "二儿子", person = person(2, "二宝"))),
            self = person(9, "我", isSelf = true)
        )
        val exactLabel = resolver.resolve("我和二儿子的合照")
        assertEquals(setOf(2L, 9L), exactLabel.personIds)
        assertFalse(exactLabel.isAmbiguous)
        assertTrue(exactLabel.descriptions.any { it.contains("二儿子") })
        assertTrue("二儿子" in exactLabel.matchedTerms)

        stubDefaults(
            customLabels = listOf(
                CustomLabelHit(label = "发小", person = person(1, "大宝")),
                CustomLabelHit(label = "二儿子", person = person(2, "二宝"))
            )
        )
        val multiLabel = resolver.resolve("发小和二儿子的合照")
        assertEquals(setOf(1L, 2L), multiLabel.personIds)
        assertFalse(multiLabel.isAmbiguous)

        stubDefaults(kinship = mapOf("爸爸" to listOf(person(1, "老头")), "爸" to listOf(person(1, "老头"))))
        val longerWins = resolver.resolve("我和爸爸的合照")
        assertEquals(setOf(1L), longerWins.personIds)
        assertEquals(1, longerWins.descriptions.size)
        assertTrue(longerWins.descriptions.single().startsWith("爸爸"))
    }

    @Test
    fun `self co-occurrence requires join pattern and ignores self named 我 as plain pronoun`() = runTest {
        stubDefaults(
            named = listOf(person(4, "大宝"), person(129, "我", isSelf = true)),
            kinship = mapOf("儿子" to listOf(person(4, "大宝"))),
            self = person(129, "我", isSelf = true)
        )

        val joinResult = resolver.resolve("我和大宝的合照")
        assertEquals(setOf(4L, 129L), joinResult.personIds)
        assertTrue(joinResult.descriptions.contains("我"))

        assertEquals(setOf(4L), resolver.resolve("我想看大宝的照片").personIds)
        assertEquals(setOf(4L), resolver.resolve("看看我儿子照片").personIds)
        assertTrue(resolver.resolve("我和猫咪的合照").personIds.isEmpty())
    }

    @Test
    fun `possessive and exact self queries resolve to self only when no other person matches`() = runTest {
        stubDefaults(
            kinship = mapOf("儿子" to listOf(person(1, "大宝"))),
            self = person(9, "我", isSelf = true)
        )
        for (query in listOf("查看全部我的自拍照片", "我", "自己", "my selfies")) {
            assertEquals("query=$query", setOf(9L), resolver.resolve(query).personIds)
        }
        assertEquals(setOf(1L), resolver.resolve("我的儿子的照片").personIds)

        stubDefaults(self = null)
        assertTrue(resolver.resolve("我的自拍").personIds.isEmpty())
    }
}
