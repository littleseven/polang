package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.organize.CleanupSuggestionKind

/** 战报卡的一行类目（2026-12-05 重设计后卡面不再分行渲染，映射保留供测试与后续复用）。 */
internal data class CleanupReportCategoryRow(val kind: CleanupSuggestionKind, val count: Int)

/**
 * [MessagePart.CleanupReport.byCategory]（键 = `CleanupCategory.name`）→ 展示行。
 * 未识别的键（未来版本新增的类目名）与 ≤0 的计数跳过；行序沿 map 迭代序（发布侧按方案分组序写入）。
 */
internal fun MessagePart.CleanupReport.categoryRows(): List<CleanupReportCategoryRow> =
    byCategory.mapNotNull { (name, count) ->
        val kind = runCatching { CleanupSuggestionKind.valueOf(name) }.getOrNull()
        if (kind == null || count <= 0) {
            null
        } else {
            CleanupReportCategoryRow(kind = kind, count = count)
        }
    }
