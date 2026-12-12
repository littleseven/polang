package com.mamba.picme.domain.model

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.model.MediaEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryQueryFilterTest {

    private fun media(
        id: Long,
        labels: String? = null,
        ocr: String? = null,
        location: String? = null,
        captureDate: Long = 1_000L,
        hasFace: Boolean = false,
    ) = MediaEntity(
        id = id,
        uri = "uri$id",
        type = MediaType.PHOTO,
        captureDate = captureDate,
        fileName = "f$id",
        labels = labels,
        ocrText = ocr,
        locationName = location,
        hasFace = hasFace,
    )

    @Test
    fun `applyFilter handles empty, label, timeRange, hasFace, and null or unmatched cases`() {
        val list = listOf(
            media(1, labels = """["猫","户外"]""", captureDate = 500L, hasFace = true),
            media(2, labels = """["食物"]""", captureDate = 1_500L, hasFace = false),
            media(3, labels = null, captureDate = 2_500L, hasFace = false),
        )
        assertEquals(listOf(1L, 2L, 3L), list.applyFilter(QueryFilter()).map { it.id })
        assertEquals(listOf(1L), list.applyFilter(QueryFilter(label = "猫")).map { it.id })
        assertEquals(listOf(2L), list.applyFilter(QueryFilter(fromMs = 1_000L, toMs = 2_000L)).map { it.id })
        assertEquals(listOf(1L), list.applyFilter(QueryFilter(hasFace = true)).map { it.id })
        assertTrue(list.applyFilter(QueryFilter(label = "不存在")).isEmpty())
    }

    @Test
    fun `applyFilter combines multiple dimensions with AND`() {
        val list = listOf(
            media(1, labels = """["猫"]""", captureDate = 1_500L, hasFace = true),
            media(2, labels = """["猫"]""", captureDate = 1_500L, hasFace = false),
            media(3, labels = """["猫"]""", captureDate = 500L, hasFace = true),
            media(4, labels = """["食物"]""", captureDate = 1_500L, hasFace = true),
        )
        assertEquals(
            listOf(1L),
            list.applyFilter(QueryFilter(label = "猫", fromMs = 1_000L, hasFace = true)).map { it.id }
        )
    }
}
