package com.mamba.picme.domain.memories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZoneOffset

class MemoriesGeneratorTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val now: Long = LocalDateTime.of(2026, 9, 5, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int = 8): Long =
        LocalDateTime.of(year, month, day, hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Suppress("LongParameterList")
    private fun photo(
        uri: String,
        date: Long,
        score: Float? = null,
        city: String? = null,
        personId: String? = null,
        hasPerson: Boolean = false,
        hasScenery: Boolean = false,
        isScreenshot: Boolean = false,
    ) = MemoryInput(
        uri = uri, captureDate = date, aestheticScore = score, city = city,
        personId = personId, hasPerson = hasPerson, hasScenery = hasScenery, isScreenshot = isScreenshot,
    )

    private fun generate(
        inputs: List<MemoryInput>,
        persons: List<NamedPerson> = emptyList(),
        maxCarousel: Int = MemoriesGenerator.MAX_CAROUSEL,
    ) = MemoriesGenerator.generate(inputs, persons, now, zone, maxCarousel)

    @Test
    fun `on this day aggregates past years, excludes same or future years, enforces min count, and matches leap day strictly`() {
        val inputs = listOf(
            photo("a", at(2023, 9, 5), score = 5f),
            photo("b", at(2024, 9, 5), score = 6f),
            photo("c", at(2025, 9, 5), score = 7f),
            photo("d", at(2025, 9, 5, 20), score = 4f),
            photo("same-year", at(2026, 9, 5, 6)),
            photo("future", at(2027, 9, 5)),
            photo("other-day", at(2025, 9, 4)),
        )
        val memory = generate(inputs).single()
        assertEquals(MemoryType.ON_THIS_DAY, memory.type)
        assertEquals("on_this_day:09-05", memory.id)
        assertEquals(MonthDay.of(9, 5), memory.monthDay)
        assertEquals(2025, memory.latestYear)
        assertEquals(4, memory.hitCount)
        assertTrue("same-year" !in memory.itemUris && "future" !in memory.itemUris)

        assertTrue(generate(inputs.take(3)).isEmpty())

        val leapDayPhotos = listOf(photo("l1", at(2024, 2, 29)), photo("l2", at(2024, 2, 29, 10)), photo("l3", at(2020, 2, 29)), photo("l4", at(2016, 2, 29)))
        val leapNow = LocalDateTime.of(2028, 2, 29, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(MonthDay.of(2, 29), MemoriesGenerator.generate(leapDayPhotos, emptyList(), leapNow, zone).single().monthDay)
        val nonLeapNow = LocalDateTime.of(2026, 2, 28, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertTrue(MemoriesGenerator.generate(leapDayPhotos, emptyList(), nonLeapNow, zone).isEmpty())
    }

    @Test
    fun `recent highlights and past highlights enforce score thresholds, mutual exclusion, and empty handling`() {
        assertTrue(generate(emptyList()).isEmpty())

        val recentScored = (1..6).map { i -> photo("r$i", at(2026, 8, 20) + i, score = 5f + i) }
        val oldScored = (1..6).map { i -> photo("p$i", at(2023, 5, i), score = 5f + i) }

        val recentOnly = generate(recentScored + oldScored + photo("null-score", at(2026, 9, 1))).single()
        assertEquals(MemoryType.RECENT_HIGHLIGHTS, recentOnly.type)
        assertEquals("recent:2026-09", recentOnly.id)
        assertEquals("r6", recentOnly.coverUri)
        assertTrue("null-score" !in recentOnly.itemUris)

        assertTrue(generate(recentScored.take(5) + photo("u1", at(2026, 9, 1))).isEmpty())

        val pastFallback = generate(oldScored + photo("unscored", at(2024, 1, 1))).single()
        assertEquals(MemoryType.PAST_HIGHLIGHTS, pastFallback.type)
        assertEquals("past_highlights", pastFallback.id)
        assertEquals(at(2023, 5, 1), pastFallback.earliestCaptureDate)
        assertEquals(at(2023, 5, 6), pastFallback.latestCaptureDate)
        assertEquals("p6", pastFallback.coverUri)
        assertTrue("unscored" !in pastFallback.itemUris)
        assertTrue(generate(oldScored.take(5)).isEmpty())
    }

    @Test
    fun `person and city memories enforce naming, self exclusion, caps, and date bounds`() {
        val persons = listOf(
            NamedPerson("me", "Me", isSelf = true),
            NamedPerson("p1", "Ann", isSelf = false),
            NamedPerson("p2", "Bob", isSelf = false),
            NamedPerson("p3", "Cat", isSelf = false),
            NamedPerson("p4", "Dan", isSelf = false),
        )
        val personInputs = buildList {
            repeat(8) { i -> add(photo("me$i", at(2024, 1, 1) + i, personId = "me")) }
            repeat(6) { i -> add(photo("ghost$i", at(2024, 1, 1) + i, personId = "ghost")) }
            repeat(9) { i -> add(photo("a$i", at(2024, 1, 1) + i, personId = "p1")) }
            repeat(8) { i -> add(photo("b$i", at(2024, 2, 1) + i, personId = "p2")) }
            repeat(7) { i -> add(photo("c$i", at(2024, 3, 1) + i, personId = "p3")) }
            repeat(6) { i -> add(photo("d$i", at(2024, 4, 1) + i, personId = "p4")) }
        }
        assertEquals(listOf("person:p1", "person:p2", "person:p3"), generate(personInputs, persons).map { it.id })

        val cityInputs = buildList {
            add(photo("t-min", at(2024, 3, 10), city = "Tokyo"))
            add(photo("t-max", at(2024, 8, 20), city = "Tokyo"))
            repeat(5) { i -> add(photo("t$i", at(2024, 5, 1) + i, city = "Tokyo")) }
            repeat(6) { i -> add(photo("p$i", at(2024, 6, 1) + i, city = "Paris")) }
            repeat(6) { i -> add(photo("l$i", at(2024, 7, 1) + i, city = "London")) }
        }
        val cities = generate(cityInputs)
        assertEquals(listOf("Tokyo", "Paris"), cities.map { it.label })
        assertEquals(at(2024, 3, 10), cities[0].earliestCaptureDate)
        assertEquals(at(2024, 8, 20), cities[0].latestCaptureDate)
    }

    @Test
    fun `selection ranks people and scenery ahead of aesthetic score, caps best shots, and sorts allItemUris desc`() {
        val prioritized = listOf(
            photo("other", at(2024, 1, 1), score = 10f, city = "Rome"),
            photo("scenery", at(2024, 1, 2), score = 4f, city = "Rome", hasScenery = true),
            photo("person", at(2024, 1, 3), score = 3f, city = "Rome", hasPerson = true),
            photo("person-scenery", at(2024, 1, 4), score = 2f, city = "Rome", hasPerson = true, hasScenery = true),
            photo("pad1", at(2024, 1, 5), score = 1f, city = "Rome"),
            photo("pad2", at(2024, 1, 6), city = "Rome"),
        )
        val ranked = generate(prioritized).single { it.type == MemoryType.CITY }
        assertEquals(listOf("person-scenery", "scenery", "person", "other", "pad1", "pad2"), ranked.itemUris)
        assertEquals("person-scenery", ranked.coverUri)

        val many = (1..15).map { i -> photo("city$i", at(2025, 5, 1, i), city = "北京", score = i.toFloat()) }
        val capped = generate(many).single { it.type == MemoryType.CITY }
        assertEquals(15, capped.hitCount)
        assertEquals(MemoriesGenerator.DETAIL_LIMIT, capped.itemUris.size)
        assertEquals(15, capped.allItemUris.size)
        assertTrue(capped.allItemUris.containsAll(capped.itemUris))
        assertEquals("city15", capped.allItemUris.first())
        assertEquals("city1", capped.allItemUris.last())
    }

    @Test
    fun `output ordering, carousel cap, and screenshot exclusion hold across memory types`() {
        val persons = (1..3).map { i -> NamedPerson("p$i", "P$i", isSelf = false) }
        val inputs = buildList {
            repeat(4) { i -> add(photo("otd$i", at(2020 + i, 9, 5))) }
            repeat(6) { i -> add(photo("recent$i", at(2026, 8, 20) + i, score = 7f)) }
            persons.forEachIndexed { pi, person ->
                repeat(6) { i -> add(photo("person${pi}_$i", at(2023, 1 + pi, 1) + i, personId = person.personId)) }
            }
            repeat(7) { i -> add(photo("t$i", at(2022, 5, 1) + i, city = "Tokyo")) }
            repeat(6) { i -> add(photo("p$i", at(2022, 6, 1) + i, city = "Paris")) }
        }
        val full = generate(inputs, persons)
        assertEquals(7, full.size)
        assertEquals(
            listOf(MemoryType.ON_THIS_DAY, MemoryType.RECENT_HIGHLIGHTS, MemoryType.PERSON),
            generate(inputs, persons, maxCarousel = 3).map { memory -> memory.type },
        )

        val cityWithScreen = (1..6).map { i -> photo("c$i", at(2024, 5, i), score = 5f, city = "Rome") } +
            photo("city-screen", at(2024, 5, 8), score = 10f, city = "Rome", isScreenshot = true)
        val filtered = generate(cityWithScreen).single { it.type == MemoryType.CITY }
        assertEquals(6, filtered.hitCount)
        assertTrue("city-screen" !in filtered.itemUris && "city-screen" !in filtered.allItemUris)
    }
}
