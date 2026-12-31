package com.simplechat.app.media

import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.Toast
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.CardActionButton
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「角色卡与画风卡」底部抽屉：支持挑选素材卡直接挂载到生图参考，或删除自建卡。
 */
@Composable
internal fun VisualVaultSheet(
    vaultStore: VisualVaultStore,
    selectedCardIds: Set<String> = emptySet(),
    onPickCard: (VaultCard) -> Unit,
    onDeleteCustom: (VaultCard) -> Unit,
    onDismiss: () -> Unit,
) {
    val state by remember(vaultStore) { vaultStore.flow() }.collectAsState(initial = remember(vaultStore) { vaultStore.read() })
    var tab by rememberSaveable { mutableStateOf(VaultCardKind.CHARACTER) }
    var deleting by remember { mutableStateOf<VaultCard?>(null) }
    deleting?.let { card ->
        AppConfirmDialog(
            title = stringResource(R.string.vault_confirm_delete_title),
            message = stringResource(R.string.vault_confirm_delete_body, card.name),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                onDeleteCustom(card)
            },
        )
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<VaultCard?>(null) }
    var picked by remember { mutableStateOf(emptyList<Attachment>()) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberReferenceImagesPicker(
        enabled = !saving,
        maxItems = if (tab == VaultCardKind.CHARACTER) 3 else 1,
        onSelected = { picked = it },
        onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
        onLoading = {},
    )
    val existing = editing
    if (existing != null || picked.isNotEmpty()) {
        SaveToVaultDialog(
            initialKind = existing?.kind ?: tab,
            defaultName = existing?.name.orEmpty(),
            defaultNote = existing?.note.orEmpty(),
            lockedKind = true,
            saving = saving,
            onDismiss = { if (!saving) { editing = null; picked = emptyList() } },
        ) { kind, name, note ->
            if (!saving) {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (existing != null) vaultStore.editCustomCard(existing.id, name, note)
                            else vaultStore.saveCard(kind, name, note, picked.map { AttachmentFiles.materialize(context, it).also { image -> require(image.data.isNotBlank()) } })
                        }
                        picked = emptyList()
                        editing = null
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { Toast.makeText(context, R.string.attach_read_failed, Toast.LENGTH_LONG).show() }
                    finally { saving = false }
                }
            }
        }
    }
    val cards = if (tab == VaultCardKind.CHARACTER) state.characters else state.styles
    val colors = LocalChatColors.current

    CrayonSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.vault_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    size = 44.dp,
                )
            }
            val charLabel = stringResource(R.string.vault_tab_characters)
            val styleLabel = stringResource(R.string.vault_tab_styles)
            SegmentedSwitch(
                options = VaultCardKind.entries,
                selected = tab,
                onSelect = { tab = it },
                label = { if (it == VaultCardKind.CHARACTER) charLabel else styleLabel },
                height = 36.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            CapsuleButton(
                text = stringResource(if (tab == VaultCardKind.CHARACTER) R.string.vault_add_char else R.string.vault_add_style),
                onClick = picker.gallery,
            )
            if (cards.isEmpty()) {
                Text(
                    text = stringResource(
                        if (tab == VaultCardKind.CHARACTER) R.string.vault_empty_chars else R.string.vault_empty_styles,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.processText,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(cards, key = { it.id }) { card ->
                        VaultCardRow(
                            card = card,
                            vaultStore = vaultStore,
                            selected = card.id in selectedCardIds,
                            onPick = { onPickCard(card) },
                            onEdit = if (card.fromReward) null else ({ editing = card }),
                            onDelete = if (card.fromReward) null else ({ deleting = card }),
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            SheetButton(
                text = if (selectedCardIds.isNotEmpty()) {
                    stringResource(R.string.vault_done_with_count, selectedCardIds.size)
                } else {
                    stringResource(R.string.vault_done_button)
                },
                onClick = onDismiss,
                primary = selectedCardIds.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun VaultCardRow(
    card: VaultCard,
    vaultStore: VisualVaultStore,
    selected: Boolean,
    onPick: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onEdit: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val coverFile = remember(card.id, card.imageFiles) {
        card.imageFiles.firstOrNull()?.let { vaultStore.resolveFile(card, it) }
    }
    val bitmap = rememberVaultThumbnail(coverFile)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = SketchShapes.CardNeat,
                background = if (selected) colors.capsuleSelected else colors.fieldBackground.copy(alpha = 0.45f),
                onClick = { onPick?.invoke() },
                shadow = false,
                borderWidth = if (selected) 1.5.dp else 1.dp,
                borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.outline,
                wobble = 0.5f,
                enabled = onPick != null,
            )
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(SketchShapes.Small)
                .background(colors.fieldBackground)
                .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, wobble = 0.4f),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = card.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Icon(
                    imageVector = if (card.kind == VaultCardKind.CHARACTER) AppIcons.Users else AppIcons.Palette,
                    contentDescription = null,
                    tint = colors.processText,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "#${card.name}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (card.imageFiles.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.vault_ref_count, card.imageFiles.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.processText,
                    )
                }
            }
            if (card.note.isNotBlank()) {
                Text(
                    text = card.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (card.fromReward) {
                Text(
                    text = stringResource(if (LocalMedicationPrivacy.current) R.string.daily_checkin_vault else R.string.vault_from_reward),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (card.paletteHex.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 2.dp)) {
                    card.paletteHex.take(5).forEach { hex ->
                        val parsed = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
                        if (parsed != null) {
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(parsed)
                                    .crayonBorder(CircleShape, colors.crayonLine.copy(alpha = 0.45f), width = 0.8.dp, wobble = 0.2f),
                            )
                        }
                    }
                }
            }
        }
        if (onPick != null) {
            CardActionButton(
                text = if (selected) stringResource(R.string.imagegen_as_reference_added) else stringResource(R.string.vault_use_card),
                onClick = onPick,
            )
        }
        if (onEdit != null) CardActionButton(
            text = stringResource(R.string.action_edit),
            emphasized = false,
            onClick = onEdit,
        )
        if (onDelete != null) {
            IconCircleButton(
                icon = AppIcons.Trash,
                contentDescription = stringResource(R.string.action_delete),
                onClick = onDelete,
                size = 38.dp,
                iconSize = 18.dp,
            )
        }
    }
}

/** 从成品图一键存为「角色卡」或「提炼画风卡」的轻弹窗。 */
@Composable
internal fun SaveToVaultDialog(
    initialKind: VaultCardKind,
    defaultName: String = "",
    defaultNote: String = "",
    lockedKind: Boolean = false,
    saving: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (kind: VaultCardKind, name: String, note: String) -> Unit,
) {
    val colors = LocalChatColors.current
    val assistantName = rememberAssistantProfile().name
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var note by rememberSaveable { mutableStateOf(defaultNote) }
    val charLabel = stringResource(R.string.vault_tab_characters)
    val styleLabel = stringResource(R.string.vault_tab_styles)

    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(
                    if (kind == VaultCardKind.CHARACTER) R.string.vault_save_as_char else R.string.vault_extract_style,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            if (!lockedKind) SegmentedSwitch(
                options = VaultCardKind.entries,
                selected = kind,
                onSelect = { kind = it },
                label = { if (it == VaultCardKind.CHARACTER) charLabel else styleLabel },
                height = 34.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, seed = 4)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = name,
                    onValueChange = { if (it.length <= 24) name = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (name.isEmpty()) Text(stringResource(R.string.vault_name_hint, assistantName), style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                        inner()
                    },
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, seed = 5)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = note,
                    onValueChange = { if (it.length <= 120) note = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    decorationBox = { inner ->
                        if (note.isEmpty()) Text(stringResource(R.string.vault_note_hint), style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                        inner()
                    },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f))
                SheetButton(
                    text = stringResource(R.string.action_save),
                    onClick = { onConfirm(kind, name.trim(), note.trim()) },
                    modifier = Modifier.weight(1f),
                    primary = true,
                    enabled = name.isNotBlank() && !saving,
                )
            }
        }
    }
}

