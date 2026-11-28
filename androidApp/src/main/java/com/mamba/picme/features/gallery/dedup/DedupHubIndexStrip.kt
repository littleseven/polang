package com.mamba.picme.features.gallery.dedup

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.domain.organize.IndexReadiness
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.tag.scan.LibraryCompletion
import com.mamba.picme.domain.tag.scan.TagScanOrchestrator
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import kotlinx.coroutines.CancellationException

private const val TAG = "PoLang:OrganizeHub"

/** 状态带圆角与内边距。 */
private val STRIP_CORNER = 12.dp
private val STRIP_PADDING_H = 14.dp
private val STRIP_PADDING_V = 12.dp
private val STRIP_LABEL_GAP = 4.dp

/** 标签行（标签 + 百分比）至多占状态带内容宽度的比例：长语言 + 大字号下进度轨不会被挤到 0。 */
private const val LABEL_MAX_WIDTH_FRACTION = 0.5f

/**
 * 最近一次非空 Service 完成度的记忆容器。普通容器而非 State：组合期只读，写入只在 LaunchedEffect 内，不触发重组。
 */
private class ServiceCompletionMemory {
    var last: LibraryCompletion? = null
}

/**
 * 索引就绪度数据获取（与渲染分离）：
 * - Service 流有值（扫描会话活跃）→ 直接用；无值 → 本地按同公式读库（同扫描页口径，仅传输不同），
 *   只在进页与扫描起止时取一次，不轮询。Service 接管期间作废旧的本地读数（那是扫描前口径）。
 * - 扫描结束 Service 流落回 null 的瞬间本地读数尚未到达：先顶上最近一次 Service 值——
 *   状态带不闪没，也不闪回扫描前的旧百分比；本地读数到了再切换。该记忆的写入放在
 *   LaunchedEffect 内，组合体只读不写（组合可被放弃 / 重跑，不在组合期产生副作用）。
 * - 读库的取消异常与 Error 照常上抛（不吞），真实失败记日志并按「不渲染」降级。
 */
@Composable
private fun rememberIndexReadiness(): IndexReadiness? {
    val context = LocalContext.current
    val app = context.applicationContext as PoLangApplication
    val libraryCompletion by app.container.tagGenerationLibraryCompletion.collectAsState()
    val isScanning by app.container.tagGenerationIsScanning.collectAsState()
    val hasServiceCompletion = libraryCompletion != null
    var localCompletion by remember { mutableStateOf<LibraryCompletion?>(null) }
    LaunchedEffect(hasServiceCompletion, isScanning) {
        localCompletion = if (hasServiceCompletion) null else readLocalCompletion(context)
    }
    val serviceMemory = remember { ServiceCompletionMemory() }
    // 键取 libraryCompletion 本身：每次非空发射都刷新记忆；落回 null 时新协程空跑，记忆仍是最近一次非空值
    LaunchedEffect(libraryCompletion) {
        libraryCompletion?.let { serviceCompletion -> serviceMemory.last = serviceCompletion }
    }
    val completion = libraryCompletion ?: localCompletion ?: serviceMemory.last
    return completion?.let { value ->
        OrganizeHubProjections.indexReadinessOf(
            percent = value.percentRounded(),
            scanning = isScanning,
            totalPhotos = value.totalPhotos,
        )
    }
}

/** 本地读库构造完成度；取消异常与 Error（OOM / 栈溢出等不该被降级吞掉的严重错误）上抛，真实失败记日志返回 null。 */
private suspend fun readLocalCompletion(context: Context): LibraryCompletion? =
    runCatching { TagScanOrchestrator.getDbStats(AppDatabase.getDatabase(context)) }
        .onFailure { error ->
            if (error is CancellationException || error is Error) throw error
            Logger.w(TAG, "index readiness stats failed", error)
        }
        .getOrNull()
        ?.let { stats ->
            LibraryCompletion(
                totalPhotos = stats.photoCount,
                remainingPass1 = stats.remainingForPass1,
                remainingPass3 = stats.remainingForPass3,
            )
        }

/**
 * 标签行：标签（13sp 次级）+ 百分比（13sp SemiBold primary；spec §5.4 不烘进标签文案）。
 * 让位顺序：百分比不带 weight 先量、永远完整；标签 weight(1f, fill = false) 在余宽内按需取宽，
 * 宽度不够时标签先省略——fill = false 使标签不足余宽时不撑满，百分比仍紧贴其后。
 */
@Composable
private fun IndexStripLabel(readiness: IndexReadiness, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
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
            style = organizeCaptionStyle(),
            color = organizeSecondaryText(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = stringResource(R.string.org_index_percent, readiness.percent),
            style = organizeCaptionStyle().copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 索引就绪度状态带（整理首页 v3）：进行中 →「索引中 X%」+「查看」；未完成且空闲 →「索引就绪 X%」+「继续扫描」；
 * 索引完成或库为空不渲染。点击切到扫描 Tab（[onOpenScan]）。数据获取见 [rememberIndexReadiness]。
 */
@Composable
internal fun IndexReadinessStrip(onOpenScan: () -> Unit) {
    val readiness = rememberIndexReadiness()
    if (readiness == null) return
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(STRIP_CORNER))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onOpenScan)
            .padding(horizontal = STRIP_PADDING_H, vertical = STRIP_PADDING_V),
    ) {
        // 标签行按需取宽、至多一半内容宽，进度轨吃掉剩余：不用 weight(fill = false)——
        // 它把未用的份额空在行尾（fill 的轨道吃不到），默认设置下动作文字就不再贴右缘
        val labelMaxWidth = maxWidth * LABEL_MAX_WIDTH_FRACTION
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IndexStripLabel(readiness = readiness, modifier = Modifier.widthIn(max = labelMaxWidth))
            OrganizeProgressBar(
                fraction = readiness.percent / OrganizeHubProjections.COMPLETE_PERCENT.toFloat(),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    if (readiness is IndexReadiness.Running) R.string.org_index_view else R.string.org_index_continue,
                ),
                style = organizeCaptionStyle().copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
