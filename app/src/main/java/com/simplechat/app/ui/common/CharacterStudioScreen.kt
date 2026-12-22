package com.simplechat.app.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal enum class CharacterStudioDrawGate { READY, MISSING_REFERENCE, MISSING_KEY }

internal fun characterStudioDrawGate(hasReference: Boolean, hasImageKey: Boolean): CharacterStudioDrawGate = when {
    !hasReference -> CharacterStudioDrawGate.MISSING_REFERENCE
    !hasImageKey -> CharacterStudioDrawGate.MISSING_KEY
    else -> CharacterStudioDrawGate.READY
}

// 相册打开时 Activity 可能被系统回收，仅保存目标标识，避免丢失选图结果。
internal sealed class StudioUploadTarget(val key: String) {
    data object Reference : StudioUploadTarget("reference")
    data class Slot(val slot: CharacterAssetSlot) : StudioUploadTarget("slot:" + slot.id)
    data class Sticker(val preset: CharacterStickerPreset) : StudioUploadTarget("sticker:" + preset.id)

    companion object {
        fun restore(key: String): StudioUploadTarget? = when (key.substringBefore(':')) {
            "reference" -> Reference
            "slot" -> CharacterAssetSlot.entries.firstOrNull { it.id == key.substringAfter(':') }?.let { Slot(it) }
            "sticker" -> CharacterKitPrompts.StickerPresets.firstOrNull { it.id == key.substringAfter(':') }?.let { Sticker(it) }
            else -> null
        }
    }
}

@Immutable
private data class StudioGenerationProgress(val currentLabel: String, val currentIndex: Int = 1, val totalCount: Int = 1)

@Immutable
private data class StudioBatchSummary(val succeeded: Int, val total: Int, val errors: List<String>)

/**
 * Fu chat 公开版「角色形象与画风工坊」。
 *
 * 由 `SettingsScreen` 外层统一提供滚动容器与顶栏；按 V3 蜡笔手账语言组织为三大区块：
 * 1. 工坊准备（主角参考图 / 一键换角色 / 生图模型 / 画风总纲提示词）
 * 2. 四大种类工坊区（主头像日夜 / 开屏 6 表情 / 侧边栏 6 形象 / 聊天 8 贴纸）
 * 3. 底部安全重置确认
 */
