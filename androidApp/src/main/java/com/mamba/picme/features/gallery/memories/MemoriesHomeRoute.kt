package com.mamba.picme.features.gallery.memories

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterListOff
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.MemoryPageTokens
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.model.MediaEntity
import com.mamba.picme.domain.person.GroupPhotoCombo
import com.mamba.picme.features.common.avatar.AvatarCaptureController
import com.mamba.picme.features.common.avatar.AvatarCaptureOrigin
import com.mamba.picme.features.common.avatar.AvatarCaptureTarget
import com.mamba.picme.features.common.topbar.AppTopBar
import com.mamba.picme.features.common.topbar.AppTopBarAction
import com.mamba.picme.features.common.topbar.TopBarIcons
import com.mamba.picme.features.main.MAIN_PAGE_MEMORY
import com.mamba.picme.features.main.MainFloatingBottomBar
import com.mamba.picme.features.person.PersonSaveError
import com.mamba.picme.features.person.PersonViewModel
import com.mamba.picme.features.person.components.GroupPhotoSection
import com.mamba.picme.features.person.components.PersonInfoScreen
import com.mamba.picme.features.person.components.PersonSection

/**
 * 故事融合页（主页面 Pager 页 1，Ardot `memory/feed` 297:7，2026-12-05 融合改版）：
 * 人物与故事合并为单页 feed，不再分段——顶栏（标题「故事」+ 筛选 + 设置）→ 故事分区
 * 大卡 feed（`MemoryScreen`）→ 末尾人物 section（`PersonSection` 人脸聚类卡轮播）
 * → 合影 section（2026-12-07，`GroupPhotoSection` 合影组合卡双列网格，空不挂槽位）。
 *
 * - 顶栏 actions：筛选（显示全部 / 隐藏未命名单人分组，作用于人物数据源）+ 设置；
 *   评分与重聚类顶栏入口按 Ardot 融合页设计移除（能力保留，见 spec person.yaml §1）
 * - 人物编辑（行内改名 / 详情覆盖层 / snackbar 引导）状态由本页承载，Activity 级
 *   [PersonViewModel] 为数据源；外部入口（设置页「人物」/ 相册人物过滤返回 / 扫描页
 *   「查看人物」/ OpenUI PEOPLE/MEMORY）统一直达本页
 * - 单根 Box：HorizontalPager 会把 page 多根节点沿主轴平铺到屏外（Pager 页单根铁律）
 * - 根页挂悬浮底 bar（故事项高亮，四项与 Pager 页序 1:1）
 */
