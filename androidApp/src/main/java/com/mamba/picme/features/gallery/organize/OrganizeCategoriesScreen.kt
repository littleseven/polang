package com.mamba.picme.features.gallery.organize

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.SignalCoverage
import com.mamba.picme.features.gallery.dedup.DedupCategoryCard
import com.mamba.picme.features.gallery.dedup.DedupScanOptions
import com.mamba.picme.features.gallery.dedup.DedupUiState
import com.mamba.picme.features.gallery.dedup.DedupViewModel
import com.mamba.picme.features.gallery.dedup.KeepRulesSheet
import com.mamba.picme.features.gallery.dedup.OrganizeCategoryCard

/**
 * 全部类目页（整理首页 v3）：承接从首页下移的六张完整类目卡。
 * 重复卡可展开原去重配置三件套；「开始扫描」后回首页——hub 切到 Scanning 态展示进度。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizeCategoriesScreen(
    viewModel: DedupViewModel,
    onNavigateBack: () -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    /** 类目「需先扫描」：回首页并预选扫描 Tab（宿主注入）。 */
    onOpenScan: () -> Unit,
) {
    val board by viewModel.organizeBoard.collectAsState()
    val policy by viewModel.policy.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    var dedupExpanded by rememberSaveable { mutableStateOf(false) }
    var showKeepRules by remember { mutableStateOf(false) }
    val duplicatesCard = board.categories.firstOrNull { card -> card.category == OrganizeCategory.DUPLICATES }
    val config = (uiState as? DedupUiState.Config)?.config
    // 防御：本页只服务 Config 态。扫描从别处启动（任务卡 / Agent）致 hub 离开 Config 时弹回首页——
    // 键取 is Config 布尔而非整个 uiState：只在离开 Config 的那次迁移触发，不在扫描态后续每次变化时重复 pop
    LaunchedEffect(uiState is DedupUiState.Config) {
        if (uiState !is DedupUiState.Config) onNavigateBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.org_all_categories_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DedupCategoryCard(
                expanded = dedupExpanded,
                onToggle = { dedupExpanded = !dedupExpanded },
                board = duplicatesCard,
            )
            if (dedupExpanded && config != null) {
                DedupScanOptions(
                    config = config,
                    policy = policy,
                    onStartScan = { scanConfig ->
                        viewModel.startScan(scanConfig)
                        onNavigateBack()
                    },
                    onOpenKeepRules = { showKeepRules = true },
                )
            }
            board.categories.forEach { card ->
                // DUPLICATES 由上方可展开卡承接，列表内不重复渲染
                if (card.category == OrganizeCategory.DUPLICATES) return@forEach
                // 零命中且信号已就绪的类目不渲染（已扫描无内容）
                if (card.totalCount == 0 && card.coverage == SignalCoverage.READY) return@forEach
                OrganizeCategoryCard(
                    card = card,
                    onClick = {
                        if (card.coverage == SignalCoverage.NEEDS_SCAN) {
                            onOpenScan()
                        } else {
                            onOpenCategory(card.category)
                        }
                    },
                )
            }
        }
    }
    if (showKeepRules) {
        KeepRulesSheet(viewModel = viewModel, onDismiss = { showKeepRules = false })
    }
}
