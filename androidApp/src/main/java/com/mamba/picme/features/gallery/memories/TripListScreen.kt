package com.mamba.picme.features.gallery.memories

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.MemoryPageTokens
import com.mamba.picme.domain.memories.MemoryType
import com.mamba.picme.features.common.topbar.AppTopBar

/**
 * 全部旅程列表页（路由 `trip_list`，2026-12-05 晚三轮 Ardot `sec_more` 入口，无独立设计帧——
 * 轻量自建：顶栏「旅程」+ 双列网格，格卡复用 [MemoryTripCard] 等比撑满格宽）：
 * 列全部 CITY 类型故事（融合页旅程分区只横滑浏览，本页为全量出口）；点卡进故事详情。
 * VM 为本路由自持有实例（与融合页 Activity 级实例并存，同源 Room 流，数据一致）。
 */
@Composable
fun TripListScreen(
    memoriesViewModel: MemoriesViewModel,
    onNavigateToMemoryDetail: (String) -> Unit,
    onBack: () -> Unit,
) {
    val memories by memoriesViewModel.memories.collectAsStateWithLifecycle()
    val trips = memories.filter { memory -> memory.type == MemoryType.CITY }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        AppTopBar(title = stringResource(R.string.memory_section_journey), onBack = onBack)
        if (trips.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.memory_empty_page),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(all = MemoryPageTokens.sectionHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.tripCardSpacing * 2),
                verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.tripCardSpacing * 2),
            ) {
                items(trips, key = { memory -> memory.id }) { memory ->
                    MemoryTripCard(
                        memory = memory,
                        onClick = { onNavigateToMemoryDetail(memory.id) },
                        onLongClick = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(
                                MemoryPageTokens.tripCardWidth.value /
                                    MemoryPageTokens.tripCardHeight.value,
                            ),
                    )
                }
            }
        }
    }
}
