package com.simplechat.app.ui.chat

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonized
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors

internal val StickerSmileIcon by lazy {
    ImageVector.Builder("StickerSmile", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = addPathNodes("M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z M8 14s1.4 2.5 4 2.5 4-2.5 4-2.5 M8.9 9.4h.1 M15 9.4h.1"),
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round,
        )
    }.build().crayonized()
}

// Store the attachment as a final line in the existing per-conversation draft.
// Switching chats, cancelling an edit and restoring the app all use the same draft value.
internal fun attachedDraftSticker(raw: String): AlieSticker? {
    if (!raw.endsWith("]]")) return null
    val line = raw.substringAfterLast('\n')
    if (!line.startsWith("[[sticker:")) return null
    val candidate = AlieStickers.byId[line.removePrefix("[[sticker:").removeSuffix("]]")] ?: return null
    return candidate.takeIf { AlieStickers.parse(raw).trailing.lastOrNull() == it }
}

internal fun withDraftSticker(text: String, sticker: AlieSticker?): String = when {
    sticker == null -> text
    text.isEmpty() -> sticker.token
    else -> text + "\n" + sticker.token
}

@Composable
internal fun StickerPreference(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val assistantName = rememberAssistantProfile().name
    Row(
        Modifier.fillMaxWidth().toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 3.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.sticker_assistant, assistantName),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        AppSwitch(checked = enabled, onCheckedChange = null)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPicker(
    recent: List<String>,
    onCreate: () -> Unit,
    canPick: Boolean,
    attachToDraft: Boolean,
    onPick: (AlieSticker) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val store = (context.applicationContext as App).container.customStickerStore
    val customStickers by store.flow.collectAsState()
    val customGroups by store.groups.collectAsState()
    val tabs = remember(customGroups) { buildStickerTabs(customGroups) }

    var selected by rememberSaveable(stateSaver = StickerTabSaver) { mutableStateOf<StickerTab>(StickerTab.Daily) }
    // 冷启动时分组异步加载，临时回退只影响显示，不能覆盖恢复的选项。
    var pendingScrollTab by remember { mutableStateOf(selected.takeUnless { it in tabs }) }
    val activeTab = remember(selected, tabs) { resolveStickerTab(selected, tabs) }

    val tabListState = rememberLazyListState()
    LaunchedEffect(tabs, pendingScrollTab) {
        val target = pendingScrollTab ?: return@LaunchedEffect
        if (target in tabs) {
            tabListState.animateScrollToItem(stickerTabListIndex(target, tabs))
            if (pendingScrollTab == target) pendingScrollTab = null
        }
    }

    var creatingGroup by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<String?>(null) }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = LocalChatColors.current

    val items = remember(activeTab, recent, customStickers, AlieStickers.catalogIndex) {
        stickersForTab(activeTab, recent)
    }
    val isCustomTab = activeTab != StickerTab.Recent && activeTab != StickerTab.Daily
    val wide = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { 560.dp.roundToPx() }
    val chinese = LocalConfiguration.current.locales[0].language == "zh"

    StickerGroupTabBar(
        tabs = tabs,
        selected = activeTab,
        onSelect = {
            pendingScrollTab = null
            selected = it
        },
        onCreateGroup = { creatingGroup = true },
        onManageGroup = { editingGroup = it },
        listState = tabListState,
        height = 34.dp,
    )

    if (items.isEmpty()) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                when {
                    !isCustomTab -> stringResource(R.string.sticker_empty)
                    customStickers.isEmpty() -> stringResource(R.string.custom_sticker_empty)
                    else -> stringResource(R.string.sticker_group_empty)
                },
                color = colors.processText,
                style = MaterialTheme.typography.bodySmall,
            )
            if (activeTab == StickerTab.Custom || (isCustomTab && customStickers.isEmpty())) {
                CapsuleButton(stringResource(R.string.sticker_mint_action), onClick = onCreate)
            }
        }
    } else key(activeTab) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (wide) 6 else 4),
            modifier = Modifier.fillMaxWidth().heightIn(max = if (wide) 126.dp else 216.dp)
                .guideAnchor(GuideTarget.StickerGrid),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(items, key = { it.id }) { sticker ->
                Column(
                    Modifier.clip(SketchShapes.Small).combinedClickable(
                        onClick = { if (canPick) onPick(sticker) else preview = sticker.id },
                        onLongClick = { preview = sticker.id },
                        onLongClickLabel = stringResource(if (sticker.isCustom) R.string.sticker_custom_manage else R.string.sticker_enlarge),
                        role = Role.Button,
                    ).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StickerArt(sticker, Modifier.size(58.dp), sizeHint = 58.dp)
                    Text(
                        if (chinese) sticker.label else sticker.englishLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    DashedDivider()
    Text(
        stringResource(
            when {
                isCustomTab && attachToDraft -> R.string.sticker_custom_hint_draft
                isCustomTab -> R.string.sticker_custom_hint_pick
                attachToDraft -> R.string.sticker_hint_draft
                else -> R.string.sticker_hint_pick
            },
        ),
        modifier = Modifier.padding(top = 6.dp),
        style = MaterialTheme.typography.labelSmall,
        color = colors.processText,
    )

    if (creatingGroup || editingGroup != null) {
        fun closeGroupDialog() {
            creatingGroup = false
            editingGroup = null
        }
        StickerGroupDialog(
            store = store,
            sticker = null,
            editingGroup = editingGroup,
            onDismiss = ::closeGroupDialog,
            onDone = { newGroup ->
                closeGroupDialog()
                val nextTab = if (newGroup == null) StickerTab.Custom else StickerTab.CustomGroup(newGroup)
                selected = nextTab
                pendingScrollTab = nextTab
            },
        )
    }

    preview?.let { id ->
        AlieStickers.byId[id]?.let { sticker ->
            StickerPreview(
                sticker = sticker,
                onDismiss = { preview = null },
                onSend = if (canPick) ({ onPick(sticker) }) else null,
                attachToDraft = attachToDraft,
                onDelete = if (sticker.isCustom) ({
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { store.delete(sticker.id) }
                        } catch (_: java.io.IOException) {
                            Toast.makeText(context, R.string.sticker_delete_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                }) else null,
            )
        }
    }
}

@Composable
internal fun PendingSticker(sticker: AlieSticker, onRemove: () -> Unit) {
    val colors = LocalChatColors.current
    val label = stickerArtLabel(sticker)
    Row(
        Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp)
            .background(colors.card, SketchShapes.Small).crayonBorder(SketchShapes.Small, color = colors.softLine, width = 1.dp)
            .padding(start = 7.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StickerArt(sticker, Modifier.size(34.dp), sizeHint = 34.dp)
        Text(label, Modifier.weight(1f, fill = false), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconCircleButton(
            icon = AppIcons.Close,
            contentDescription = stringResource(R.string.sticker_remove),
            onClick = onRemove,
            size = 30.dp,
            iconSize = 15.dp,
        )
    }
}
