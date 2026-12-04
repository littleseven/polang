package com.mamba.picme.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * gallery.timeline 分桶 key 单元测试（纯 JVM）。
 *
 * 钉住 2026-12-04 修复：月/年粒度按本地时区自然月/自然年分桶，
 * 固定 30 天 epoch 对齐窗会把跨月数据整体归错月份。
 */
class QueryGalleryMediaUseCaseTimelineTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun msOf(isoLocal: String): Long =
        LocalDateTime.parse(isoLocal).atZone(zone).toInstant().toEpochMilli()

    // ── 自然月分桶 ──────────────────────────────────────────────────

    @Test
    fun `month bucket snaps to local first of month`() {
        val key = timelineBucketKey(
            msOf("2025-08-15T13:20:00"),
            QueryGalleryMediaUseCase.BUCKET_MONTH_MS,
            zone,
        )
        assertEquals(msOf("2025-08-01T00:00:00"), key)
    }

    @Test
    fun `month bucket separates adjacent months across boundary`() {
        val jul = timelineBucketKey(
            msOf("2025-07-31T23:59:59"),
            QueryGalleryMediaUseCase.BUCKET_MONTH_MS,
            zone,
        )
        val aug = timelineBucketKey(
            msOf("2025-08-01T00:00:00"),
            QueryGalleryMediaUseCase.BUCKET_MONTH_MS,
            zone,
        )
        assertEquals(msOf("2025-07-01T00:00:00"), jul)
        assertEquals(msOf("2025-08-01T00:00:00"), aug)
    }

    @Test
    fun `month bucket key roundtrips through JS Date semantics`() {
        // LLM 侧 new Date(key).getMonth()/getFullYear() 必须拿到正确年月
        val key = timelineBucketKey(
            msOf("2024-02-29T10:00:00"),
            QueryGalleryMediaUseCase.BUCKET_MONTH_MS,
            zone,
        )
        val zdt = Instant.ofEpochMilli(key).atZone(zone)
        assertEquals(2024, zdt.year)
        assertEquals(2, zdt.monthValue)
    }

    // ── 自然年分桶 ──────────────────────────────────────────────────

    @Test
    fun `year bucket snaps to local first of year`() {
        val key = timelineBucketKey(
            msOf("2025-08-15T13:20:00"),
            QueryGalleryMediaUseCase.BUCKET_YEAR_MS,
            zone,
        )
        assertEquals(msOf("2025-01-01T00:00:00"), key)
    }

    @Test
    fun `year bucket respects timezone near new year`() {
        // UTC 2024-12-31 16:30 = 本地 2025-01-01 00:30，应归 2025 年
        val utcMs = Instant.parse("2024-12-31T16:30:00Z").toEpochMilli()
        val key = timelineBucketKey(utcMs, QueryGalleryMediaUseCase.BUCKET_YEAR_MS, zone)
        assertEquals(msOf("2025-01-01T00:00:00"), key)
    }

    // ── 自定义毫秒窗保持原语义 ──────────────────────────────────────

    @Test
    fun `custom bucket stays fixed epoch aligned window`() {
        val weekMs = 7L * 24 * 60 * 60 * 1000
        val capture = msOf("2025-08-15T13:20:00")
        assertEquals(capture / weekMs * weekMs, timelineBucketKey(capture, weekMs, zone))
    }
}