private const val VaultThumbnailCacheBytes = 16 * 1024 * 1024 // 16 MB

private val VaultThumbnailCache = object : LruCache<String, ImageBitmap>(VaultThumbnailCacheBytes) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        value.asAndroidBitmap().allocationByteCount.coerceAtLeast(1)
}

private val VaultThumbnailMtimes = ConcurrentHashMap<String, Long>()

/** 释放角色卡与画风卡缩略图内存缓存（供 `App.onTrimMemory` 调用）。 */
fun clearVaultThumbnailCache() {
    VaultThumbnailCache.evictAll()
    VaultThumbnailMtimes.clear()
}

@Composable
internal fun rememberVaultThumbnail(file: File?, maxEdge: Int = 220): ImageBitmap? {
    val path = file?.absolutePath
    val cacheKey = if (path != null) "$path@$maxEdge" else null
    val cached = remember(cacheKey) { cacheKey?.let { VaultThumbnailCache.get(it) } }
    var bitmap by remember(cacheKey) { mutableStateOf(cached) }
    LaunchedEffect(cacheKey) {
        if (file == null || cacheKey == null) {
            bitmap = null
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            if (!file.isFile) {
                VaultThumbnailCache.remove(cacheKey)
                VaultThumbnailMtimes.remove(cacheKey)
                return@withContext null
            }
            val mtime = file.lastModified()
            val hit = VaultThumbnailCache.get(cacheKey)
            if (hit != null && VaultThumbnailMtimes[cacheKey] == mtime) {
                return@withContext hit
            }
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                if (longest <= 0) return@runCatching null
                var sample = 1
                var edge = longest
                while (edge / 2 >= maxEdge) {
                    sample *= 2
                    edge /= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
            }.getOrNull()?.also { decoded ->
                val bytes = decoded.asAndroidBitmap().allocationByteCount
                if (bytes <= VaultThumbnailCacheBytes / 2) {
                    VaultThumbnailCache.put(cacheKey, decoded)
                    VaultThumbnailMtimes[cacheKey] = mtime
                }
            }
        }
        bitmap = loaded
    }
    return bitmap
}
