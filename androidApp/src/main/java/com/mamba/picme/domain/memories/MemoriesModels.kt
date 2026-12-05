package com.mamba.picme.domain.memories

import java.time.MonthDay
import java.util.Locale

/** 回忆类型：那年今日 / 近期高光 / 往期精选 / 人物合集 / 地点足迹。 */
enum class MemoryType { ON_THIS_DAY, RECENT_HIGHLIGHTS, PAST_HIGHLIGHTS, PERSON, CITY }

/** 生成器输入：单条媒体的最小投影（仅照片参与回忆）。 */
data class MemoryInput(
    val uri: String,
    val captureDate: Long,
    val aestheticScore: Float?,
    val city: String?,
    val personId: String?,
    /** 本地人脸检测/聚类已确认含人物。 */
    val hasPerson: Boolean = false,
    /** 本地内容标签命中自然或城市景观。 */
    val hasScenery: Boolean = false,
    /** 系统截图信号、目录/文件名或内容标签已确认截图；生成前整体排除。 */
    val isScreenshot: Boolean = false,
)

/** 已命名人物投影。 */
data class NamedPerson(
    val personId: String,
    val name: String,
    val isSelf: Boolean,
)

/**
 * 一条回忆：稳定 id + 类型化展示参数 + 精选内容（封面在首）。
 * 文案不在此层拼接（I18N 红线）：UI 按 [type] + 参数经 stringResource 还原本地化 title/subtitle。
 */
data class Memory(
    val id: String,
    val type: MemoryType,
    /** 人物名（PERSON）/城市名（CITY）；ON_THIS_DAY、RECENT_HIGHLIGHTS 为 null。 */
    val label: String?,
    /** 命中总张数（PERSON/CITY/PAST_HIGHLIGHTS 副行「N photos」）；精选 [itemUris] 截 [MemoriesGenerator.DETAIL_LIMIT] 后可能小于该值。 */
    val hitCount: Int,
    /** ON_THIS_DAY：命中照片中的最大年份；其余类型为 null。 */
    val latestYear: Int?,
    /** ON_THIS_DAY：与 now 同月同日；其余类型为 null。展示由 UI 按 Locale 本地化。 */
    val monthDay: MonthDay?,
    val coverUri: String,
    /** 精选 URI（人物/景色内容档 → 美学分 → 拍摄时间，截 [MemoriesGenerator.DETAIL_LIMIT]），封面在首。 */
    val itemUris: List<String>,
    /** 非截图全部命中 URI（拍摄时间降序，不截断；详情页「全部」开关与分享全集用）。 */
    val allItemUris: List<String>,
    /** CITY / PAST_HIGHLIGHTS：命中照片最早拍摄时间（epoch ms）；其余类型为 null。日期范围副行用。 */
    val earliestCaptureDate: Long? = null,
    /** CITY / PAST_HIGHLIGHTS：命中照片最晚拍摄时间（epoch ms）；其余类型为 null。 */
    val latestCaptureDate: Long? = null,
)

/** 回忆选图所需的本地元数据信号；只解析既有文件名/标签，不触发推理。 */
internal object MemoryMediaSignals {
    private val LABEL_TOKEN_REGEX = Regex("[a-z0-9_]+")
    private val SCREENSHOT_NAME_PREFIXES = listOf(
        "screenshot", "screen_shot", "screen-shot", "screen shot", "截图", "截屏",
    )
    private val SCREENSHOT_TOKENS = setOf("screenshot", "screenshot_text", "screen_capture")
    private val SCREENSHOT_ZH = listOf("截图", "截屏")
    private val SCENERY_TOKENS = setOf(
        "landscape", "scenery", "outdoor", "nature", "mountain", "mountains", "beach",
        "seaside", "ocean", "lake", "lakeside", "river", "riverside", "sunset", "sunrise",
        "forest", "waterfall", "countryside", "cityscape", "skyline", "grassland", "snowfield",
        "desert", "island", "valley", "glacier", "aurora", "park", "garden", "water", "sky",
        "cloud", "snow", "field", "city",
    )
    private val SCENERY_ZH = listOf(
        "风景", "景色", "户外", "自然", "海边", "海滩", "山脉", "山顶", "雪山", "森林",
        "日出", "日落", "公园", "花园", "乡村", "田野", "草原", "湖边", "瀑布", "沙漠",
        "天空", "白云", "城市", "雪景",
    )

    fun isScreenshot(fileName: String?, vararg labels: String?): Boolean {
        val normalizedName = fileName?.lowercase(Locale.ROOT).orEmpty()
        if (SCREENSHOT_NAME_PREFIXES.any(normalizedName::startsWith)) return true
        return labels.filterNotNull().any { raw ->
            val normalized = raw.lowercase(Locale.ROOT)
            SCREENSHOT_ZH.any(normalized::contains) ||
                tokens(normalized).any(SCREENSHOT_TOKENS::contains)
        }
    }

    fun hasScenery(vararg labels: String?): Boolean = labels.filterNotNull().any { raw ->
        val normalized = raw.lowercase(Locale.ROOT)
        SCENERY_ZH.any(normalized::contains) || tokens(normalized).any(SCENERY_TOKENS::contains)
    }

    private fun tokens(raw: String): Set<String> =
        LABEL_TOKEN_REGEX.findAll(raw).map { match -> match.value }.toSet()
}
