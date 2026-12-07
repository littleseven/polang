package com.mamba.picme.agent.core.inference.remote.tool

import com.mamba.picme.agent.core.model.context.SearchIntent
import com.mamba.picme.agent.core.model.context.TimeRange
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * search_media / refine_media_search 的意图组装纯函数（端云各链路同源 SSOT）。
 *
 * 自 [ChatToolService] 抽出为 public object：端侧 chat 链路（[ChatToolService] @Tool 方法）、
 * 云端 Agent 工具桥（iOS `IosCloudAgentToolBridge` / Android `CloudAgentGalleryTools`，
 * 均绕过场景注册表直执）共用同一份组装逻辑，避免漂移。
 */
object GallerySearchIntents {

    private val ISO_8601 = Regex(
        """^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?)?\s*(Z|[+-]\d{2}:?\d{2})?$"""
    )
    private val OFFSET = Regex("""^([+-])(\d{2}):?(\d{2})$""")

    /**
     * 把 search_media 的 person/fromMs/toMs/hasFace/faceCount 组装成 [SearchIntent]（参数透传；
     * hasFace 必须走结构化槽位——只写进 query 的人脸约束会被结构化路径整句丢弃）。
     * 五者全空 → null（走字符串搜索路径）；任一非空 → 结构化过滤精确执行。
     * person 槽位原样透传（称谓→人物名的消歧由引擎层 PersonQueryResolver / 调用方先做）。
     * faceCount = 画面人数（"双人合照"→"2"），解析为 [SearchIntent.exactFaceCount]；
     * 非法/空值视为未填（端侧另有规则兜底从原始 query 补回）。
     */
    fun structuredSearchIntent(
        query: String,
        person: String,
        fromMs: String,
        toMs: String,
        hasFace: String,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        faceCount: String = "",
    ): SearchIntent? {
        val start = parseEpochMs(fromMs, endInclusive = false, timeZone = timeZone)
        val end = parseEpochMs(toMs, endInclusive = true, timeZone = timeZone)
        val personName = person.trim().ifBlank { null }
        val wantsFace = hasFace.trim().equals("true", ignoreCase = true)
        val exactFaceCount = faceCount.trim().toIntOrNull()?.takeIf { it >= 1 }
        if (personName == null && start == null && end == null && !wantsFace && exactFaceCount == null) return null
        return SearchIntent(
            query = query,
            timeRange = if (start != null || end != null) {
                TimeRange(startMs = start ?: 0L, endMs = end ?: Long.MAX_VALUE)
            } else {
                null
            },
            personName = personName,
            hasFaces = if (wantsFace) true else null,
            exactFaceCount = exactFaceCount,
        )
    }

    /**
     * 把 refine_media_search 的 fromMs/toMs 解析成 [SearchIntent]（timeRange）。
     * 二者都空 → null（走字符串细化路径）；任一非空 → 结构化时间，走精确交集。
     */
    fun refineTimeIntent(
        fromMs: String,
        toMs: String,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): SearchIntent? {
        val start = parseEpochMs(fromMs, endInclusive = false, timeZone = timeZone)
        val end = parseEpochMs(toMs, endInclusive = true, timeZone = timeZone)
        if (start == null && end == null) return null
        return SearchIntent(
            query = "",
            timeRange = TimeRange(startMs = start ?: 0L, endMs = end ?: Long.MAX_VALUE),
        )
    }

    /**
     * 时间参数解析：毫秒数，或 ISO-8601 日期 / 日期时间（`2025-01-01`、`2025-01-01T00:00:00+08:00`、
     * `…Z`，T 可为空格）。LLM 会把毫秒写成这些形态，解析失败会让整个意图退化成关键词检索。
     * 不带时区的值按 [timeZone]；只有日期时下界取当日 00:00，[endInclusive] 上界取当日最后一毫秒。
     * 解析不了返回 null。
     */
    internal fun parseEpochMs(
        raw: String,
        endInclusive: Boolean = false,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { return it }
        val match = ISO_8601.matchEntire(text) ?: return null
        val hasTime = match.groupValues[4].isNotEmpty()
        val hasSecond = match.groupValues[6].isNotEmpty()
        val endOfDay = endInclusive && !hasTime
        val local = try {
            LocalDateTime(
                year = match.groupValues[1].toInt(),
                month = match.groupValues[2].toInt(),
                day = match.groupValues[3].toInt(),
                hour = if (hasTime) match.groupValues[4].toInt() else if (endOfDay) 23 else 0,
                minute = if (hasTime) match.groupValues[5].toInt() else if (endOfDay) 59 else 0,
                second = if (hasSecond) match.groupValues[6].toInt() else if (endOfDay) 59 else 0,
                nanosecond = when {
                    match.groupValues[7].isNotEmpty() -> match.groupValues[7].padEnd(9, '0').toInt()
                    endOfDay -> 999_000_000
                    else -> 0
                },
            )
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (match.groupValues[8].isEmpty()) return local.toInstant(timeZone).toEpochMilliseconds()
        val wallClockAsUtcMs = local.toInstant(TimeZone.UTC).toEpochMilliseconds()
        val zone = match.groupValues[8]
        if (zone == "Z") return wallClockAsUtcMs
        val offset = OFFSET.matchEntire(zone) ?: return null
        val sign = if (offset.groupValues[1] == "-") -1 else 1
        val offsetSeconds = sign * (offset.groupValues[2].toInt() * 3600 + offset.groupValues[3].toInt() * 60)
        return wallClockAsUtcMs - offsetSeconds * 1000L
    }
}
