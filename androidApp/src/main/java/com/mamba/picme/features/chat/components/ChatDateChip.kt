package com.mamba.picme.features.chat.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import java.util.Calendar
import java.util.Date

/**
 * 日期分隔 chip（chat.yaml §3.3，2026-12-05）：居中胶囊 r8 surfaceContainerHigh，
 * 11sp SemiBold onSurfaceVariant；文案 = 相对日 + 时刻（今天/昨天/日期 HH:mm）。
 * 插入位置与日界分桶由 shared ChatListFlattener（TYPE_DATE_CHIP）决定，本件只做格式化与渲染。
 */
@Composable
fun ChatDateChip(timestamp: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val label = remember(timestamp) { formatDateChipLabel(context, timestamp) }
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** 相对日 + 时刻：系统时区与 flattener 分桶同源；时刻走系统时间格式（12/24 小时随系统）。 */
private fun formatDateChipLabel(context: android.content.Context, timestamp: Long): String {
    val time = DateFormat.getTimeFormat(context).format(Date(timestamp))
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val now = Calendar.getInstance()
    return when {
        then.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) ->
            context.getString(R.string.chat_date_chip_today, time)
        run {
            val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
            then.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
                then.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR)
        } ->
            context.getString(R.string.chat_date_chip_yesterday, time)
        else ->
            context.getString(
                R.string.chat_date_chip_other,
                DateFormat.getDateFormat(context).format(Date(timestamp)),
                time,
            )
    }
}

/**
 * IM 来源行（chat.yaml §3.3，2026-12-05）：IM 远程控制会话（feishu/telegram）的用户消息上方
 * 右对齐展示「来自 X 的指令」；每个日期分组内仅首条 USER 消息展示（显隐由调用侧计算）。
 */
@Composable
fun ChatViaRow(sessionId: String, modifier: Modifier = Modifier) {
    val text = when (sessionId) {
        "telegram" -> stringResource(R.string.chat_via_telegram)
        "feishu" -> stringResource(R.string.chat_via_feishu)
        else -> return
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.Send,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
