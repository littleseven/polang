package com.mamba.picme.features.person

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.MemoryPageTokens
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.model.MediaEntity
import com.mamba.picme.features.common.avatar.AvatarCaptureController
import com.mamba.picme.features.common.avatar.AvatarCaptureOrigin
import com.mamba.picme.features.common.avatar.AvatarCaptureTarget
import com.mamba.picme.features.common.topbar.AppTopBar
import com.mamba.picme.features.person.components.PersonInfoScreen
import com.mamba.picme.features.person.components.PersonListItem

/**
 * 全部人物列表页（路由 `person_list`，2026-12-05 晚三轮 Ardot `sec_more` 入口，无独立设计帧——
 * 轻量自建：顶栏「人物」+ 双列网格，卡复用 [PersonListItem] 与融合页人物 section 同构）：
 * 列全部人物聚类（融合页 section 为浏览入口，本页为全量出口）；行内改名 / 详情编辑覆盖层
 * （含换封面、头像拍摄、重新评分）与融合页同一套交互。数据源为本路由自持有的
 * [PersonViewModel] 实例（与融合页 Activity 级实例并存，同源 Room 流，数据一致）。
 */
@Suppress("LongMethod")
@Composable
fun PersonListScreen(
    personViewModel: PersonViewModel,
    onNavigateToGallery: (Long) -> Unit,
    onNavigateToCamera: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { personViewModel.reconcileAndLoad() }

    val persons by personViewModel.persons.collectAsState()
    val covers by personViewModel.covers.collectAsState()
    val relations by personViewModel.relations.collectAsState()
    val photoCounts by personViewModel.photoCounts.collectAsState()
    val editingPersonId by personViewModel.editingPersonId.collectAsState()
    val errorMessage by personViewModel.errorMessage.collectAsState()

    var infoTarget by remember { mutableStateOf<PersonEntity?>(null) }
    var infoPhotos by remember { mutableStateOf<List<MediaEntity>>(emptyList()) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(errorMessage) {
        errorMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            personViewModel.clearError()
        }
    }

    LaunchedEffect(infoTarget) {
        val target = infoTarget
        infoPhotos = if (target != null) {
            personViewModel.loadPhotosByPerson(target.personId)
        } else {
            emptyList()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AppTopBar(title = stringResource(R.string.memory_section_people), onBack = onBack)
            if (persons.isEmpty()) {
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
                    horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                    verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                ) {
                    items(persons, key = { person -> person.personId }) { person ->
                        PersonListItem(
                            person = person,
                            cover = covers[person.personId],
                            relation = relations[person.personId],
                            photoCount = photoCounts[person.personId] ?: person.faceCount,
                            isEditingName = editingPersonId == person.personId,
                            onCoverClick = { onNavigateToGallery(person.personId) },
                            onNameClick = { personViewModel.startEditing(person.personId) },
                            onNameSave = { name -> personViewModel.updateName(person.personId, name) },
                            onNameCancel = { personViewModel.stopEditing() },
                            onInfoClick = { infoTarget = person },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        )

        infoTarget?.let { person ->
            PersonInfoScreen(
                person = person,
                relation = relations[person.personId],
                cover = covers[person.personId],
                photos = infoPhotos,
                onSave = { name, relation, customLabel, isSelf ->
                    personViewModel.updatePersonInfo(person.personId, name, relation, customLabel, isSelf)
                },
                onNavigateBack = { infoTarget = null },
                onCaptureAvatar = {
                    AvatarCaptureController.begin(
                        AvatarCaptureTarget.Person(person.personId),
                        AvatarCaptureOrigin.PEOPLE_PAGE
                    )
                    onNavigateToCamera()
                },
                onUpdateCover = { photo ->
                    personViewModel.updateCover(person.personId, photo.id)
                },
                onRescore = {
                    val app = context.applicationContext as? PoLangApplication
                    app?.container?.aestheticScoreWorker?.runOnceForPerson(person.personId)
                    personViewModel.reconcileAndLoad()
                }
            )
        }
    }
}
