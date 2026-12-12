package com.mamba.picme.domain.usecase

import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.domain.model.GroupTitleType
import com.mamba.picme.domain.model.GroupingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QA] GetGroupedMediaUseCase 单元测试
 */
class GetGroupedMediaUseCaseTest {

    private val useCase = GetGroupedMediaUseCase()

    private fun createMediaAsset(
        id: Long,
        captureDate: Long,
        hasFace: Boolean = false,
        faceId: String? = null,
        fileName: String = "IMG_$id.jpg",
        labels: String? = null
    ) = MediaAsset(
        id = id,
        uri = "file:///storage/DCIM/IMG_$id.jpg",
        type = MediaType.PHOTO,
        captureDate = captureDate,
        fileName = fileName,
        hasFace = hasFace,
        faceId = faceId,
        labels = labels
    )

    private fun labelsJson(
        scene: String = "",
        activity: String = "",
        objects: List<String> = emptyList(),
        tags: List<String> = emptyList()
    ): String {
        val objectsStr = objects.joinToString(",") { "\"$it\"" }
        val tagsStr = tags.joinToString(",") { "\"$it\"" }
        return """{"scene":"$scene","activity":"$activity","objects":[$objectsStr],"tags":[$tagsStr],"summary":""}"""
    }

    @Test
    fun `NONE and DATE modes group items, preserve order, and handle empty or single-day inputs`() {
        val media = listOf(createMediaAsset(1, 1000L), createMediaAsset(2, 2000L), createMediaAsset(3, 3000L))
        val none = useCase(media, GroupingMode.NONE)
        assertEquals(1, none.size)
        assertEquals(GroupTitleType.NONE, none[0].titleType)
        assertEquals("", none[0].titleValue)
        assertEquals(media, none[0].items)

        val emptyNone = useCase(emptyList(), GroupingMode.NONE)
        assertEquals(1, emptyNone.size)
        assertEquals(0, emptyNone[0].items.size)

        val day1 = 1704067200000L
        val day2 = 1704153600000L
        val byDate = useCase(
            listOf(createMediaAsset(1, day1), createMediaAsset(2, day1), createMediaAsset(3, day2), createMediaAsset(4, day2)),
            GroupingMode.DATE
        )
        assertEquals(2, byDate.size)
        assertTrue(byDate.all { it.titleType == GroupTitleType.DATE })
        assertEquals(listOf(2, 2), byDate.map { it.items.size }.sorted())
        assertEquals(1, useCase(listOf(createMediaAsset(1, day1), createMediaAsset(2, day1)), GroupingMode.DATE).size)
    }

    @Test
    fun `FACE and PERSON modes partition items, drop empty groups, and handle large datasets`() {
        val faceMedia = listOf(
            createMediaAsset(1, 1000L, hasFace = true),
            createMediaAsset(2, 2000L, hasFace = true),
            createMediaAsset(3, 3000L, hasFace = false)
        )
        val faceGroups = useCase(faceMedia, GroupingMode.FACE)
        assertEquals(2, faceGroups.size)
        assertEquals(2, faceGroups.find { it.titleType == GroupTitleType.WITH_FACES }?.items?.size)
        assertEquals(1, faceGroups.find { it.titleType == GroupTitleType.NO_FACES }?.items?.size)

        assertEquals(GroupTitleType.WITH_FACES, useCase(listOf(createMediaAsset(1, 1000L, hasFace = true)), GroupingMode.FACE).single().titleType)
        assertEquals(GroupTitleType.NO_FACES, useCase(listOf(createMediaAsset(1, 1000L, hasFace = false)), GroupingMode.FACE).single().titleType)
        assertTrue(useCase(emptyList(), GroupingMode.FACE).isEmpty())

        val personMedia = listOf(
            createMediaAsset(1, 1000L, hasFace = true, faceId = "person_A"),
            createMediaAsset(2, 2000L, hasFace = true, faceId = "person_A"),
            createMediaAsset(3, 3000L, hasFace = true, faceId = "person_B"),
            createMediaAsset(4, 4000L, hasFace = true, faceId = null)
        )
        val personGroups = useCase(personMedia, GroupingMode.PERSON)
        assertEquals(2, personGroups.size)
        assertTrue(personGroups.all { it.titleType == GroupTitleType.PERSON })
        assertEquals(2, personGroups.find { it.titleValue == "person_A" }?.items?.size)
        assertEquals(1, personGroups.find { it.titleValue == "person_B" }?.items?.size)
        assertTrue(useCase(emptyList(), GroupingMode.PERSON).isEmpty())

        val large = (1..1000).map { i -> createMediaAsset(i.toLong(), i * 1000L, hasFace = i % 2 == 0) }
        assertEquals(1000, useCase(large, GroupingMode.FACE).sumOf { it.items.size })
    }

    @Test
    fun `LANDSCAPE mode matches scene and tags case-insensitively and returns empty on miss`() {
        val mixed = listOf(
            createMediaAsset(1, 1000L, labels = labelsJson(scene = "山脉")),
            createMediaAsset(2, 2000L, labels = labelsJson(scene = "Landscape")),
            createMediaAsset(3, 3000L, labels = labelsJson(tags = listOf("风景", "白天"))),
            createMediaAsset(4, 4000L, labels = labelsJson(scene = "室内"))
        )
        val matched = useCase(mixed, GroupingMode.LANDSCAPE)
        assertEquals(1, matched.size)
        assertEquals(GroupTitleType.LANDSCAPE, matched[0].titleType)
        assertEquals(3, matched[0].items.size)

        assertTrue(useCase(listOf(createMediaAsset(1, 1000L, labels = labelsJson(scene = "办公室"))), GroupingMode.LANDSCAPE).isEmpty())
    }

    @Test
    fun `SWIMWEAR and SEXY modes match expected labels and return empty on miss`() {
        val swimwear = useCase(
            listOf(
                createMediaAsset(1, 1000L, labels = labelsJson(objects = listOf("泳衣"))),
                createMediaAsset(2, 2000L, labels = labelsJson(tags = listOf("比基尼"))),
                createMediaAsset(3, 3000L, labels = labelsJson(tags = listOf("风景")))
            ),
            GroupingMode.SWIMWEAR
        )
        assertEquals(1, swimwear.size)
        assertEquals(GroupTitleType.SWIMWEAR, swimwear[0].titleType)
        assertEquals(2, swimwear[0].items.size)
        assertTrue(useCase(listOf(createMediaAsset(1, 1000L, labels = labelsJson(scene = "室内"))), GroupingMode.SWIMWEAR).isEmpty())

        val sexy = useCase(
            listOf(
                createMediaAsset(1, 1000L, labels = labelsJson(tags = listOf("性感"))),
                createMediaAsset(2, 2000L, labels = labelsJson(tags = listOf("sexy"))),
                createMediaAsset(3, 3000L, labels = labelsJson(tags = listOf("风景")))
            ),
            GroupingMode.SEXY
        )
        assertEquals(1, sexy.size)
        assertEquals(GroupTitleType.SEXY, sexy[0].titleType)
        assertEquals(2, sexy[0].items.size)
        assertTrue(useCase(listOf(createMediaAsset(1, 1000L, labels = labelsJson(scene = "室内"))), GroupingMode.SEXY).isEmpty())
    }
}
