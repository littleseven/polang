package com.mamba.picme.agent.core.capability

import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [IosChatGallerySearch] 纯逻辑测试（契约 §9.4）。
 */
class IosChatGallerySearchTest {

    private fun asset(
        id: Long,
        fileName: String = "IMG_$id.jpg",
        labels: String? = null,
        ocrText: String? = null,
        locationName: String? = null,
        hasFace: Boolean = false,
    ) = MediaAsset(
        id = id, uri = "L-$id", type = MediaType.PHOTO, captureDate = id * 1000,
        fileName = fileName, hasFace = hasFace, labels = labels,
        ocrText = ocrText, locationName = locationName,
    )

    @Test
    fun filterInSetAndResolveRefineMatchFieldsFaceIntentAndFallback() {
        val byLabels = asset(1, labels = """{"tags":["夜景","城市"]}""")
        val byOcr = asset(2, ocrText = "发票号码 12345")
        val byLocation = asset(3, locationName = "上海外滩")
        val byFileName = asset(4, fileName = "beach_photo.jpg")
        val faced = asset(5, hasFace = true)
        val assets = listOf(byLabels, byOcr, byLocation, byFileName, faced)

        assertEquals(assets, IosChatGallerySearch.filterInSet(assets, "   "))
        assertEquals(listOf(byLabels), IosChatGallerySearch.filterInSet(assets, "夜景"))
        assertEquals(listOf(byOcr), IosChatGallerySearch.filterInSet(assets, "发票"))
        assertEquals(listOf(byLocation), IosChatGallerySearch.filterInSet(assets, "外滩"))
        assertEquals(listOf(byFileName), IosChatGallerySearch.filterInSet(assets, "BEACH"))
        assertEquals(listOf(faced), IosChatGallerySearch.filterInSet(assets, "有人脸的"))
        assertEquals(listOf(faced), IosChatGallerySearch.filterInSet(assets, "face"))
        assertEquals(emptyList(), IosChatGallerySearch.filterInSet(assets, "不存在"))

        // resolveRefine：优先 filterInSet，字面不命中回退 hits ∩ prior
        val prior = listOf(byLabels, byOcr)
        assertEquals(listOf(byLabels), IosChatGallerySearch.resolveRefine(prior, prior, "夜景"))
        assertEquals(listOf(byOcr), IosChatGallerySearch.resolveRefine(prior, listOf(byOcr, byLocation), "xylophone"))
    }

    @Test
    fun cleanConstraintStripsPrefixSuffixAndNormalizesGender() {
        listOf(
            "只保留夜景" to "夜景",
            "只要海边的照片" to "海边",
            "其中的女性" to "女",
            "不要猫的图片" to "猫",
            "排除狗" to "狗",
            "女性" to "女",
            "女孩" to "女",
            "男人" to "男",
            "男生" to "男",
            "夜景" to "夜景",
        ).forEach { (raw, expected) ->
            assertEquals(expected, IosChatGallerySearch.cleanConstraint(raw), raw)
        }
    }
}