@Composable
fun CharacterStudioScreen(
    onOpenImageModelSettings: () -> Unit,
    onPreviewSplash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val customStickers by container.customStickerStore.flow.collectAsStateWithLifecycle()
    val mediaConfig by remember(container) {
        container.mediaConfigStore.flow.catch { emit(MediaConfig()) }
    }.collectAsState(initial = MediaConfig())

    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val english = remember(configuration) {
        val locale = configuration.locales.takeIf { !it.isEmpty }?.get(0)
        locale?.language?.equals("en", ignoreCase = true) == true
    }

    var selectedCategoryName by rememberSaveable { mutableStateOf(CharacterAssetCategory.AVATAR.name) }
    val selectedCategory = remember(selectedCategoryName) {
        CharacterAssetCategory.entries.firstOrNull { it.name == selectedCategoryName } ?: CharacterAssetCategory.AVATAR
    }

    var pendingUploadKey by rememberSaveable { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<StudioGenerationProgress?>(null) }
    var batchSummary by remember { mutableStateOf<StudioBatchSummary?>(null) }
    var styleEditorOpen by rememberSaveable { mutableStateOf(false) }
    var resetDialogOpen by remember { mutableStateOf(false) }
    var singleDraw by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var batchDialogOpen by remember { mutableStateOf(false) }
    var savingAppearance by remember { mutableStateOf(false) }

    val isBusy = activeJob != null || savingAppearance || !kitState.initialized
    val canDraw = kitState.hasReference && mediaConfig.hasImageApiKey
    val effectiveStylePrompt = remember(kitState.customStylePrompt, english) {
        CharacterKitPrompts.effectiveStylePrompt(kitState.customStylePrompt, english)
    }

    fun copyToClipboard(text: String, toastRes: Int) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Fu chat prompt", text))
        Toast.makeText(context, toastRes, Toast.LENGTH_SHORT).show()
    }

    suspend fun handlePickedImage(target: StudioUploadTarget, uri: Uri) {
        when (target) {
            StudioUploadTarget.Reference -> {
                val ok = kitStore.saveReference(uri)
                Toast.makeText(context, if (ok) R.string.fu_studio_ref_saved else R.string.fu_studio_ref_failed, Toast.LENGTH_SHORT).show()
            }
            is StudioUploadTarget.Slot -> {
                val ok = kitStore.saveSlotFromUri(target.slot, uri)
                val label = context.getString(target.slot.labelRes)
                val msg = if (ok) context.getString(R.string.fu_studio_slot_applied, label) else context.getString(R.string.fu_studio_ref_failed)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
            is StudioUploadTarget.Sticker -> {
                val bitmap = kitStore.decodeUriBitmap(uri, maxEdge = 1024)
                if (bitmap == null) {
                    Toast.makeText(context, R.string.fu_studio_ref_failed, Toast.LENGTH_SHORT).show()
                } else {
                    val label = target.preset.localizedLabel(english)
                    container.customStickerStore.addBitmapSticker(bitmap, label, target.preset.sceneHint)
                        .onSuccess { Toast.makeText(context, context.getString(R.string.fu_studio_sticker_added, label), Toast.LENGTH_SHORT).show() }
                        .onFailure { err -> Toast.makeText(context, context.getString(R.string.fu_studio_draw_failed, label, err.userMessage()), Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = pendingUploadKey?.let { StudioUploadTarget.restore(it) }
        pendingUploadKey = null
        if (uri != null && target != null) {
            savingAppearance = true
            scope.launch {
                try { handlePickedImage(target, uri) } finally { savingAppearance = false }
            }
        }
    }

    fun launchPicker(target: StudioUploadTarget) {
        if (pendingUploadKey != null || activeJob != null || savingAppearance) return
        pendingUploadKey = target.key
        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    suspend fun generateBitmapWithUserModel(prompt: String, reference: Attachment): Bitmap {
        val options = ImageOptions(size = "2K", watermark = false)
        val references = listOf(reference)
        val generated = container.mediaApi.generateImage(config = mediaConfig, prompt = prompt, references = references, options = options)
        runCatching {
            val cost = ImageOptions.estimatedCostFen(references.size, options, ImageOptions.pricingModel(mediaConfig), generated)
            container.tokenLedgerStore.appendImage(
                ImageUsageEntry(
                    id = "studio-${UUID.randomUUID()}",
                    model = mediaConfig.imageModel,
                    source = "character_studio",
                    referenceCount = references.size,
                    transparent = options.transparent,
                    estimatedCostFen = cost,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
        return withContext(Dispatchers.Default) { kitStore.decodeAttachmentBitmap(generated) }
            ?: error(context.getString(R.string.media_err_image_format))
    }

    fun ensureCanDraw(): Boolean = when (characterStudioDrawGate(kitState.hasReference, mediaConfig.hasImageApiKey)) {
        CharacterStudioDrawGate.READY -> true
        CharacterStudioDrawGate.MISSING_REFERENCE -> {
            Toast.makeText(context, R.string.fu_studio_need_reference, Toast.LENGTH_LONG).show()
            false
        }
        CharacterStudioDrawGate.MISSING_KEY -> {
            Toast.makeText(context, R.string.fu_studio_need_model_key, Toast.LENGTH_LONG).show()
            false
        }
    }

    suspend fun drawSlotWithReference(slot: CharacterAssetSlot, reference: Attachment) {
        val prompt = CharacterKitPrompts.buildSlotPrompt(slot, kitState.customStylePrompt, hasReference = true, english = english)
        val bitmap = generateBitmapWithUserModel(prompt, reference)
        try {
            check(kitStore.saveSlotBitmap(slot, bitmap)) { context.getString(R.string.error_write_failed) }
        } finally {
            bitmap.recycle()
        }
    }

    suspend fun drawStickerWithReference(preset: CharacterStickerPreset, reference: Attachment) {
        val prompt = CharacterKitPrompts.buildStickerPrompt(preset, kitState.customStylePrompt, hasReference = true, english = english)
        val bitmap = generateBitmapWithUserModel(prompt, reference)
        container.customStickerStore.addBitmapSticker(bitmap, preset.localizedLabel(english), preset.sceneHint).getOrThrow()
    }

    fun launchSingleDraw(label: String, successText: String, drawBlock: suspend (Attachment) -> Unit) {
        if (activeJob != null || savingAppearance || !ensureCanDraw()) return
        batchSummary = null
        activeJob = scope.launch {
            try {
                val reference = kitStore.loadReferenceAttachment()
                if (reference == null) {
                    Toast.makeText(context, R.string.fu_studio_need_reference, Toast.LENGTH_LONG).show()
                    return@launch
                }
                progress = StudioGenerationProgress(label)
                drawBlock(reference)
                Toast.makeText(context, successText, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                Toast.makeText(context, R.string.fu_studio_cancelled, Toast.LENGTH_SHORT).show()
                throw cancelled
            } catch (error: Exception) {
                val msg = context.getString(R.string.fu_studio_draw_failed, label, error.userMessage())
                batchSummary = StudioBatchSummary(succeeded = 0, total = 1, errors = listOf(msg))
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } finally {
                progress = null
                activeJob = null
            }
        }
    }

    fun drawSingleSlot(slot: CharacterAssetSlot) {
        val label = context.getString(slot.labelRes)
        launchSingleDraw(label, context.getString(R.string.fu_studio_slot_applied, label)) { ref ->
            drawSlotWithReference(slot, ref)
        }
    }

    fun drawSingleSticker(preset: CharacterStickerPreset) {
        val label = preset.localizedLabel(english)
        launchSingleDraw(label, context.getString(R.string.fu_studio_sticker_added, label)) { ref ->
            drawStickerWithReference(preset, ref)
        }
    }

    fun <T> launchBatchDraw(items: List<T>, labelOf: (T) -> String, drawOne: suspend (T, Attachment) -> Unit) {
        if (activeJob != null || savingAppearance || items.isEmpty() || !ensureCanDraw()) return
        batchSummary = null
        activeJob = scope.launch {
            var succeeded = 0
            val errors = mutableListOf<String>()
            try {
                val reference = kitStore.loadReferenceAttachment()
                if (reference == null) {
                    Toast.makeText(context, R.string.fu_studio_need_reference, Toast.LENGTH_LONG).show()
                    return@launch
                }
                items.forEachIndexed { idx, item ->
                    val label = labelOf(item)
                    progress = StudioGenerationProgress(label, currentIndex = idx + 1, totalCount = items.size)
                    try {
                        drawOne(item, reference)
                        succeeded++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        errors += context.getString(R.string.fu_studio_draw_failed, label, error.userMessage())
                    }
                }
                batchSummary = StudioBatchSummary(succeeded, items.size, errors)
                val toastText = if (errors.isEmpty()) {
                    context.getString(R.string.fu_studio_batch_done, succeeded, items.size)
                } else {
                    context.getString(R.string.fu_studio_batch_partial, succeeded, items.size, errors.size)
                }
                Toast.makeText(context, toastText, Toast.LENGTH_LONG).show()
            } catch (cancelled: CancellationException) {
                if (succeeded > 0 || errors.isNotEmpty()) batchSummary = StudioBatchSummary(succeeded, items.size, errors)
                Toast.makeText(context, R.string.fu_studio_cancelled, Toast.LENGTH_SHORT).show()
                throw cancelled
            } finally {
                progress = null
                activeJob = null
            }
        }
    }

    fun drawBatchSlots(slots: List<CharacterAssetSlot>) =
        launchBatchDraw(slots, { context.getString(it.labelRes) }) { slot, ref -> drawSlotWithReference(slot, ref) }

    fun drawBatchStickers(presets: List<CharacterStickerPreset>) =
        launchBatchDraw(presets, { it.localizedLabel(english) }) { preset, ref -> drawStickerWithReference(preset, ref) }

    fun clearSlot(slot: CharacterAssetSlot) {
        scope.launch {
            val message = if (kitStore.clearSlot(slot)) {
                context.getString(R.string.fu_studio_slot_cleared, context.getString(slot.labelRes))
            } else {
                context.getString(R.string.character_switch_failed)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // ── 1. 工坊准备 ───────────────────────────────────────────
        SettingsSectionLabel(stringResource(R.string.fu_studio_setup_section), help = stringResource(R.string.fu_studio_intro))
        SettingsCard {
            ReferencePhotoSection(
                kitStore = kitStore,
                hasReference = kitState.hasReference,
                referenceVersion = kitState.referenceVersion,
                enabled = kitState.initialized && !isBusy,
                onPick = { launchPicker(StudioUploadTarget.Reference) },
                onClear = {
                    scope.launch {
                        kitStore.clearReference()
                        Toast.makeText(context, R.string.fu_studio_ref_cleared, Toast.LENGTH_SHORT).show()
                    }
                },
            )
            if (kitState.hasReference || kitState.overrideVersion > 0L) {
                RowDivider()
                CharacterSwitchControls(
                    active = kitState.overrideVersion > 0L,
                    canApply = kitState.hasReference,
                    enabled = kitState.initialized && !isBusy,
                    onSwitch = { apply ->
                        scope.launch {
                            savingAppearance = true
                            val ok = try { if (apply) kitStore.applyReferenceAsOverride() else kitStore.clearOverride() } finally { savingAppearance = false }
                            val msg = when {
                                !ok -> R.string.character_switch_failed
                                apply -> R.string.character_switch_applied
                                else -> R.string.character_switch_restored
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
            RowDivider()
            SettingsNavRow(
                icon = AppIcons.Key,
                label = stringResource(R.string.fu_studio_model_section),
                value = if (mediaConfig.hasImageApiKey) mediaConfig.imageModel.ifBlank { "—" } else stringResource(R.string.fu_studio_model_key_missing),
                onClick = onOpenImageModelSettings,
            )
            RowDivider()
            StyleGuideRow(
                effectivePrompt = effectiveStylePrompt,
                isCustom = kitState.customStylePrompt.isNotBlank(),
                onCopy = { copyToClipboard(effectiveStylePrompt, R.string.fu_studio_style_copied) },
                onEdit = { styleEditorOpen = true },
                onReset = {
                    scope.launch {
                        kitStore.resetStylePrompt()
                        Toast.makeText(context, R.string.fu_studio_style_reset_done, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }

        // ── 2. 四大种类工坊区 ─────────────────────────────────────
        SettingsSectionLabel(stringResource(R.string.fu_studio_workshop_section))
        CategorySegmentedSelector(selected = selectedCategory, onSelect = { selectedCategoryName = it.name })
        Spacer(Modifier.height(10.dp))

        progress?.let { active ->
            GenerationProgressBanner(progress = active, onCancel = { activeJob?.cancel() })
            Spacer(Modifier.height(10.dp))
        }
        batchSummary?.let { summary ->
            BatchSummaryBanner(summary = summary, onDismiss = { batchSummary = null })
            Spacer(Modifier.height(10.dp))
        }

        val sampleCategoryPrompt = remember(selectedCategory, kitState.customStylePrompt, kitState.hasReference, english) {
            CharacterKitPrompts.buildCategorySamplePrompt(selectedCategory, kitState.customStylePrompt, kitState.hasReference, english)
        }
        CategoryActionBar(
            category = selectedCategory,
            kitState = kitState,
            stickerCount = customStickers.size,
            canDraw = canDraw,
            busy = isBusy,
            onCopyCategoryPrompt = { copyToClipboard(sampleCategoryPrompt, R.string.fu_studio_prompt_copied) },
            onBatchDraw = { if (ensureCanDraw()) batchDialogOpen = true },
            onPreviewSplash = onPreviewSplash,
        )
        Spacer(Modifier.height(10.dp))

        SettingsCard {
            if (selectedCategory == CharacterAssetCategory.STICKER) {
                val matchedByPreset = remember(customStickers) {
                    CharacterKitPrompts.StickerPresets.associate { preset ->
                        preset.id to customStickers.lastOrNull { rec ->
                            rec.label.equals(preset.labelZh, ignoreCase = true) || rec.label.equals(preset.labelEn, ignoreCase = true)
                        }
                    }
                }
                CharacterKitPrompts.StickerPresets.forEachIndexed { index, preset ->
                    if (index > 0) RowDivider(inset = 74.dp)
                    StickerPresetRow(
                        preset = preset,
                        stickerDir = container.customStickerStore.dir,
                        matchedRecord = matchedByPreset[preset.id],
                        canDraw = canDraw,
                        busy = isBusy,
                        onAiDraw = {
                            if (ensureCanDraw()) singleDraw = preset.localizedLabel(english) to { drawSingleSticker(preset) }
                        },
                        onUpload = { launchPicker(StudioUploadTarget.Sticker(preset)) },
                        onCopyPrompt = {
                            val prompt = CharacterKitPrompts.buildStickerPrompt(preset, kitState.customStylePrompt, kitState.hasReference, english)
                            copyToClipboard(prompt, R.string.fu_studio_prompt_copied)
                        },
                    )
                }
            } else {
                val slots = when (selectedCategory) {
                    CharacterAssetCategory.AVATAR -> CharacterAssetSlot.AvatarSlots
                    CharacterAssetCategory.SPLASH -> CharacterAssetSlot.SplashSlots
                    CharacterAssetCategory.DRAWER -> CharacterAssetSlot.DrawerSlots
                    CharacterAssetCategory.STICKER -> emptyList()
                }
                slots.forEachIndexed { index, slot ->
                    if (index > 0) RowDivider(inset = 74.dp)
                    AssetSlotRow(
                        kitStore = kitStore,
                        slot = slot,
                        slotVersion = kitState.slotVersion(slot),
                        hasCustom = kitState.hasSlot(slot),
                        canDraw = canDraw,
                        busy = isBusy,
                        onAiDraw = {
                            if (ensureCanDraw()) singleDraw = context.getString(slot.labelRes) to { drawSingleSlot(slot) }
                        },
                        onUpload = { launchPicker(StudioUploadTarget.Slot(slot)) },
                        onClear = { clearSlot(slot) },
                        onCopyPrompt = {
                            val prompt = CharacterKitPrompts.buildSlotPrompt(slot, kitState.customStylePrompt, kitState.hasReference, english)
                            copyToClipboard(prompt, R.string.fu_studio_prompt_copied)
                        },
                    )
                }
            }
        }

        // ── 3. 重置全部自定义角色素材 ─────────────────────────────
        SettingsSectionLabel(stringResource(R.string.settings_group_reset))
        val canReset = !isBusy && (kitState.totalCustomAssets > 0 || kitState.customStylePrompt.isNotBlank())
        SettingsCard {
            SettingsActionRow(
                icon = AppIcons.Trash,
                label = stringResource(R.string.fu_studio_reset_all),
                hint = stringResource(R.string.fu_studio_reset_all_hint),
                destructive = true,
                enabled = canReset,
                collapseLongHint = true,
                onClick = { resetDialogOpen = true },
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    singleDraw?.let { (label, draw) ->
        AppConfirmDialog(
            title = stringResource(R.string.character_single_title, label),
            message = stringResource(if (selectedCategory == CharacterAssetCategory.STICKER) R.string.character_single_sticker else R.string.character_single_slot),
            confirmText = stringResource(R.string.character_batch_confirm),
            onDismiss = { singleDraw = null },
            onConfirm = { singleDraw = null; draw() },
        )
    }

    if (batchDialogOpen) {
        val slots = CharacterAssetSlot.entries.filter { it.category == selectedCategory }
        val stickers = selectedCategory == CharacterAssetCategory.STICKER
        val count = if (stickers) CharacterKitPrompts.StickerPresets.size else slots.size
        AppConfirmDialog(
            title = stringResource(R.string.character_batch_title, stringResource(selectedCategory.labelRes), count),
            message = stringResource(if (stickers) R.string.character_batch_stickers else R.string.character_batch_slots),
            confirmText = stringResource(R.string.character_batch_confirm),
            onDismiss = { batchDialogOpen = false },
            onConfirm = {
                batchDialogOpen = false
                if (stickers) drawBatchStickers(CharacterKitPrompts.StickerPresets) else drawBatchSlots(slots)
            },
        )
    }

    if (styleEditorOpen) {
        StylePromptEditorDialog(
            initial = kitState.customStylePrompt.ifBlank { effectiveStylePrompt },
            defaultPrompt = CharacterKitPrompts.defaultStylePrompt(english),
            onDismiss = { styleEditorOpen = false },
            onSave = { edited ->
                styleEditorOpen = false
                scope.launch {
                    val normalized = edited.trim()
                    val defaultText = CharacterKitPrompts.defaultStylePrompt(english).trim()
                    if (normalized.isBlank() || normalized == defaultText) {
                        kitStore.resetStylePrompt()
                        Toast.makeText(context, R.string.fu_studio_style_reset_done, Toast.LENGTH_SHORT).show()
                    } else {
                        kitStore.setCustomStylePrompt(normalized)
                        Toast.makeText(context, R.string.fu_studio_style_saved, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    if (resetDialogOpen) {
        AppConfirmDialog(
            title = stringResource(R.string.fu_studio_reset_confirm_title),
            message = stringResource(R.string.fu_studio_reset_confirm_body),
            confirmText = stringResource(R.string.fu_studio_reset_confirm_action),
            destructive = true,
            onDismiss = { resetDialogOpen = false },
            onConfirm = {
                resetDialogOpen = false
                scope.launch {
                    val ok = kitStore.resetAll()
                    if (ok) batchSummary = null
                    Toast.makeText(context, if (ok) R.string.fu_studio_reset_done else R.string.character_switch_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

@Composable
private fun GenerationProgressBanner(progress: StudioGenerationProgress, onCancel: () -> Unit) {
    val colors = LocalChatColors.current
    val statusText = if (progress.totalCount > 1) {
        stringResource(R.string.fu_studio_progress_batch, progress.currentIndex, progress.totalCount, progress.currentLabel)
    } else {
        stringResource(R.string.fu_studio_progress_single, progress.currentLabel)
    }
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth().background(colors.capsuleSelected).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.2.dp, color = MaterialTheme.colorScheme.primary)
            Text(statusText, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            CapsuleButton(stringResource(R.string.action_cancel), leadingIcon = AppIcons.Close, onClick = onCancel)
        }
    }
}

@Composable
private fun BatchSummaryBanner(summary: StudioBatchSummary, onDismiss: () -> Unit) {
    val colors = LocalChatColors.current
    val hasErrors = summary.errors.isNotEmpty()
    val header = if (!hasErrors) {
        stringResource(R.string.fu_studio_batch_done, summary.succeeded, summary.total)
    } else {
        stringResource(R.string.fu_studio_batch_partial, summary.succeeded, summary.total, summary.errors.size)
    }
    SettingsCard {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(header, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = if (hasErrors) colors.dangerText else MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                IconCircleButton(AppIcons.Close, stringResource(R.string.action_close), onClick = onDismiss, size = 30.dp, iconSize = 16.dp)
            }
            summary.errors.take(4).forEach { err ->
                Text(text = "• $err", style = MaterialTheme.typography.labelSmall, color = colors.dangerText)
            }
        }
    }
}
