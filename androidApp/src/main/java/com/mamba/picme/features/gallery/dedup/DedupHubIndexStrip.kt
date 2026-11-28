package com.mamba.picme.features.gallery.dedup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.domain.organize.IndexReadiness
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.tag.scan.LibraryCompletion
import com.mamba.picme.domain.tag.scan.TagScanOrchestrator
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

private const val TAG = "PoLang:OrganizeHub"

/** 状态带圆角与内边距。 */
private val STRIP_CORNER = 12.dp
private val STRIP_PADDING_H = 14.dp
private val STRIP_PADDING_V = 12.dp
private val STRIP_PERCENT_SIZE = 13.sp
private val STRIP_LABEL_GAP = 4.dp

/**
 * 索引就绪度状态带（整理首页 v3）：与扫描 Tab 成果面板的环同一总进度。
 * 进行中 →「索引中 X%」+「查看」；未完成且空闲 →「索引就绪 X%」+「继续扫描」；
 * 索引完成或库为空不渲染。点击切到扫描 Tab（[onOpenScan]）。
 */
@Composable
internal fun IndexReadinessStrip(onOpenScan: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as PoLangApplication
    val libraryCompletion by app.container.tagGenerationLibraryCompletion.collectAsState()
    val isScanning by app.container.tagGenerationIsScanning.collectAsState()
    var localCompletion by remember { mutableStateOf<LibraryCompletion?>(null) }
    val hasServiceCompletion = libraryCompletion != null
    // 无活跃会话时 Service 流为 null：本地同公式构造（同扫描页口径，仅传输不同）。
    // 只在进页与扫描起止时取一次，不做轮询。
    LaunchedEffect(hasServiceCompletion, isScanning) {
        if (!hasServiceCompletion) {
            localCompletion = runCatching {
                TagScanOrchestrator.getDbStats(AppDatabase.getDatabase(context))
            }.fold(
                onSuccess = { stats ->
                    LibraryCompletion(
                        totalPhotos = stats.photoCount,
                        remainingPass1 = stats.remainingForPass1,
                        remainingPass3 = stats.remainingForPass3,
                    )
                },
                onFailure = { error ->
                    Logger.w(TAG, "index readiness stats failed", error)
                    null
                },
            )
        }
    }
    val completion = libraryCompletion ?: localCompletion
    val readiness = completion?.let { value ->
        OrganizeHubProjections.indexReadinessOf(
            percent = value.percentRounded(),
            scanning = isScanning,
            totalPhotos = value.totalPhotos,
        )
    }
    if (readiness == null) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(STRIP_CORNER))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onOpenScan)
            .padding(horizontal = STRIP_PADDING_H, vertical = STRIP_PADDING_V),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(STRIP_LABEL_GAP),
        ) {
            Text(
                text = stringResource(
                    if (readiness is IndexReadiness.Running) {
                        R.string.org_index_running
                    } else {
                        R.string.org_index_ready
                    },
                ),
                style = organizeCaptionStyle().copy(fontSize = STRIP_PERCENT_SIZE),
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 百分比独立成段（spec §5.4：13sp SemiBold primary），不再烘进标签文案。
            Text(
                text = stringResource(R.string.org_index_percent, readiness.percent),
                style = organizeCaptionStyle().copy(fontSize = STRIP_PERCENT_SIZE, fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        OrganizeProgressBar(
            fraction = readiness.percent / OrganizeHubProjections.COMPLETE_PERCENT.toFloat(),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                if (readiness is IndexReadiness.Running) R.string.org_index_view else R.string.org_index_continue,
            ),
            style = organizeCaptionStyle().copy(fontSize = STRIP_PERCENT_SIZE, fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
