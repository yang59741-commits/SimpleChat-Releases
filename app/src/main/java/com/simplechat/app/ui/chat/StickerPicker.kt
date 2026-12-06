package com.simplechat.app.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonized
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

private enum class StickerGroup {
    Recent,
    MyStickers,
}

@Composable
internal fun StickerPreference(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 3.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.sticker_assistant), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        AppSwitch(checked = enabled, onCheckedChange = null)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPicker(
    recent: List<String>,
    assistantEnabled: Boolean,
    onAssistantChange: (Boolean) -> Unit,
    canPick: Boolean,
    hasDraft: Boolean,
    onPick: (AlieSticker) -> Unit,
    onOpenCharacterStudio: (() -> Unit)? = null,
) {
    var group by rememberSaveable { mutableStateOf(StickerGroup.MyStickers) }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    val customStickers by AlieStickers.customFlow.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = LocalChatColors.current
    val items = remember(group, recent, customStickers) {
        when (group) {
            StickerGroup.Recent -> recent.mapNotNull(AlieStickers.byId::get)
            StickerGroup.MyStickers -> customStickers
        }
    }
    val wide = LocalConfiguration.current.screenWidthDp >= 560
    val chinese = LocalConfiguration.current.locales[0].language == "zh"
    val recentTitle = stringResource(R.string.sticker_group_recent)
    val myStickersTitle = if (chinese) "我的角色贴纸" else "My stickers"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SegmentedSwitch(
            options = StickerGroup.entries,
            selected = group,
            onSelect = { group = it },
            label = { option ->
                when (option) {
                    StickerGroup.Recent -> recentTitle
                    StickerGroup.MyStickers -> myStickersTitle
                }
            },
            height = 34.dp,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(if (assistantEnabled) R.string.sticker_auto_on else R.string.sticker_auto_off),
            modifier = Modifier.clip(SketchShapes.Small)
                .background(if (assistantEnabled) colors.capsuleSelected else colors.fieldBackground)
                .toggleable(value = assistantEnabled, role = Role.Switch, onValueChange = onAssistantChange)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (assistantEnabled) colors.sayText else colors.processText,
        )
    }
    if (customStickers.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .background(colors.fieldBackground, SketchShapes.Card)
                .crayonBorder(SketchShapes.Card, width = 1.2.dp, seed = 9)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (chinese) "还没有角色贴纸" else "No character stickers yet",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (chinese) {
                    "前往「设置 → 角色形象与画风工坊」用参考图一键绘制或上传你的专属角色贴纸，也可以在聊天图片里点「做成贴纸」收入这里。"
                } else {
                    "Open Settings → Character & Style Studio to generate or upload character stickers from a reference image, or tap \"Make sticker\" on any chat image."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
                textAlign = TextAlign.Center,
            )
            if (onOpenCharacterStudio != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (chinese) "前往角色工坊" else "Open Character Studio",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.sayText,
                    modifier = Modifier
                        .clip(SketchShapes.Small)
                        .background(colors.capsuleSelected)
                        .clickable(role = Role.Button, onClick = onOpenCharacterStudio)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    } else if (items.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.sticker_empty), color = colors.processText, style = MaterialTheme.typography.bodySmall)
        }
    } else key(group) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (wide) 6 else 4),
            modifier = Modifier.fillMaxWidth().heightIn(max = if (wide) 126.dp else 216.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(items, key = { it.id }) { sticker ->
                Column(
                    Modifier.clip(SketchShapes.Small).combinedClickable(
                        onClick = { if (canPick) onPick(sticker) else preview = sticker.id },
                        onLongClick = { preview = sticker.id },
                        onLongClickLabel = stringResource(R.string.sticker_enlarge),
                        role = Role.Button,
                    ).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StickerArt(sticker, Modifier.size(58.dp), sizeHint = 58.dp)
                    Text(if (chinese) sticker.label else sticker.englishLabel,
                        style = MaterialTheme.typography.labelSmall, color = colors.processText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    if (customStickers.isNotEmpty()) {
        DashedDivider()
        Text(stringResource(if (hasDraft) R.string.sticker_hint_draft else R.string.sticker_hint_pick),
            modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = colors.processText)
    }
    preview?.let { id -> AlieStickers.byId[id]?.let { sticker ->
        StickerPreview(
            sticker = sticker,
            onDismiss = { preview = null },
            onSend = if (canPick) ({ onPick(sticker) }) else null,
            onDelete = if (sticker.isCustom) ({
                (context.applicationContext as? com.simplechat.app.App)?.container?.customStickerStore?.delete(sticker.id)
            }) else null,
        )
    } }
}

@Composable
internal fun PendingSticker(sticker: AlieSticker, onRemove: () -> Unit) {
    val colors = LocalChatColors.current
    val label = if (LocalConfiguration.current.locales[0].language == "zh") sticker.label else sticker.englishLabel
    Row(
        Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp)
            .background(colors.card, SketchShapes.Small).crayonBorder(SketchShapes.Small, width = 1.dp)
            .padding(start = 7.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StickerArt(sticker, Modifier.size(34.dp), sizeHint = 34.dp)
        Text(label, fontSize = 13.sp)
        IconCircleButton(icon = AppIcons.Close, contentDescription = stringResource(R.string.sticker_remove),
            onClick = onRemove, size = 30.dp, iconSize = 15.dp)
    }
}
