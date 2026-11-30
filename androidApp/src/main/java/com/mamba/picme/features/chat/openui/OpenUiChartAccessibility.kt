package com.mamba.picme.features.chat.openui

import java.text.NumberFormat
import java.util.Locale

internal fun openUiChartSummary(title: String?, labels: List<String>, values: List<Double?>): String {
    val formatter = NumberFormat.getNumberInstance(Locale.getDefault()).apply {
        maximumFractionDigits = 2
    }
    val pairs = labels.indices.mapNotNull { index ->
        val value = values.getOrNull(index) ?: return@mapNotNull null
        "${labels[index]} ${formatter.format(value)}"
    }
    return (listOfNotNull(title) + pairs).joinToString(", ")
}