@Suppress("LongMethod", "LongParameterList")
@Composable
fun MemoriesHomeRoute(
    memoriesViewModel: MemoriesViewModel,
    personViewModel: PersonViewModel,
    /** Memory 页大卡点击 → 故事详情页（memory_detail/{memoryId} 路由）。 */
    onNavigateToMemoryDetail: (String) -> Unit,
    /** 人物封面点击 → 相册页按该人物过滤。 */
    onNavigateToGallery: (Long) -> Unit,
    /** 人物编辑页相机角标：登记 pending 头像拍摄后切到相机页。 */
    onNavigateToCamera: () -> Unit,
    /** 底 bar 页切换出口（故事项=本页，高亮且点击空操作）。 */
    onSwitchMainPage: (Int) -> Unit,
    /** 顶栏设置 action（Ardot `ic/settings`）→ 设置页。 */
    onOpenSettings: () -> Unit,
    /** 旅程分区头「全部」（2026-12-05 晚三轮 Ardot sec_more）→ 全部旅程列表页。 */
    onViewAllTrips: () -> Unit,
    /** 人物分区头「全部」（Ardot sec_more）→ 全部人物列表页。 */
    onViewAllPersons: () -> Unit,
    /** 合影组合卡点击 → 相册 COMBO 过滤态（恰好该人物集合）。 */
    onComboClick: (GroupPhotoCombo) -> Unit,
    /** 合影分区头「全部」→ 全部合影列表页。 */
    onViewAllGroupPhotos: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(Unit) { personViewModel.reconcileAndLoad() }

    val persons by personViewModel.persons.collectAsState()
    val covers by personViewModel.covers.collectAsState()
    val relations by personViewModel.relations.collectAsState()
    val photoCounts by personViewModel.photoCounts.collectAsState()
    val editingPersonId by personViewModel.editingPersonId.collectAsState()
    val errorMessage by personViewModel.errorMessage.collectAsState()
    val showAll by personViewModel.showAll.collectAsState()
    val totalPersonCount by personViewModel.totalPersonCount.collectAsState()
    val groupPhotoCombos by personViewModel.groupPhotoCombos.collectAsStateWithLifecycle()

    var infoTarget by remember { mutableStateOf<PersonEntity?>(null) }
    var infoPhotos by remember { mutableStateOf<List<MediaEntity>>(emptyList()) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(errorMessage) {
        errorMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            personViewModel.clearError()
        }
    }

    // 保存被拒的类型化错误 → 本地化 snackbar 引导（如未标记「这是我」时声明关系）
    val saveError by personViewModel.saveError.collectAsState()
    LaunchedEffect(saveError) {
        when (saveError) {
            PersonSaveError.SELF_NOT_DECLARED -> {
                snackbarHostState.showSnackbar(resources.getString(R.string.person_relation_need_self))
                personViewModel.clearSaveError()
            }
            PersonSaveError.SUBJECT_NOT_FOUND -> {
                snackbarHostState.showSnackbar(resources.getString(R.string.person_save_subject_gone))
                personViewModel.clearSaveError()
            }
            null -> Unit
        }
    }

    LaunchedEffect(showAll, persons.size, totalPersonCount) {
        val hidden = totalPersonCount - persons.size
        if (hidden > 0 && !showAll) {
            snackbarHostState.showSnackbar(
                resources.getString(R.string.people_filter_hidden_hint, hidden)
            )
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
            AppTopBar(
                title = { Text(stringResource(R.string.memory_title)) },
                // 故事页标题 22sp 页级覆盖（Ardot memory/feed page_title；全局顶栏标题 17sp）
                titleFontSize = MemoryPageTokens.pageTitleFontSize.value.sp,
                actions = {
                    // 显示全部 / 隐藏未命名单人分组（作用于人物 section 数据源）
                    // 光学校正：FilterList/Off 三线字形密度重心比圆形字形高 ~1.8dp（设备 3x 实测 6px），
                    // 下移 2dp 使两 action 视觉中轴对齐（用户反馈）
                    AppTopBarAction(
                        icon = if (showAll) Icons.Outlined.FilterListOff else TopBarIcons.FilterFunnel,
                        contentDescription = stringResource(
                            if (showAll) R.string.people_filter_hide_singletons else R.string.people_filter_show_all
                        ),
                        onClick = { personViewModel.toggleShowAll() },
                        modifier = Modifier.offset(y = 2.dp)
                    )
                    AppTopBarAction(
                        icon = TopBarIcons.Settings,
                        contentDescription = stringResource(R.string.settings),
                        onClick = onOpenSettings,
                    )
                },
            )
            MemoryScreen(
                memoriesViewModel = memoriesViewModel,
                onNavigateToMemoryDetail = onNavigateToMemoryDetail,
                onViewAllTrips = onViewAllTrips,
                peopleSection = if (persons.isNotEmpty()) {
                    {
                        PersonSection(
                            persons = persons,
                            covers = covers,
                            relations = relations,
                            photoCounts = photoCounts,
                            editingPersonId = editingPersonId,
                            onCoverClick = { person -> onNavigateToGallery(person.personId) },
                            onNameClick = { person -> personViewModel.startEditing(person.personId) },
                            onNameSave = { person, name -> personViewModel.updateName(person.personId, name) },
                            onNameCancel = { personViewModel.stopEditing() },
                            onInfoClick = { person -> infoTarget = person },
                            onViewAllClick = onViewAllPersons,
                        )
                    }
                } else {
                    null
                },
                groupPhotosSection = if (groupPhotoCombos.isNotEmpty()) {
                    {
                        GroupPhotoSection(
                            combos = groupPhotoCombos,
                            onComboClick = onComboClick,
                            onViewAllClick = onViewAllGroupPhotos,
                        )
                    }
                } else {
                    null
                },
            )
        }

        // snackbar：悬于悬浮底 bar 之上
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 96.dp),
        )

        // 人物编辑详情覆盖层（people/detail 171:87）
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

        // 悬浮底 bar：故事项 selected 高亮（共享组件，四项与 Pager 页序 1:1）
        MainFloatingBottomBar(
            selectedMainPage = MAIN_PAGE_MEMORY,
            onSwitchPage = onSwitchMainPage,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
        )
    }
}
