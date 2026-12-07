package com.mamba.picme.features.person

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.MemoryPageTokens
import com.mamba.picme.domain.person.GroupPhotoCombo
import com.mamba.picme.features.common.topbar.AppTopBar
import com.mamba.picme.features.person.components.GroupPhotoCard

/**
 * 全部合影列表页（路由 `group_photo_list`，故事页合影分区「全部」入口；spec group-photos.yaml）：
 * 顶栏「合影」+ 双列网格列全部合影组合（feed 分区只露前 4 个，本页为全量出口）。
 * 数据源 = Activity 级 [PersonViewModel.groupPhotoCombos]（与融合页同一流，改名/重聚类自动跟随）。
 * 纯组合浏览页：不触发 reconcileAndLoad（聚类维护归人物页）。
 */
@Composable
fun GroupPhotoListScreen(
    personViewModel: PersonViewModel,
    onComboClick: (GroupPhotoCombo) -> Unit,
    onBack: () -> Unit,
) {
    val combos by personViewModel.groupPhotoCombos.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        AppTopBar(title = stringResource(R.string.memory_section_group_photos), onBack = onBack)
        if (combos.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.group_photo_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(all = MemoryPageTokens.sectionHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
            ) {
                items(combos, key = { combo -> combo.memberIds.joinToString(",") }) { combo ->
                    GroupPhotoCard(
                        combo = combo,
                        onClick = { onComboClick(combo) },
                    )
                }
            }
        }
    }
}
