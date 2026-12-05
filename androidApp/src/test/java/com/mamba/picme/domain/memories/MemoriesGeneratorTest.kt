package com.mamba.picme.domain.memories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZoneOffset

class MemoriesGeneratorTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    /** 固定 now：2026-09-05 12:00 UTC。 */
    private val now: Long = LocalDateTime.of(2026, 9, 5, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int = 8): Long =
        LocalDateTime.of(year, month, day, hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Suppress("LongParameterList") // 测试工厂平铺可选媒体信号，命名参数提升用例可读性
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
        uri = uri,
        captureDate = date,
        aestheticScore = score,
        city = city,
        personId = personId,
        hasPerson = hasPerson,
        hasScenery = hasScenery,
        isScreenshot = isScreenshot,
    )

    private fun generate(
        inputs: List<MemoryInput>,
        persons: List<NamedPerson> = emptyList(),
        maxCarousel: Int = MemoriesGenerator.MAX_CAROUSEL,
    ) = MemoriesGenerator.generate(inputs, persons, now, zone, maxCarousel)

    @Test
    fun `on this day aggregates across years carrying month day and latest year`() {
        val inputs = listOf(
            photo("a", at(2023, 9, 5), score = 5f),
            photo("b", at(2024, 9, 5), score = 6f),
            photo("c", at(2025, 9, 5), score = 7f),
            photo("d", at(2025, 9, 5, 20), score = 4f),
            photo("same-year", at(2026, 9, 5, 6)),
            photo("other-day", at(2025, 9, 4)),
        )
        val memories = generate(inputs)
        assertEquals(1, memories.size)
        val memory = memories.single()
        assertEquals(MemoryType.ON_THIS_DAY, memory.type)
        assertEquals("on_this_day:09-05", memory.id)
        assertNull(memory.label)
        assertEquals(MonthDay.of(9, 5), memory.monthDay)
        assertEquals(2025, memory.latestYear)
        assertEquals(4, memory.hitCount)
        assertEquals(4, memory.itemUris.size)
        assertTrue("same-year" !in memory.itemUris)
    }

    @Test
    fun `on this day not generated below min count`() {
        val inputs = listOf(
            photo("a", at(2023, 9, 5)),
            photo("b", at(2024, 9, 5)),
            photo("c", at(2025, 9, 5)),
        )
        assertTrue(generate(inputs).isEmpty())
    }

    @Test
    fun `future year photos do not join on this day`() {
        val inputs = listOf(
            photo("p1", at(2023, 9, 5)),
            photo("p2", at(2024, 9, 5)),
            photo("p3", at(2025, 9, 5)),
            photo("p4", at(2025, 9, 5, 20)),
            photo("future1", at(2027, 9, 5)),
            photo("future2", at(2030, 9, 5)),
        )
        val memory = generate(inputs).single()
        assertEquals(4, memory.hitCount)
        assertEquals(2025, memory.latestYear)
        assertTrue(memory.itemUris.none { uri -> uri.startsWith("future") })

        // 仅未来年份照片（时钟异常/EXIF 未来）不足以成卡
        val futureOnly = listOf(
            photo("f1", at(2027, 9, 5)),
            photo("f2", at(2027, 9, 5, 10)),
            photo("f3", at(2028, 9, 5)),
            photo("f4", at(2030, 9, 5)),
        )
        assertTrue(generate(futureOnly).isEmpty())
    }

    /**
     * Documenting test（记录现状，非断言理想行为）：2月29日照片仅在闰年 2月29日 当天命中
     * 「那年今日」；非闰年（如 2026-02-28）不做 2月29日 → 2月28日 的兜底映射，当天不会出现闰日故事。
     */
    @Test
    fun `leap day photos surface only on leap day of leap years`() {
        val leapDayPhotos = listOf(
            photo("l1", at(2024, 2, 29)),
            photo("l2", at(2024, 2, 29, 10)),
            photo("l3", at(2020, 2, 29)),
            photo("l4", at(2016, 2, 29)),
        )
        val leapNow = LocalDateTime.of(2028, 2, 29, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val leapMemory = MemoriesGenerator.generate(leapDayPhotos, emptyList(), leapNow, zone).single()
        assertEquals(MonthDay.of(2, 29), leapMemory.monthDay)
        assertEquals(2024, leapMemory.latestYear)
        assertEquals(4, leapMemory.hitCount)

        val nonLeapNow = LocalDateTime.of(2026, 2, 28, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertTrue(MemoriesGenerator.generate(leapDayPhotos, emptyList(), nonLeapNow, zone).isEmpty())
    }

    @Test
    fun `recent highlights from scored photos in window, null score excluded`() {
        val scored = (1..6).map { index ->
            photo("r$index", at(2026, 8, 20) + index, score = 5f + index)
        }
        val inputs = scored + listOf(
            photo("null-score", at(2026, 9, 1)),
            photo("too-old", at(2026, 7, 1), score = 9.9f),
        )
        val memories = generate(inputs)
        assertEquals(1, memories.size)
        val memory = memories.single()
        assertEquals(MemoryType.RECENT_HIGHLIGHTS, memory.type)
        assertEquals("recent:2026-09", memory.id)
        assertNull(memory.label)
        assertNull(memory.monthDay)
        assertNull(memory.latestYear)
        assertEquals(6, memory.hitCount)
        assertEquals(6, memory.itemUris.size)
        assertEquals("r6", memory.itemUris.first())
        assertEquals("r6", memory.coverUri)
        assertTrue("null-score" !in memory.itemUris)
        assertTrue("too-old" !in memory.itemUris)
    }

    @Test
    fun `recent highlights not generated below min count even with null scored extras`() {
        val scored = (1..5).map { index ->
            photo("r$index", at(2026, 8, 20) + index, score = 8f)
        }
        val unscored = (1..3).map { index -> photo("u$index", at(2026, 9, 1) + index) }
        assertTrue(generate(scored + unscored).isEmpty())
    }

    @Test
    fun `named person with enough photos generates moments memory`() {
        val persons = listOf(NamedPerson(personId = "p1", name = "妈妈", isSelf = false))
        val inputs = (1..6).map { index -> photo("m$index", at(2024, 3, index), personId = "p1") }
        val memories = generate(inputs, persons)
        assertEquals(1, memories.size)
        val memory = memories.single()
        assertEquals(MemoryType.PERSON, memory.type)
        assertEquals("person:p1", memory.id)
        assertEquals("妈妈", memory.label)
        assertNull(memory.monthDay)
        assertNull(memory.latestYear)
        assertEquals(6, memory.hitCount)
        assertEquals(6, memory.itemUris.size)
    }

    @Test
    fun `unnamed person does not generate memory`() {
        val inputs = (1..6).map { index -> photo("m$index", at(2024, 3, index), personId = "ghost") }
        assertTrue(generate(inputs, emptyList()).isEmpty())
    }

    @Test
    fun `self person does not generate memory`() {
        val persons = listOf(NamedPerson(personId = "me", name = "Me", isSelf = true))
        val inputs = (1..8).map { index -> photo("m$index", at(2024, 3, index), personId = "me") }
        assertTrue(generate(inputs, persons).isEmpty())
    }

    @Test
    fun `person memories capped at top 3 by media count`() {
        val persons = listOf(
            NamedPerson(personId = "p1", name = "Ann", isSelf = false),
            NamedPerson(personId = "p2", name = "Bob", isSelf = false),
            NamedPerson(personId = "p3", name = "Cat", isSelf = false),
            NamedPerson(personId = "p4", name = "Dan", isSelf = false),
        )
        val inputs = buildList {
            repeat(9) { index -> add(photo("a$index", at(2024, 1, 1) + index, personId = "p1")) }
            repeat(8) { index -> add(photo("b$index", at(2024, 2, 1) + index, personId = "p2")) }
            repeat(7) { index -> add(photo("c$index", at(2024, 3, 1) + index, personId = "p3")) }
            repeat(6) { index -> add(photo("d$index", at(2024, 4, 1) + index, personId = "p4")) }
        }
        val memories = generate(inputs, persons)
        assertEquals(3, memories.size)
        assertEquals(listOf("person:p1", "person:p2", "person:p3"), memories.map { memory -> memory.id })
    }

    @Test
    fun `city memories capped at top 2 by photo count`() {
        val inputs = buildList {
            repeat(7) { index -> add(photo("t$index", at(2024, 5, 1) + index, city = "Tokyo")) }
            repeat(6) { index -> add(photo("p$index", at(2024, 6, 1) + index, city = "Paris")) }
            repeat(6) { index -> add(photo("l$index", at(2024, 7, 1) + index, city = "London")) }
            repeat(5) { index -> add(photo("b$index", at(2024, 8, 1) + index, city = "Berlin")) }
        }
        val memories = generate(inputs)
        assertEquals(2, memories.size)
        assertEquals(listOf("Tokyo", "Paris"), memories.map { memory -> memory.label })
        assertEquals("city:Tokyo", memories[0].id)
        assertEquals(7, memories[0].hitCount)
        assertNull(memories[0].monthDay)
        assertTrue(memories.all { memory -> memory.type == MemoryType.CITY })
    }

    @Test
    fun `selection sorts by score desc, nulls last, newer first on tie, truncated to detail limit`() {
        val inputs = buildList {
            add(photo("high-old", at(2024, 1, 1), score = 9f, city = "Rome"))
            add(photo("high-new", at(2025, 1, 1), score = 9f, city = "Rome"))
            repeat(8) { index -> add(photo("mid$index", at(2023, 1, 1) + index, score = 5f, city = "Rome")) }
            add(photo("low", at(2022, 1, 1), score = 3f, city = "Rome"))
            add(photo("null-old", at(2021, 1, 1), city = "Rome"))
            add(photo("null-new", at(2021, 6, 1), city = "Rome"))
        }
        val memory = generate(inputs).single { memory -> memory.type == MemoryType.CITY }
        assertEquals(MemoriesGenerator.DETAIL_LIMIT, memory.itemUris.size)
        assertEquals("high-new", memory.itemUris[0])
        assertEquals("high-old", memory.itemUris[1])
        assertEquals("high-new", memory.coverUri)
        assertEquals("null-new", memory.itemUris.last())
        assertTrue("null-old" !in memory.itemUris)
    }

    @Test
    fun `output ordered on this day, recent, person, city`() {
        val persons = listOf(NamedPerson(personId = "p1", name = "Ann", isSelf = false))
        val inputs = buildList {
            repeat(4) { index -> add(photo("otd$index", at(2020 + index, 9, 5))) }
            repeat(6) { index -> add(photo("recent$index", at(2026, 8, 20) + index, score = 7f)) }
            repeat(6) { index -> add(photo("person$index", at(2023, 5, 1) + index, personId = "p1")) }
            repeat(6) { index -> add(photo("city$index", at(2022, 4, 1) + index, city = "Tokyo")) }
        }
        val memories = generate(inputs, persons)
        assertEquals(
            listOf(MemoryType.ON_THIS_DAY, MemoryType.RECENT_HIGHLIGHTS, MemoryType.PERSON, MemoryType.CITY),
            memories.map { memory -> memory.type },
        )
    }

    @Test
    fun `carousel truncated to max with type order preserved`() {
        val persons = (1..3).map { index ->
            NamedPerson(personId = "p$index", name = "P$index", isSelf = false)
        }
        val inputs = buildList {
            repeat(4) { index -> add(photo("otd$index", at(2020 + index, 9, 5))) }
            repeat(6) { index -> add(photo("recent$index", at(2026, 8, 20) + index, score = 7f)) }
            persons.forEachIndexed { personIndex, person ->
                repeat(6) { index ->
                    add(photo("person${personIndex}_$index", at(2023, 1 + personIndex, 1) + index, personId = person.personId))
                }
            }
            repeat(7) { index -> add(photo("t$index", at(2022, 5, 1) + index, city = "Tokyo")) }
            repeat(6) { index -> add(photo("p$index", at(2022, 6, 1) + index, city = "Paris")) }
        }
        val full = generate(inputs, persons)
        assertEquals(7, full.size)
        assertTrue(full.size <= MemoriesGenerator.MAX_CAROUSEL)
        val capped = generate(inputs, persons, maxCarousel = 3)
        assertEquals(3, capped.size)
        assertEquals(
            listOf(MemoryType.ON_THIS_DAY, MemoryType.RECENT_HIGHLIGHTS, MemoryType.PERSON),
            capped.map { memory -> memory.type },
        )
    }

    @Test
    fun `past highlights fallback fires on all-time scored photos when no recent window hits`() {
        // 全量已评分照片（老照片，近 30 天窗口外）≥6 → 兜底卡生成；未评分不进命中
        val inputs = (1..6).map { index ->
            photo("p$index", at(2023, 5, index), score = 5f + index)
        } + listOf(photo("unscored", at(2024, 1, 1)))
        val memories = generate(inputs)
        assertEquals(1, memories.size)
        val memory = memories.single()
        assertEquals(MemoryType.PAST_HIGHLIGHTS, memory.type)
        assertEquals("past_highlights", memory.id)
        assertNull(memory.label)
        assertNull(memory.monthDay)
        assertNull(memory.latestYear)
        assertEquals(6, memory.hitCount)
        assertEquals(at(2023, 5, 1), memory.earliestCaptureDate)
        assertEquals(at(2023, 5, 6), memory.latestCaptureDate)
        assertEquals("p6", memory.coverUri)
        assertTrue("unscored" !in memory.itemUris)
    }

    @Test
    fun `past highlights suppressed when recent highlights fires`() {
        // 互斥：近期高光已生成时，往期精选不补位（避免同分区内容重复）
        val recent = (1..6).map { index ->
            photo("r$index", at(2026, 8, 20) + index, score = 7f)
        }
        val old = (1..8).map { index ->
            photo("old$index", at(2023, 3, 1) + index, score = 9f)
        }
        assertEquals(
            listOf(MemoryType.RECENT_HIGHLIGHTS),
            generate(recent + old).map { memory -> memory.type },
        )
    }

    @Test
    fun `past highlights not generated below min group`() {
        val inputs = (1..5).map { index ->
            photo("p$index", at(2023, 5, index), score = 5f)
        }
        assertTrue(generate(inputs).isEmpty())
    }

    @Test
    fun `output ordered on this day, past, person, city when recent absent`() {
        val persons = listOf(NamedPerson(personId = "p1", name = "Ann", isSelf = false))
        val inputs = buildList {
            repeat(4) { index -> add(photo("otd$index", at(2020 + index, 9, 5))) }
            repeat(6) { index -> add(photo("past$index", at(2023, 8, 1) + index, score = 7f)) }
            repeat(6) { index -> add(photo("person$index", at(2023, 5, 1) + index, personId = "p1")) }
            repeat(6) { index -> add(photo("city$index", at(2022, 4, 1) + index, city = "Tokyo")) }
        }
        val memories = generate(inputs, persons)
        assertEquals(
            listOf(
                MemoryType.ON_THIS_DAY,
                MemoryType.PAST_HIGHLIGHTS,
                MemoryType.PERSON,
                MemoryType.CITY,
            ),
            memories.map { memory -> memory.type },
        )
    }

    @Test
    fun `empty input yields empty list`() {
        assertTrue(generate(emptyList()).isEmpty())
    }

    @Test
    fun `memory carries all hits while best shots stay capped`() {
        // 同城 15 张照片：精选截 12，allItemUris 全量 15（同期 PAST_HIGHLIGHTS 也会命中，按类型选取 CITY）
        val inputs = (1..15).map { index ->
            photo("city$index", at(2025, 5, 1, index), city = "北京", score = index.toFloat())
        }
        val memory = generate(inputs).single { memory -> memory.type == MemoryType.CITY }
        assertEquals(15, memory.hitCount)
        assertEquals(12, memory.itemUris.size)
        assertEquals(15, memory.allItemUris.size)
        // 精选是全量的子集；封面 = 精选首张（美学分最高）
        assertTrue(memory.allItemUris.containsAll(memory.itemUris))
        assertEquals(memory.itemUris.first(), memory.coverUri)
    }

    @Test
    fun `all uris ordered by capture time descending`() {
        val inputs = listOf(
            photo("old", at(2025, 5, 1, 8), city = "北京", score = 1f),
            photo("new", at(2025, 5, 1, 20), city = "北京", score = 2f),
            photo("mid", at(2025, 5, 1, 12), city = "北京", score = 9f),
        ) + (1..5).map { index -> photo("pad$index", at(2025, 4, 1, index), city = "北京") }
        val memory = generate(inputs).single { memory -> memory.type == MemoryType.CITY }
        val all = memory.allItemUris
        assertEquals(listOf("new", "mid", "old"), all.take(3))
    }

    @Test
    fun `screenshots are excluded before thresholds and from all uris`() {
        val recent = (1..4).map { index ->
            photo("valid$index", at(2026, 8, 20) + index, score = 7f)
        } + (1..2).map { index ->
            photo("screen$index", at(2026, 8, 21) + index, score = 10f, isScreenshot = true)
        }
        assertTrue(generate(recent).isEmpty())

        val city = (1..6).map { index ->
            photo("city$index", at(2024, 5, index), score = 5f, city = "Rome")
        } + photo("city-screen", at(2024, 5, 8), score = 10f, city = "Rome", isScreenshot = true)
        val memory = generate(city).single { item -> item.type == MemoryType.CITY }
        assertEquals(6, memory.hitCount)
        assertTrue("city-screen" !in memory.itemUris)
        assertTrue("city-screen" !in memory.allItemUris)
    }

    @Test
    fun `selection prioritizes people and scenery before aesthetic score`() {
        val inputs = listOf(
            photo("other", at(2024, 1, 1), score = 10f, city = "Rome"),
            photo("scenery", at(2024, 1, 2), score = 4f, city = "Rome", hasScenery = true),
            photo("person", at(2024, 1, 3), score = 3f, city = "Rome", hasPerson = true),
            photo(
                "person-scenery",
                at(2024, 1, 4),
                score = 2f,
                city = "Rome",
                hasPerson = true,
                hasScenery = true,
            ),
            photo("pad1", at(2024, 1, 5), score = 1f, city = "Rome"),
            photo("pad2", at(2024, 1, 6), city = "Rome"),
        )
        val memory = generate(inputs).single { item -> item.type == MemoryType.CITY }
        assertEquals(
            listOf("person-scenery", "scenery", "person", "other", "pad1", "pad2"),
            memory.itemUris,
        )
        assertEquals("person-scenery", memory.coverUri)
    }

    @Test
    fun `city memory carries earliest and latest capture dates`() {
        // 北京：同年跨月（2025-03 ～ 2025-08）；上海：跨年（2024-12 ～ 2026-01）
        val inputs = buildList {
            add(photo("bj-min", at(2025, 3, 10), city = "北京"))
            add(photo("bj-max", at(2025, 8, 20), city = "北京"))
            repeat(5) { index -> add(photo("bj$index", at(2025, 5, 1) + index, city = "北京")) }
            add(photo("sh-min", at(2024, 12, 1), city = "上海"))
            add(photo("sh-max", at(2026, 1, 1), city = "上海"))
            repeat(5) { index -> add(photo("sh$index", at(2025, 6, 1) + index, city = "上海")) }
        }
        val memories = generate(inputs)
        val beijing = memories.single { memory -> memory.id == "city:北京" }
        assertEquals(at(2025, 3, 10), beijing.earliestCaptureDate)
        assertEquals(at(2025, 8, 20), beijing.latestCaptureDate)
        val shanghai = memories.single { memory -> memory.id == "city:上海" }
        assertEquals(at(2024, 12, 1), shanghai.earliestCaptureDate)
        assertEquals(at(2026, 1, 1), shanghai.latestCaptureDate)
    }
}
