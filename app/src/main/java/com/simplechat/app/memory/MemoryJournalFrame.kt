package com.simplechat.app.memory

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.SimpleChatTheme

internal enum class MemorySegment { LIBRARY, ZINE }
@Composable
internal fun MemoryJournalFrame(
    modifier: Modifier,
    segment: MemorySegment,
    onSegmentChange: (MemorySegment) -> Unit,
    memoryCount: Int,
    canManage: Boolean,
    zineCount: Int,
    canAdd: Boolean,
    onAdd: () -> Unit,
    canClear: Boolean,
    onManage: () -> Unit,
    onClear: () -> Unit,
    onOpenZineSettings: () -> Unit,
    listViewMode: Boolean,
    onOpenPreference: () -> Unit,
    onToggleView: () -> Unit,
    statusBanner: @Composable BoxScope.() -> Unit = {},
    onReplayTour: (() -> Unit)? = null,
    zineContent: @Composable () -> Unit,
    libraryContent: @Composable (MemoryArtwork) -> Unit,
) {
    val resources = LocalResources.current
    val artwork = rememberMemoryArtwork(active = segment == MemorySegment.LIBRARY && !listViewMode)
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier = modifier.fillMaxSize().paper().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            SettingsTopBar(
                title = stringResource(if (segment == MemorySegment.ZINE) R.string.zine_tab_title else R.string.settings_memory),
                action = {
                    if (segment == MemorySegment.ZINE) {
                        TopBarCircleButton(
                            icon = AppIcons.Settings,
                            contentDescription = stringResource(R.string.zine_settings_title),
                            onClick = onOpenZineSettings,
                        )
                    } else {
                        if (onReplayTour != null) TourReplayButton(onReplayTour)
                        TopBarCircleButton(
                            icon = AppIcons.Add,
                            modifier = Modifier.guideAnchor(GuideTarget.MemoryAdd),
                            contentDescription = stringResource(R.string.memory_add),
                            onClick = onAdd,
                            enabled = canAdd,
                        )
                        Box {
                            TopBarCircleButton(
                                icon = AppIcons.More,
                                contentDescription = stringResource(R.string.memory_actions),
                                onClick = { menuOpen = true },
                                modifier = Modifier.guideAnchor(GuideTarget.MemoryPreference),
                            )
                            AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                AppMenuItem(
                                    label = stringResource(R.string.memory_settings_title),
                                    icon = AppIcons.Sliders,
                                ) {
                                    menuOpen = false
                                    onOpenPreference()
                                }
                                AppMenuItem(
                                    label = stringResource(if (listViewMode) R.string.memory_view_brain else R.string.memory_view_list),
                                    icon = if (listViewMode) AppIcons.Brain else AppIcons.ListChecks,
                                ) {
                                    menuOpen = false
                                    onToggleView()
                                }
                                if (canManage) {
                                    AppMenuItem(
                                        label = stringResource(R.string.memory_manage_selected),
                                        icon = AppIcons.Edit,
                                    ) {
                                        menuOpen = false
                                        onManage()
                                    }
                                }
                                if (canClear) {
                                    AppMenuDivider()
                                    AppMenuItem(
                                        label = stringResource(R.string.memory_clear_all),
                                        icon = AppIcons.Trash,
                                        destructive = true,
                                    ) {
                                        menuOpen = false
                                        onClear()
                                    }
                                }
                            }
                        }
                    }
                },
            )
            Box(
                modifier = Modifier
                    .widthIn(max = Space.ContentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 19.dp, vertical = 4.dp)
                    .guideAnchor(GuideTarget.MemorySegments),
            ) {
                SegmentedSwitch(
                    options = listOf(MemorySegment.LIBRARY, MemorySegment.ZINE),
                    selected = segment,
                    onSelect = onSegmentChange,
                    label = { seg ->
                        when (seg) {
                            MemorySegment.LIBRARY -> resources.getString(R.string.memory_seg_library, memoryCount)
                            MemorySegment.ZINE -> resources.getString(R.string.memory_seg_zine, zineCount)
                        }
                    },
                )
            }
            val segmentStates = rememberSaveableStateHolder()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = Space.ContentMaxWidth)
                    .fillMaxWidth(),
            ) {
                segmentStates.SaveableStateProvider(segment.name) {
                    if (segment == MemorySegment.ZINE) {
                        zineContent()
                    } else {
                        libraryContent(artwork)
                    }
                }
            }
        }
        if (segment == MemorySegment.LIBRARY) statusBanner()
    }
}

@Preview(name = "Memory · day", locale = "zh", widthDp = 386, heightDp = 720)
@Preview(name = "Memory · night", locale = "zh", widthDp = 386, heightDp = 720, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MemoryJournalPreview() {
    SimpleChatTheme {
        val entries = remember {
            listOf(MemoryEntry(topic = "写作习惯", category = "preference", pinned = true, content = "整理读书笔记时，按摘录、想法和下一步分三段。"))
        }
        MemoryJournalFrame(
            modifier = Modifier,
            segment = MemorySegment.LIBRARY,
            onSegmentChange = {},
            memoryCount = 1,
            canManage = true,
            listViewMode = true,
            onOpenPreference = {},
            onToggleView = {},
            zineCount = 0,
            canAdd = true,
            onAdd = {},
            canClear = true,
            onManage = {},
            onClear = {},
            onOpenZineSettings = {},
            zineContent = {},
            libraryContent = {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 19.dp, end = 19.dp, bottom = 20.dp),
                ) {
                    memoryListItems(
                        ordinaryCount = 1,
                        adventureCount = 0,
                        entries = entries,
                        filtering = false,
                        enabled = true,
                        canConsolidate = false,
                        onConsolidate = {},
                        onEdit = {},
                        onTogglePin = {},
                        onOpenSource = { _, _ -> },
                        onDelete = {},
                    )
                }
            },
        )
    }
}
