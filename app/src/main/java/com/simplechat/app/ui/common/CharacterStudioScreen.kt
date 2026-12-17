package com.simplechat.app.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.ui.chat.CustomStickerRecord
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.UUID

private sealed interface StudioUploadTarget {
    data object Reference : StudioUploadTarget
    data class Slot(val slot: CharacterAssetSlot) : StudioUploadTarget
    data class Sticker(val preset: CharacterStickerPreset) : StudioUploadTarget
}

@Immutable
private data class StudioGenerationProgress(
    val currentLabel: String,
    val currentIndex: Int = 1,
    val totalCount: Int = 1,
)

@Immutable
private data class StudioBatchSummary(
    val succeeded: Int,
    val total: Int,
    val errors: List<String>,
)

/**
 * Fu chat 公开版「角色形象与画风工坊」。
 *
 * 由 `SettingsScreen` 外层统一提供滚动容器与顶栏；本页按 V3 蜡笔手账卡片语言组织为五大区块：
 * 1. 人物参考图卡片（本地选图 / 预览 / 清除）
 * 2. 我的生图模型卡片（展示 `MediaConfigStore` 状态，一键跳至服务配置页，零内置密钥）
 * 3. 画风总纲提示词卡片（精准蜡笔手账画风描述，支持一键复制 / 编辑自定义 / 恢复默认）
 * 4. 四大种类工坊区（主头像日夜 / 开屏 6 表情 / 侧边栏 6 形象 / 聊天 8 贴纸，单槽绘制上传 + 整组批量绘制 + 开屏预览）
 * 5. 底部安全重置确认
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val mediaConfigFlow = remember(container) {
        container.mediaConfigStore.flow.catch { emit(MediaConfig()) }
    }
    val mediaConfig by mediaConfigFlow.collectAsState(initial = MediaConfig())

    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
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

    var pendingUploadTarget by remember { mutableStateOf<StudioUploadTarget?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<StudioGenerationProgress?>(null) }
    var batchSummary by remember { mutableStateOf<StudioBatchSummary?>(null) }
    var styleEditorOpen by remember { mutableStateOf(false) }
    var resetDialogOpen by remember { mutableStateOf(false) }
    var batchDialogOpen by remember { mutableStateOf(false) }
    var savingAppearance by remember { mutableStateOf(false) }

    val isBusy = progress != null || savingAppearance
    val effectiveStylePrompt = remember(kitState.customStylePrompt, english) {
        CharacterKitPrompts.effectiveStylePrompt(kitState.customStylePrompt, english)
    }

    fun copyToClipboard(text: String, toastRes: Int) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Fu chat prompt", text))
        Toast.makeText(context, toastRes, Toast.LENGTH_SHORT).show()
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = pendingUploadTarget
        pendingUploadTarget = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (target) {
                StudioUploadTarget.Reference -> {
                    savingAppearance = true
                    val ok = try { kitStore.saveReference(uri) } finally { savingAppearance = false }
                    Toast.makeText(
                        context,
                        if (ok) R.string.fu_studio_ref_saved else R.string.fu_studio_ref_failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                is StudioUploadTarget.Slot -> {
                    val ok = kitStore.saveSlotFromUri(target.slot, uri)
                    val label = context.getString(target.slot.labelRes)
                    if (ok) {
                        Toast.makeText(context, context.getString(R.string.fu_studio_slot_applied, label), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, R.string.fu_studio_ref_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                is StudioUploadTarget.Sticker -> {
                    val bitmap = kitStore.decodeUriBitmap(uri, maxEdge = 1024)
                    if (bitmap == null) {
                        Toast.makeText(context, R.string.fu_studio_ref_failed, Toast.LENGTH_SHORT).show()
                    } else {
                        val label = target.preset.localizedLabel(english)
                        val result = container.customStickerStore.addBitmapSticker(
                            bitmap = bitmap,
                            label = label,
                            sceneHint = target.preset.sceneHint,
                        )
                        result.onSuccess {
                            Toast.makeText(
                                context,
                                context.getString(R.string.fu_studio_sticker_added, label),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }.onFailure { err ->
                            Toast.makeText(
                                context,
                                context.getString(R.string.fu_studio_draw_failed, label, err.userMessage()),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            }
        }
    }

    fun launchPicker(target: StudioUploadTarget) {
        pendingUploadTarget = target
        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    suspend fun generateBitmapWithUserModel(prompt: String, reference: com.simplechat.app.data.Attachment?): android.graphics.Bitmap {
        val options = ImageOptions(size = "2K", watermark = false)
        val references = listOfNotNull(reference)
        val generated = container.mediaApi.generateImage(
            config = mediaConfig,
            prompt = prompt,
            references = references,
            options = options,
        )
        runCatching {
            val cost = ImageOptions.estimatedCostFen(
                referenceCount = references.size,
                options = options,
                model = ImageOptions.pricingModel(mediaConfig),
                output = generated,
            )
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
        return withContext(Dispatchers.Default) {
            kitStore.decodeAttachmentBitmap(generated)
        } ?: error(context.getString(R.string.media_err_image_format))
    }

    fun ensureImageKeyReady(): Boolean {
        if (mediaConfig.hasImageApiKey) return true
        Toast.makeText(context, R.string.fu_studio_need_model_key, Toast.LENGTH_LONG).show()
        return false
    }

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

    fun drawSingleSlot(slot: CharacterAssetSlot) {
        if (isBusy || !ensureImageKeyReady()) return
        val label = context.getString(slot.labelRes)
        batchSummary = null
        activeJob = scope.launch {
            progress = StudioGenerationProgress(currentLabel = label, currentIndex = 1, totalCount = 1)
            try {
                val reference = kitStore.loadReferenceAttachment()
                val prompt = CharacterKitPrompts.buildSlotPrompt(
                    slot = slot,
                    customStylePrompt = kitState.customStylePrompt,
                    hasReference = reference != null,
                    english = english,
                )
                val bitmap = generateBitmapWithUserModel(prompt, reference)
                try {
                    val saved = kitStore.saveSlotBitmap(slot, bitmap)
                    check(saved) { context.getString(R.string.error_write_failed) }
                } finally {
                    bitmap.recycle()
                }
                Toast.makeText(context, context.getString(R.string.fu_studio_slot_applied, label), Toast.LENGTH_SHORT).show()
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

    fun drawSingleSticker(preset: CharacterStickerPreset) {
        if (isBusy || !ensureImageKeyReady()) return
        val label = preset.localizedLabel(english)
        batchSummary = null
        activeJob = scope.launch {
            progress = StudioGenerationProgress(currentLabel = label, currentIndex = 1, totalCount = 1)
            try {
                val reference = kitStore.loadReferenceAttachment()
                val prompt = CharacterKitPrompts.buildStickerPrompt(
                    preset = preset,
                    customStylePrompt = kitState.customStylePrompt,
                    hasReference = reference != null,
                    english = english,
                )
                val bitmap = generateBitmapWithUserModel(prompt, reference)
                val result = container.customStickerStore.addBitmapSticker(
                    bitmap = bitmap,
                    label = label,
                    sceneHint = preset.sceneHint,
                )
                result.getOrThrow()
                Toast.makeText(context, context.getString(R.string.fu_studio_sticker_added, label), Toast.LENGTH_SHORT).show()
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

    fun drawBatchSlots(slots: List<CharacterAssetSlot>) {
        if (isBusy || slots.isEmpty() || !ensureImageKeyReady()) return
        batchSummary = null
        activeJob = scope.launch {
            var succeeded = 0
            val errors = mutableListOf<String>()
            try {
                val reference = kitStore.loadReferenceAttachment()
                slots.forEachIndexed { idx, slot ->
                    val label = context.getString(slot.labelRes)
                    progress = StudioGenerationProgress(
                        currentLabel = label,
                        currentIndex = idx + 1,
                        totalCount = slots.size,
                    )
                    try {
                        val prompt = CharacterKitPrompts.buildSlotPrompt(
                            slot = slot,
                            customStylePrompt = kitState.customStylePrompt,
                            hasReference = reference != null,
                            english = english,
                        )
                        val bitmap = generateBitmapWithUserModel(prompt, reference)
                        try {
                            val saved = kitStore.saveSlotBitmap(slot, bitmap)
                            check(saved) { context.getString(R.string.error_write_failed) }
                        } finally {
                            bitmap.recycle()
                        }
                        succeeded++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        errors += context.getString(R.string.fu_studio_draw_failed, label, error.userMessage())
                    }
                }
                batchSummary = StudioBatchSummary(succeeded = succeeded, total = slots.size, errors = errors)
                val toastText = if (errors.isEmpty()) {
                    context.getString(R.string.fu_studio_batch_done, succeeded, slots.size)
                } else {
                    context.getString(R.string.fu_studio_batch_partial, succeeded, slots.size, errors.size)
                }
                Toast.makeText(context, toastText, Toast.LENGTH_LONG).show()
            } catch (cancelled: CancellationException) {
                if (succeeded > 0 || errors.isNotEmpty()) {
                    batchSummary = StudioBatchSummary(succeeded = succeeded, total = slots.size, errors = errors)
                }
                Toast.makeText(context, R.string.fu_studio_cancelled, Toast.LENGTH_SHORT).show()
                throw cancelled
            } finally {
                progress = null
                activeJob = null
            }
        }
    }

    fun drawBatchStickers(presets: List<CharacterStickerPreset>) {
        if (isBusy || presets.isEmpty() || !ensureImageKeyReady()) return
        batchSummary = null
        activeJob = scope.launch {
            var succeeded = 0
            val errors = mutableListOf<String>()
            try {
                val reference = kitStore.loadReferenceAttachment()
                presets.forEachIndexed { idx, preset ->
                    val label = preset.localizedLabel(english)
                    progress = StudioGenerationProgress(
                        currentLabel = label,
                        currentIndex = idx + 1,
                        totalCount = presets.size,
                    )
                    try {
                        val prompt = CharacterKitPrompts.buildStickerPrompt(
                            preset = preset,
                            customStylePrompt = kitState.customStylePrompt,
                            hasReference = reference != null,
                            english = english,
                        )
                        val bitmap = generateBitmapWithUserModel(prompt, reference)
                        container.customStickerStore.addBitmapSticker(
                            bitmap = bitmap,
                            label = label,
                            sceneHint = preset.sceneHint,
                        ).getOrThrow()
                        succeeded++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        errors += context.getString(R.string.fu_studio_draw_failed, label, error.userMessage())
                    }
                }
                batchSummary = StudioBatchSummary(succeeded = succeeded, total = presets.size, errors = errors)
                val toastText = if (errors.isEmpty()) {
                    context.getString(R.string.fu_studio_batch_done, succeeded, presets.size)
                } else {
                    context.getString(R.string.fu_studio_batch_partial, succeeded, presets.size, errors.size)
                }
                Toast.makeText(context, toastText, Toast.LENGTH_LONG).show()
            } catch (cancelled: CancellationException) {
                if (succeeded > 0 || errors.isNotEmpty()) {
                    batchSummary = StudioBatchSummary(succeeded = succeeded, total = presets.size, errors = errors)
                }
                Toast.makeText(context, R.string.fu_studio_cancelled, Toast.LENGTH_SHORT).show()
                throw cancelled
            } finally {
                progress = null
                activeJob = null
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // 顶部引导简介
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.fu_studio_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // ── 1. 人物参考图卡片 ─────────────────────────────────────
        SettingsSectionLabel(stringResource(R.string.fu_studio_ref_section))
        ReferencePhotoCard(
            kitStore = kitStore,
            overrideActive = kitState.overrideVersion > 0L,
            hasReference = kitState.hasReference,
            referenceVersion = kitState.referenceVersion,
            enabled = kitState.initialized && !isBusy,
            onSwitch = { apply ->
                scope.launch {
                    savingAppearance = true
                    val success = try {
                        if (apply) kitStore.applyReferenceAsOverride() else kitStore.clearOverride()
                    } finally {
                        savingAppearance = false
                    }
                    val message = when {
                        !success -> R.string.character_switch_failed
                        apply -> R.string.character_switch_applied
                        else -> R.string.character_switch_restored
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            },
            onPick = { launchPicker(StudioUploadTarget.Reference) },
            onClear = {
                scope.launch {
                    kitStore.clearReference()
                    Toast.makeText(context, R.string.fu_studio_ref_cleared, Toast.LENGTH_SHORT).show()
                }
            },
        )

        // ── 2. 我的生图模型卡片 ───────────────────────────────────
        SettingsSectionLabel(stringResource(R.string.fu_studio_model_section))
        ImageModelStatusCard(
            config = mediaConfig,
            onOpenImageModelSettings = onOpenImageModelSettings,
        )
        SettingsFootnote(stringResource(R.string.fu_studio_model_footnote))

        // ── 3. 画风总纲提示词卡片 ─────────────────────────────────
        SettingsSectionLabel(stringResource(R.string.fu_studio_style_section))
        StyleGuideCard(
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

        // ── 4. 四大种类工坊区 ─────────────────────────────────────
        SettingsSectionLabel(stringResource(R.string.fu_studio_workshop_section))

        // 4 分类切换胶囊行（带已定制进度）
        CategorySelectorBar(
            selected = selectedCategory,
            kitState = kitState,
            stickerCount = customStickers.size,
            onSelect = { selectedCategoryName = it.name },
        )

        Spacer(Modifier.height(12.dp))

        // 活跃绘制进度条与取消按钮
        progress?.let { active ->
            GenerationProgressBanner(
                progress = active,
                onCancel = { activeJob?.cancel() },
            )
            Spacer(Modifier.height(12.dp))
        }

        // 批量 / 单张结果摘要与错误明细
        batchSummary?.let { summary ->
            BatchSummaryBanner(
                summary = summary,
                onDismiss = { batchSummary = null },
            )
            Spacer(Modifier.height(12.dp))
        }

        // 当前分类的画风说明、提示词预览、整组批量绘制与开屏预览入口
        val sampleCategoryPrompt = remember(selectedCategory, kitState.customStylePrompt, kitState.hasReference, english) {
            CharacterKitPrompts.buildCategorySamplePrompt(
                category = selectedCategory,
                customStylePrompt = kitState.customStylePrompt,
                hasReference = kitState.hasReference,
                english = english,
            )
        }
        CategoryOverviewCard(
            category = selectedCategory,
            samplePrompt = sampleCategoryPrompt,
            busy = isBusy,
            stickerCount = customStickers.size,
            onCopyCategoryPrompt = { copyToClipboard(sampleCategoryPrompt, R.string.fu_studio_prompt_copied) },
            onBatchDraw = {
                if (ensureImageKeyReady()) batchDialogOpen = true
            },
            onPreviewSplash = onPreviewSplash,
        )

        Spacer(Modifier.height(12.dp))

        // 各槽位卡片列表
        when (selectedCategory) {
            CharacterAssetCategory.AVATAR -> {
                CharacterAssetSlot.AvatarSlots.forEach { slot ->
                    AssetSlotCard(
                        kitStore = kitStore,
                        slot = slot,
                        slotVersion = kitState.slotVersion(slot),
                        hasCustom = kitState.hasSlot(slot),
                        english = english,
                        busy = isBusy,
                        onAiDraw = { drawSingleSlot(slot) },
                        onUpload = { launchPicker(StudioUploadTarget.Slot(slot)) },
                        onClear = { clearSlot(slot) },
                        onCopyPrompt = {
                            val prompt = CharacterKitPrompts.buildSlotPrompt(
                                slot = slot,
                                customStylePrompt = kitState.customStylePrompt,
                                hasReference = kitState.hasReference,
                                english = english,
                            )
                            copyToClipboard(prompt, R.string.fu_studio_prompt_copied)
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
            CharacterAssetCategory.SPLASH -> {
                CharacterAssetSlot.SplashSlots.forEach { slot ->
                    AssetSlotCard(
                        kitStore = kitStore,
                        slot = slot,
                        slotVersion = kitState.slotVersion(slot),
                        hasCustom = kitState.hasSlot(slot),
                        english = english,
                        busy = isBusy,
                        onAiDraw = { drawSingleSlot(slot) },
                        onUpload = { launchPicker(StudioUploadTarget.Slot(slot)) },
                        onClear = { clearSlot(slot) },
                        onCopyPrompt = {
                            val prompt = CharacterKitPrompts.buildSlotPrompt(
                                slot = slot,
                                customStylePrompt = kitState.customStylePrompt,
                                hasReference = kitState.hasReference,
                                english = english,
                            )
                            copyToClipboard(prompt, R.string.fu_studio_prompt_copied)
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
            CharacterAssetCategory.DRAWER -> {
                CharacterAssetSlot.DrawerSlots.forEach { slot ->
                    AssetSlotCard(
                        kitStore = kitStore,
                        slot = slot,
                        slotVersion = kitState.slotVersion(slot),
                        hasCustom = kitState.hasSlot(slot),
                        english = english,
                        busy = isBusy,
                        onAiDraw = { drawSingleSlot(slot) },
                        onUpload = { launchPicker(StudioUploadTarget.Slot(slot)) },
                        onClear = { clearSlot(slot) },
                        onCopyPrompt = {
                            val prompt = CharacterKitPrompts.buildSlotPrompt(
                                slot = slot,
                                customStylePrompt = kitState.customStylePrompt,
                                hasReference = kitState.hasReference,
                                english = english,
                            )
                            copyToClipboard(prompt, R.string.fu_studio_prompt_copied)
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
            CharacterAssetCategory.STICKER -> {
                val matchedByPreset = remember(customStickers) {
                    CharacterKitPrompts.StickerPresets.associate { preset ->
                        preset.id to customStickers.lastOrNull { rec ->
                            rec.label.equals(preset.labelZh, ignoreCase = true) ||
                                rec.label.equals(preset.labelEn, ignoreCase = true)
                        }
                    }
                }
                CharacterKitPrompts.StickerPresets.forEach { preset ->
                    StickerPresetCard(
                        preset = preset,
                        stickerDir = container.customStickerStore.dir,
                        matchedRecord = matchedByPreset[preset.id],
                        english = english,
                        busy = isBusy,
                        onAiDraw = { drawSingleSticker(preset) },
                        onUpload = { launchPicker(StudioUploadTarget.Sticker(preset)) },
                        onCopyPrompt = {
                            val prompt = CharacterKitPrompts.buildStickerPrompt(
                                preset = preset,
                                customStylePrompt = kitState.customStylePrompt,
                                hasReference = kitState.hasReference,
                                english = english,
                            )
                            copyToClipboard(prompt, R.string.fu_studio_prompt_copied)
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        // ── 5. 重置全部自定义角色素材 ─────────────────────────────
        SettingsSectionLabel(stringResource(R.string.settings_group_reset))
        val canReset = !isBusy && (kitState.totalCustomAssets > 0 || kitState.customStylePrompt.isNotBlank())
        SettingsCard {
            SettingsActionRow(
                icon = AppIcons.Trash,
                label = stringResource(R.string.fu_studio_reset_all),
                hint = stringResource(R.string.fu_studio_reset_all_hint),
                destructive = true,
                enabled = canReset,
                collapseLongHint = false,
                onClick = { resetDialogOpen = true },
            )
        }
        Spacer(Modifier.height(8.dp))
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

    // 编辑自定义画风总纲提示词弹窗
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

    // 重置全部自定义角色素材确认弹窗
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReferencePhotoCard(
    kitStore: CharacterKitStore,
    overrideActive: Boolean,
    onSwitch: (Boolean) -> Unit,
    hasReference: Boolean,
    referenceVersion: Long,
    enabled: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = LocalChatColors.current
    val previewSize = 96.dp
    val previewPx = with(LocalDensity.current) { previewSize.roundToPx().coerceAtLeast(128) }
    val refBitmap by key(referenceVersion) {
        produceState<ImageBitmap?>(initialValue = null, key1 = previewPx) {
            value = if (hasReference) kitStore.loadReferenceBitmap(previewPx) else null
        }
    }

    SettingsCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(previewSize)
                    .then(
                        if (refBitmap != null) {
                            Modifier
                                .clip(SketchShapes.CardNeat)
                                .background(colors.fieldBackground, SketchShapes.CardNeat)
                                .crayonBorder(SketchShapes.CardNeat, width = 1.6.dp, seed = 31)
                        } else {
                            Modifier
                                .clip(SketchShapes.CardNeat)
                                .background(colors.fieldBackground, SketchShapes.CardNeat)
                                .dashedBorder(SketchShapes.CardNeat, colors.outline, width = 1.6.dp)
                        },
                    )
                    .clickable(enabled = enabled, role = Role.Button, onClick = onPick),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = refBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = stringResource(R.string.fu_studio_ref_title),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.Image,
                        contentDescription = null,
                        tint = colors.processText,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.fu_studio_ref_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (hasReference) {
                        stringResource(R.string.fu_studio_ref_hint)
                    } else {
                        stringResource(R.string.fu_studio_ref_empty)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CapsuleButton(
                        text = stringResource(if (hasReference) R.string.fu_studio_ref_change else R.string.fu_studio_ref_pick),
                        leadingIcon = AppIcons.Upload,
                        selected = !hasReference,
                        enabled = enabled,
                        onClick = onPick,
                    )
                    if (hasReference) {
                        CapsuleButton(
                            text = stringResource(R.string.fu_studio_ref_clear),
                            leadingIcon = AppIcons.Trash,
                            enabled = enabled,
                            onClick = onClear,
                        )
                    }
                }
            }
        }
        if (hasReference || overrideActive) {
            RowDivider()
            CharacterSwitchControls(
                active = overrideActive,
                canApply = refBitmap != null && hasReference,
                enabled = enabled,
                onSwitch = onSwitch,
            )
        }
    }
}

@Composable
private fun ImageModelStatusCard(
    config: MediaConfig,
    onOpenImageModelSettings: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val ready = config.hasImageApiKey
    val statusBg = if (ready) {
        (if (dark) CrayonMossDark else CrayonMossLight).copy(alpha = 0.18f)
    } else {
        colors.warning.copy(alpha = 0.16f)
    }
    val statusFg = if (ready) {
        if (dark) CrayonMossDark else CrayonMossLight
    } else {
        colors.warningText
    }
    val endpointSummary = remember(config.imageBaseUrl) {
        val raw = config.imageBaseUrl.trim()
        runCatching { URI(raw).host?.takeIf(String::isNotBlank) }.getOrNull() ?: raw.ifBlank { "—" }
    }

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Key,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = config.imageModel.ifBlank { "—" },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${stringResource(R.string.fu_studio_model_endpoint)}: $endpointSummary",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .background(statusBg, SketchShapes.Chip)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (ready) R.string.fu_studio_model_key_ready else R.string.fu_studio_model_key_missing,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = statusFg,
                        maxLines = 1,
                    )
                }
            }

            RowDivider(inset = 0.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                CapsuleButton(
                    text = stringResource(
                        if (ready) R.string.fu_studio_model_manage else R.string.fu_studio_model_configure,
                    ),
                    leadingIcon = AppIcons.Sliders,
                    selected = !ready,
                    onClick = onOpenImageModelSettings,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleGuideCard(
    effectivePrompt: String,
    isCustom: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onReset: () -> Unit,
) {
    val colors = LocalChatColors.current

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = stringResource(R.string.fu_studio_style_section),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .background(
                            if (isCustom) colors.capsuleSelected else colors.fieldBackground,
                            SketchShapes.Chip,
                        )
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (isCustom) R.string.fu_studio_style_badge_custom else R.string.fu_studio_style_badge_default,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCustom) MaterialTheme.colorScheme.primary else colors.processText,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.1.dp, seed = 19)
                    .padding(12.dp),
            ) {
                Text(
                    text = effectivePrompt,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_style_copy),
                    leadingIcon = AppIcons.Copy,
                    onClick = onCopy,
                )
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_style_edit),
                    leadingIcon = AppIcons.Edit,
                    onClick = onEdit,
                )
                if (isCustom) {
                    CapsuleButton(
                        text = stringResource(R.string.fu_studio_style_reset),
                        leadingIcon = AppIcons.Refresh,
                        onClick = onReset,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategorySelectorBar(
    selected: CharacterAssetCategory,
    kitState: CharacterKitState,
    stickerCount: Int,
    onSelect: (CharacterAssetCategory) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CharacterAssetCategory.entries.forEach { category ->
            val badge = when (category) {
                CharacterAssetCategory.AVATAR -> "${kitState.avatarCount}/${CharacterAssetSlot.AvatarSlots.size}"
                CharacterAssetCategory.SPLASH -> "${kitState.splashCount}/${CharacterAssetSlot.SplashSlots.size}"
                CharacterAssetCategory.DRAWER -> "${kitState.drawerCount}/${CharacterAssetSlot.DrawerSlots.size}"
                CharacterAssetCategory.STICKER -> stickerCount.toString()
            }
            val icon = when (category) {
                CharacterAssetCategory.AVATAR -> AppIcons.Users
                CharacterAssetCategory.SPLASH -> AppIcons.Sparkles
                CharacterAssetCategory.DRAWER -> AppIcons.JournalBook
                CharacterAssetCategory.STICKER -> AppIcons.Sticker
            }
            CapsuleButton(
                text = "${stringResource(category.labelRes)} · $badge",
                leadingIcon = icon,
                selected = category == selected,
                onClick = { onSelect(category) },
            )
        }
    }
}

@Composable
private fun GenerationProgressBanner(
    progress: StudioGenerationProgress,
    onCancel: () -> Unit,
) {
    val colors = LocalChatColors.current
    val statusText = if (progress.totalCount > 1) {
        stringResource(
            R.string.fu_studio_progress_batch,
            progress.currentIndex,
            progress.totalCount,
            progress.currentLabel,
        )
    } else {
        stringResource(R.string.fu_studio_progress_single, progress.currentLabel)
    }

    SettingsCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.capsuleSelected)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            CapsuleButton(
                text = stringResource(R.string.action_cancel),
                leadingIcon = AppIcons.Close,
                onClick = onCancel,
            )
        }
    }
}

@Composable
private fun BatchSummaryBanner(
    summary: StudioBatchSummary,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val hasErrors = summary.errors.isNotEmpty()
    val header = if (!hasErrors) {
        stringResource(R.string.fu_studio_batch_done, summary.succeeded, summary.total)
    } else {
        stringResource(R.string.fu_studio_batch_partial, summary.succeeded, summary.total, summary.errors.size)
    }

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = header,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (hasErrors) colors.dangerText else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    size = 30.dp,
                    iconSize = 16.dp,
                )
            }
            summary.errors.take(4).forEach { err ->
                Text(
                    text = "• $err",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.dangerText,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryOverviewCard(
    category: CharacterAssetCategory,
    samplePrompt: String,
    busy: Boolean,
    stickerCount: Int,
    onCopyCategoryPrompt: () -> Unit,
    onBatchDraw: () -> Unit,
    onPreviewSplash: () -> Unit,
) {
    val colors = LocalChatColors.current
    var promptExpanded by rememberSaveable(category.name) { mutableStateOf(false) }

    val batchLabelRes = when (category) {
        CharacterAssetCategory.AVATAR -> R.string.fu_studio_batch_avatar
        CharacterAssetCategory.SPLASH -> R.string.fu_studio_batch_splash
        CharacterAssetCategory.DRAWER -> R.string.fu_studio_batch_drawer
        CharacterAssetCategory.STICKER -> R.string.fu_studio_batch_sticker
    }

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(category.labelRes),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(category.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (category == CharacterAssetCategory.STICKER) {
                Text(
                    text = stringResource(R.string.fu_studio_sticker_count_tip, stickerCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // 本类提示词预览区（支持展开/收起 + 复制）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.dp, seed = 23)
                    .clickable(role = Role.Button) { promptExpanded = !promptExpanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.fu_studio_prompt_preview_label),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.processText,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (promptExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                        contentDescription = null,
                        tint = colors.processText,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = samplePrompt,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (promptExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            PrimaryPillButton(
                text = stringResource(batchLabelRes),
                enabled = !busy,
                onClick = onBatchDraw,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_copy_category_prompt),
                    leadingIcon = AppIcons.Copy,
                    onClick = onCopyCategoryPrompt,
                )
                if (category == CharacterAssetCategory.SPLASH) {
                    CapsuleButton(
                        text = stringResource(R.string.fu_studio_preview_splash),
                        leadingIcon = AppIcons.Play,
                        selected = true,
                        onClick = onPreviewSplash,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssetSlotCard(
    kitStore: CharacterKitStore,
    slot: CharacterAssetSlot,
    slotVersion: Long,
    hasCustom: Boolean,
    english: Boolean,
    busy: Boolean,
    onAiDraw: () -> Unit,
    onUpload: () -> Unit,
    onClear: () -> Unit,
    onCopyPrompt: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val thumbSize: Dp = 64.dp
    val thumbPx = with(LocalDensity.current) { thumbSize.roundToPx().coerceAtLeast(96) }
    val previewBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = slot.id, key2 = slotVersion, key3 = thumbPx) {
        value = if (hasCustom) kitStore.loadSlotBitmap(slot, thumbPx) else null
    }
    val placeholderBg = if (dark) slot.badgeBgDark else slot.badgeBgLight
    val slotPromptShort = if (english) slot.promptEn else slot.promptZh

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 槽位缩略图（已配置则显示用户图，未配置则显示柔和手账占位圆章）
                Box(
                    modifier = Modifier
                        .size(thumbSize)
                        .hardShadow(CircleShape, offsetX = 2.dp, offsetY = 3.dp)
                        .background(placeholderBg, CircleShape)
                        .crayonBorder(CircleShape, width = 1.8.dp, seed = 17 + slot.ordinal * 5),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = stringResource(slot.labelRes),
                            contentScale = ContentScale.Crop,
                            colorFilter = if (dark) DarkAvatarFilterSoft else null,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                        )
                    } else {
                        Icon(
                            imageVector = slotPlaceholderIcon(slot),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(slot.labelRes),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        StatusChip(
                            text = stringResource(
                                if (hasCustom) R.string.fu_studio_status_applied else R.string.fu_studio_status_placeholder,
                            ),
                            active = hasCustom,
                        )
                    }
                    Text(
                        text = stringResource(slot.subtitleRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = slotPromptShort,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconCircleButton(
                    icon = AppIcons.Copy,
                    contentDescription = stringResource(R.string.fu_studio_copy_slot_prompt),
                    onClick = onCopyPrompt,
                    size = 34.dp,
                    iconSize = 17.dp,
                    background = colors.fieldBackground,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_ai_draw),
                    leadingIcon = AppIcons.Sparkles,
                    selected = true,
                    enabled = !busy,
                    onClick = onAiDraw,
                )
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_upload),
                    leadingIcon = AppIcons.Upload,
                    enabled = !busy,
                    onClick = onUpload,
                )
                if (hasCustom) {
                    CapsuleButton(
                        text = stringResource(R.string.fu_studio_clear_slot),
                        leadingIcon = AppIcons.Trash,
                        enabled = !busy,
                        onClick = onClear,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StickerPresetCard(
    preset: CharacterStickerPreset,
    stickerDir: File,
    matchedRecord: CustomStickerRecord?,
    english: Boolean,
    busy: Boolean,
    onAiDraw: () -> Unit,
    onUpload: () -> Unit,
    onCopyPrompt: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val thumbSize: Dp = 64.dp
    val thumbPx = with(LocalDensity.current) { thumbSize.roundToPx().coerceAtLeast(96) }
    val matchedFile = remember(stickerDir, matchedRecord?.file) {
        matchedRecord?.file?.let { File(stickerDir, it) }?.takeIf { it.isFile }
    }
    val previewBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = matchedRecord?.id,
        key2 = matchedRecord?.createdAt,
        key3 = thumbPx,
    ) {
        value = if (matchedFile != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(matchedFile.path, bounds)
                    val shortSide = minOf(bounds.outWidth, bounds.outHeight)
                    if (shortSide <= 0) return@runCatching null
                    var sample = 1
                    while (shortSide / (sample * 2) >= thumbPx) sample *= 2
                    BitmapFactory.decodeFile(matchedFile.path, BitmapFactory.Options().apply {
                        inSampleSize = sample
                    })?.asImageBitmap()
                }.getOrNull()
            }
        } else {
            null
        }
    }

    val tileBg = if (dark) preset.tintDark else preset.tintLight
    val promptShort = if (english) preset.promptEn else preset.promptZh
    val inLibrary = matchedRecord != null

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(thumbSize)
                        .hardShadow(SketchShapes.Small, offsetX = 2.dp, offsetY = 3.dp)
                        .background(tileBg, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, width = 1.6.dp, seed = 41 + preset.id.hashCode()),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = stringResource(preset.labelRes),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(3.dp),
                        )
                    } else {
                        Icon(
                            imageVector = AppIcons.Sticker,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(preset.labelRes),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        StatusChip(
                            text = stringResource(
                                if (inLibrary) R.string.fu_studio_status_in_library else R.string.fu_studio_status_not_added,
                            ),
                            active = inLibrary,
                        )
                    }
                    Text(
                        text = promptShort,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconCircleButton(
                    icon = AppIcons.Copy,
                    contentDescription = stringResource(R.string.fu_studio_copy_slot_prompt),
                    onClick = onCopyPrompt,
                    size = 34.dp,
                    iconSize = 17.dp,
                    background = colors.fieldBackground,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_ai_draw_sticker),
                    leadingIcon = AppIcons.Sparkles,
                    selected = true,
                    enabled = !busy,
                    onClick = onAiDraw,
                )
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_upload),
                    leadingIcon = AppIcons.Upload,
                    enabled = !busy,
                    onClick = onUpload,
                )
            }
        }
    }
}

@Composable
private fun StatusChip(text: String, active: Boolean) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val bg = if (active) {
        (if (dark) CrayonMossDark else CrayonMossLight).copy(alpha = 0.18f)
    } else {
        colors.fieldBackground
    }
    val fg = if (active) {
        if (dark) CrayonMossDark else CrayonMossLight
    } else {
        colors.processText
    }
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
            color = fg,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StylePromptEditorDialog(
    initial: String,
    defaultPrompt: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    var draft by remember { mutableStateOf(initial) }
    val titleText = stringResource(R.string.fu_studio_style_edit_title)

    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.fu_studio_style_edit_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.2.dp, seed = 13)
                    .padding(12.dp),
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.take(1600) },
                    minLines = 5,
                    maxLines = 10,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 20.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = titleText },
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    text = defaultPrompt,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.placeholder,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                JournalDialogAction(
                    text = stringResource(R.string.fu_studio_style_reset),
                    onClick = { draft = defaultPrompt },
                )
                JournalDialogAction(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                )
                JournalDialogAction(
                    text = stringResource(R.string.action_save),
                    primary = true,
                    onClick = { onSave(draft) },
                )
            }
        }
    }
}

private fun slotPlaceholderIcon(slot: CharacterAssetSlot): ImageVector = when (slot) {
    CharacterAssetSlot.AVATAR_DAY -> AppIcons.Sun
    CharacterAssetSlot.AVATAR_NIGHT -> AppIcons.Moon
    CharacterAssetSlot.SPLASH_BLISS -> AppIcons.Sparkles
    CharacterAssetSlot.SPLASH_POUT -> AppIcons.Moon
    CharacterAssetSlot.SPLASH_SHOCK -> AppIcons.Award
    CharacterAssetSlot.SPLASH_SHY -> AppIcons.Brush
    CharacterAssetSlot.SPLASH_SLEEPY -> AppIcons.CloudChat
    CharacterAssetSlot.SPLASH_WINK -> AppIcons.Wand
    CharacterAssetSlot.DRAWER_1 -> AppIcons.JournalBook
    CharacterAssetSlot.DRAWER_2 -> AppIcons.Brain
    CharacterAssetSlot.DRAWER_3 -> AppIcons.Sparkles
    CharacterAssetSlot.DRAWER_4 -> AppIcons.Sun
    CharacterAssetSlot.DRAWER_5 -> AppIcons.Moon
    CharacterAssetSlot.DRAWER_6 -> AppIcons.NotePen
}
