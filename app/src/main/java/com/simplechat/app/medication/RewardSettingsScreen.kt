package com.simplechat.app.medication

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.rememberReferenceImagePicker
import com.simplechat.app.media.rememberReferenceImagesPicker
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.ChoiceDialog
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.data.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 每日奖励图的设置：开关、角色（最多三张同一角色的图 + 描述）、几套画风（每天随机一套）、天气、水印。
 *
 * 打卡页里原地打开（不进导航栈），返回键回打卡页。
 */
@Composable
internal fun RewardSettingsScreen(
    state: RewardState,
    config: MediaConfig?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = LocalChatColors.current
    val container = remember { (context.applicationContext as App).container }
    val store = container.rewardStore
    val medicationStore = container.medicationStore
    val medicationState by medicationStore.flow.collectAsState(initial = remember(medicationStore) { medicationStore.read() })
    val scope = rememberCoroutineScope()
    val settings = state.settings
    val readiness = config?.let { RewardReadiness.of(settings, it.effectiveImageApiKey) }
    val undownloadedDays = remember(state.images, state.downloadedDays, medicationState.records) {
        MedicationRetention.undownloadedRevealedRewardDays(
            images = state.images,
            downloadedDays = state.downloadedDays,
            checkedInDays = medicationState.records.keys,
        )
    }
    var batchSavingProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    /**
     * 正在往哪儿导入参考图（[CHARACTER_TARGET]、某套画风的 id 或 [NEW_STYLE]），导入时显示转圈。
     * 拍照 / 选图期间 Activity 可能被系统回收，[pending] 要能存档。
     */
    var importing by remember { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    /** 正在编辑哪段描述：[CHARACTER_TARGET]、某套画风的 id，或 [NEW_STYLE]（只写描述的新画风）。 */
    var editing by remember { mutableStateOf<String?>(null) }

    /** 天气城市：输入框 → 查坐标（转圈）→ 多个同名地点时再选一次。 */
    var cityDialog by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var cityError by remember { mutableStateOf<String?>(null) }
    var cityChoices by remember { mutableStateOf<List<WeatherPlace>>(emptyList()) }

    val galleryPermission = rememberGalleryPermission()
    var replay by rememberSaveable { mutableStateOf(false) }
    PageGuide(
        TourChapter.REWARD,
        ready = editing == null && !cityDialog && cityChoices.isEmpty() && importing == null && batchSavingProgress == null,
        replay = replay,
    ) { replay = false }

    val importFailed: (String) -> Unit = { message ->
        importing = null
        importError = resources.getString(R.string.reward_ref_failed, message)
    }
    val importLoading: (Boolean) -> Unit = { loading ->
        if (loading) importError = null
        importing = if (loading) pending else null
    }
    fun changeReferences(action: suspend () -> Unit) {
        scope.launch {
            importError = null
            try {
                withContext(Dispatchers.IO) { action() }
                container.rewardEngine.clearFailures()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                importFailed(error.userMessage())
            }
        }
    }
    val characterRoom = RewardSettings.MAX_CHARACTER_REFS - settings.characterRefs.size
    // 同一角色的几个角度：相册一次可多选，剩几个空位就最多选几张
    val characterPicker = rememberReferenceImagesPicker(
        enabled = importing == null,
        maxItems = characterRoom.coerceAtLeast(1),
        onSelected = { images -> changeReferences { store.addCharacterRefs(images) } },
        onError = importFailed,
        onLoading = importLoading,
    )
    val stylePicker = rememberReferenceImagePicker(
        enabled = importing == null,
        onSelected = { image ->
            val target = pending ?: return@rememberReferenceImagePicker
            changeReferences { store.setStyleRef(target.takeUnless { it == NEW_STYLE }, image) }
        },
        onError = importFailed,
        onLoading = importLoading,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper(),
    ) {
        SettingsTopBar(title = stringResource(R.string.reward_settings_title), onBack = onBack) {
            val switchLabel = stringResource(R.string.reward_enable)
            AppSwitch(
                checked = settings.enabled,
                onCheckedChange = { on ->
                    store.setEnabled(on)
                    container.rewardEngine.clearFailures()
                    RewardPrefetch.sync(context)
                },
                modifier = Modifier.minimumInteractiveComponentSize().semantics { contentDescription = switchLabel },
            )
            TourReplayButton { replay = true }
        }
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            when (readiness) {
                RewardReadiness.NO_KEY -> SettingsFootnote(stringResource(R.string.med_reward_unset_key), colors.warningText)
                RewardReadiness.NO_SUBJECT -> SettingsFootnote(stringResource(R.string.med_reward_unset_subject), colors.warningText)
                else -> Unit
            }

            SettingsSectionLabel(
                text = stringResource(
                    R.string.reward_section_character,
                    settings.characterRefs.size,
                    RewardSettings.MAX_CHARACTER_REFS,
                ),
                help = stringResource(R.string.reward_character_hint),
                modifier = Modifier.guideAnchor(GuideTarget.RewardSource),
            )
            SettingsCard {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // 固定三格：已有的图、一个「添加」、剩下的留空占位，保持各卡片宽高
                        for (index in 0 until RewardSettings.MAX_CHARACTER_REFS) {
                            val name = settings.characterRefs.getOrNull(index)
                            val slotModifier = Modifier.weight(1f)
                            when {
                                name != null -> ReferenceThumb(
                                    file = store.file(name),
                                    description = stringResource(R.string.reward_ref_character, index + 1),
                                    loading = false,
                                    enabled = importing == null,
                                    onRemove = { changeReferences { store.removeCharacterRef(name) } },
                                    modifier = slotModifier,
                                )
                                index == settings.characterRefs.size -> ReferenceThumb(
                                    file = null,
                                    description = stringResource(R.string.reward_ref_add),
                                    loading = importing == CHARACTER_TARGET,
                                    enabled = importing == null,
                                    onCamera = { pending = CHARACTER_TARGET; characterPicker.camera() },
                                    onGallery = { pending = CHARACTER_TARGET; characterPicker.gallery() },
                                    onFile = { pending = CHARACTER_TARGET; characterPicker.file() },
                                    modifier = slotModifier,
                                )
                                else -> EmptyReferenceSlot(slotModifier)
                            }
                        }
                    }
                }
                RowDivider(inset = 0.dp)
                SettingsNavRow(
                    icon = AppIcons.Feather,
                    label = stringResource(R.string.reward_character_note),
                    value = settings.characterNote.ifBlank { stringResource(R.string.reward_note_empty) },
                    onClick = { editing = CHARACTER_TARGET },
                )
            }
            importError?.let { SettingsFootnote(it, colors.danger) }

            SettingsSectionLabel(
                text = stringResource(R.string.reward_section_styles, settings.styles.size, RewardSettings.MAX_STYLES),
                help = stringResource(R.string.reward_styles_hint),
                modifier = Modifier.guideAnchor(GuideTarget.RewardStyle),
            )
            SettingsCard {
                settings.styles.forEachIndexed { index, style ->
                    if (index > 0) RowDivider(inset = 0.dp)
                    StyleRow(
                        number = index + 1,
                        style = style,
                        file = style.ref?.let { store.file(it) },
                        loading = importing == style.id,
                        enabled = importing == null,
                        onCamera = { pending = style.id; stylePicker.camera() },
                        onGallery = { pending = style.id; stylePicker.gallery() },
                        onFile = { pending = style.id; stylePicker.file() },
                        onRemoveImage = { changeReferences { store.removeStyleRef(style.id) } },
                        onEditNote = { editing = style.id },
                        onDelete = { changeReferences { store.removeStyle(style.id) } },
                    )
                }
                if (settings.styles.size < RewardSettings.MAX_STYLES) {
                    if (settings.styles.isNotEmpty()) RowDivider(inset = 0.dp)
                    AddStyleRow(
                        loading = importing == NEW_STYLE,
                        enabled = importing == null,
                        onCamera = { pending = NEW_STYLE; stylePicker.camera() },
                        onGallery = { pending = NEW_STYLE; stylePicker.gallery() },
                        onFile = { pending = NEW_STYLE; stylePicker.file() },
                        onNoteOnly = { editing = NEW_STYLE },
                    )
                }
            }

            SettingsSectionLabel(
                text = stringResource(R.string.reward_section_weather),
                help = stringResource(R.string.reward_weather_hint),
            )
            SettingsCard {
                SettingsNavRow(
                    icon = AppIcons.Sun,
                    label = stringResource(R.string.reward_weather_city),
                    value = settings.place?.name ?: stringResource(R.string.reward_weather_none),
                    onClick = { cityError = null; cityDialog = true },
                )
            }

            val sceneHelp = stringResource(R.string.reward_scene_hint, MedicationSchedule.DAY_BOUNDARY.format(TimeFormat))
            val privacyHelp = config?.let {
                val host = remember(it.imageBaseUrl) {
                    runCatching { java.net.URI(it.imageBaseUrl.trim()).host }.getOrNull().orEmpty()
                }
                stringResource(R.string.reward_privacy, it.imageModel, host)
            }
            val storageHelp = stringResource(R.string.v3_med_reward_storage_hint)
            val otherHelp = listOfNotNull(
                stringResource(R.string.reward_enable_hint), sceneHelp, storageHelp, privacyHelp,
            ).joinToString("\n\n")
            SettingsSectionLabel(
                text = stringResource(R.string.reward_section_other),
                help = otherHelp,
            )
            SettingsCard(modifier = Modifier.guideAnchor(GuideTarget.RewardSave)) {
                SettingsSwitchRow(
                    label = stringResource(R.string.reward_watermark),
                    hint = stringResource(R.string.reward_watermark_hint),
                    checked = settings.watermark,
                    onCheckedChange = store::setWatermark,
                )
                RowDivider(inset = 16.dp)
                val progress = batchSavingProgress
                SettingsNavRow(
                    icon = AppIcons.Download,
                    label = stringResource(R.string.med_reward_batch_save),
                    value = when {
                        progress != null -> "${progress.first} / ${progress.second}"
                        undownloadedDays.isEmpty() -> stringResource(R.string.med_reward_batch_save_all_done)
                        else -> stringResource(R.string.med_reward_batch_save_count, undownloadedDays.size)
                    },
                    onClick = {
                        if (batchSavingProgress != null || undownloadedDays.isEmpty()) return@SettingsNavRow
                        val targets = undownloadedDays.toList()
                        batchSavingProgress = 0 to targets.size
                        scope.launch {
                            if (!galleryPermission()) {
                                batchSavingProgress = null
                                return@launch
                            }
                            var saved = 0
                            var failed = 0
                            val snapshot = store.read()
                            for ((index, day) in targets.withIndex()) {
                                val file = snapshot.images[day]?.let { store.file(it.file) }
                                val result = if (file != null) {
                                    MedicationMediaSaver.saveJpegToGallery(
                                        context = context,
                                        sourceFile = file,
                                        displayStem = MedicationMediaSaver.rewardDisplayStem(day),
                                    )
                                } else {
                                    MediaSaveResult.MISSING_SOURCE
                                }
                                if (result == MediaSaveResult.SAVED) {
                                    store.markDownloaded(day)
                                    saved++
                                } else {
                                    failed++
                                }
                                batchSavingProgress = (index + 1) to targets.size
                            }
                            batchSavingProgress = null
                            val msg = if (failed == 0) {
                                resources.getString(R.string.med_reward_batch_save_done, saved)
                            } else {
                                resources.getString(R.string.med_reward_batch_save_partial, saved, failed)
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
            Spacer(Modifier.size(32.dp))
            Spacer(Modifier.navigationBarsPadding())
        }
    }

    editing?.let { target ->
        val character = target == CHARACTER_TARGET
        TextInputDialog(
            title = stringResource(if (character) R.string.reward_character_note else R.string.reward_style_note),
            initial = when (target) {
                CHARACTER_TARGET -> settings.characterNote
                else -> settings.styles.firstOrNull { it.id == target }?.note.orEmpty()
            },
            placeholder = stringResource(
                if (character) R.string.v3_med_reward_character_note_placeholder else R.string.reward_style_note_placeholder,
            ),
            multiline = true,
            onDismiss = { editing = null },
            onConfirm = { text ->
                when (target) {
                    CHARACTER_TARGET -> store.setCharacterNote(text)
                    // 只写描述的新画风：写了字才建，空着确定等于没加
                    NEW_STYLE -> if (text.isNotBlank()) store.addStyle()?.let { store.setStyleNote(it, text) }
                    else -> store.setStyleNote(target, text)
                }
                container.rewardEngine.clearFailures()
                editing = null
            },
        )
    }

    if (cityDialog) {
        TextInputDialog(
            title = stringResource(R.string.reward_weather_city),
            initial = settings.place?.name.orEmpty(),
            placeholder = stringResource(R.string.v3_med_reward_weather_city_placeholder),
            description = stringResource(R.string.reward_weather_city_description),
            saving = searching,
            error = cityError,
            onDismiss = { if (!searching) cityDialog = false },
            onConfirm = { text ->
                val name = text.trim()
                if (name.isEmpty()) {
                    // 清空 = 不再加天气
                    store.setPlace(null)
                    cityDialog = false
                    return@TextInputDialog
                }
                searching = true
                cityError = null
                scope.launch {
                    val found = try {
                        container.weatherApi.search(name, java.util.Locale.getDefault().language)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    searching = false
                    when {
                        found == null -> cityError = resources.getString(R.string.reward_weather_failed)
                        found.isEmpty() -> cityError = resources.getString(R.string.reward_weather_not_found, name)
                        found.size == 1 -> {
                            store.setPlace(found.single())
                            cityDialog = false
                        }
                        else -> {
                            cityDialog = false
                            cityChoices = found
                        }
                    }
                }
            },
        )
    }

    if (cityChoices.isNotEmpty()) {
        ChoiceDialog(
            title = stringResource(R.string.reward_weather_pick),
            options = cityChoices.map { it to it.label },
            selected = null,
            onDismiss = { cityChoices = emptyList() },
            onSelect = { picked ->
                cityChoices = emptyList()
                store.setPlace(picked)
            },
        )
    }
}

private const val CHARACTER_TARGET = "#character"
private const val NEW_STYLE = "#new-style"

/**
 * 一张参考图的缩略图（3:4）。空的是虚线框加号，有图显示缩略图；点一下弹菜单：
 * 给了 [onCamera] 等就有「拍照 / 相册 / 文件」，给了 [onRemove] 且有图就有「移除」。
 */
@Composable
private fun ReferenceThumb(
    file: java.io.File?,
    description: String,
    loading: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onCamera: (() -> Unit)? = null,
    onGallery: (() -> Unit)? = null,
    onFile: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    val thumb = rememberPhoto(file, maxSide = 480)
    var menu by remember { mutableStateOf(false) }
    val shape = SketchShapes.Small
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .then(
                    if (file == null) Modifier.dashedBorder(shape, colors.actionText, width = 1.3.dp)
                    else Modifier.hardShadow(shape, offsetX = 2.dp, offsetY = 2.dp)
                        .crayonBorder(shape, colors.softLine, width = SoftLineWidth, seed = 78),
                )
                .clip(shape)
                .paper(colors.fieldBackground)
                .clickable(enabled = enabled, role = Role.Button) { menu = true }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                thumb != null -> Image(
                    bitmap = thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> Icon(AppIcons.Add, contentDescription = null, tint = colors.actionText, modifier = Modifier.size(24.dp))
            }
        }
        AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ImageSourceItems(onCamera, onGallery, onFile) { menu = false }
            if (file != null && onRemove != null) {
                if (onCamera != null) AppMenuDivider()
                AppMenuItem(stringResource(R.string.reward_ref_remove), AppIcons.Trash, destructive = true) {
                    menu = false
                    onRemove()
                }
            }
        }
    }
}

@Composable
private fun EmptyReferenceSlot(modifier: Modifier) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Small
    val description = stringResource(R.string.v3_med_reference_slot_empty)
    Box(
        modifier = modifier.aspectRatio(3f / 4f)
            .dashedBorder(shape, colors.outline, width = 1.3.dp)
            .clip(shape)
            .paper(colors.fieldBackground.copy(alpha = 0.50f))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.Image, null, tint = colors.actionText, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ImageSourceItems(
    onCamera: (() -> Unit)?,
    onGallery: (() -> Unit)?,
    onFile: (() -> Unit)?,
    close: () -> Unit,
) {
    onCamera?.let { AppMenuItem(stringResource(R.string.attach_camera), AppIcons.Camera) { close(); it() } }
    onGallery?.let { AppMenuItem(stringResource(R.string.attach_gallery), AppIcons.Image) { close(); it() } }
    onFile?.let { AppMenuItem(stringResource(R.string.attach_file), AppIcons.FileText) { close(); it() } }
}

/** 一套画风：左边画风图（可换、可移除），中间编号和描述（点开编辑），右边删除整套。 */
@Composable
private fun StyleRow(
    number: Int,
    style: RewardStyle,
    file: java.io.File?,
    loading: Boolean,
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    onRemoveImage: () -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReferenceThumb(
            file = file,
            description = stringResource(R.string.reward_style_image, number),
            loading = loading,
            enabled = enabled,
            onCamera = onCamera,
            onGallery = onGallery,
            onFile = onFile,
            onRemove = onRemoveImage,
            modifier = Modifier.width(54.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp)
                .clip(SketchShapes.Small)
                .clickable(role = Role.Button, onClick = onEditNote)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = stringResource(R.string.reward_style_label, number),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(2.dp))
            Text(
                text = style.note.ifBlank { stringResource(R.string.reward_style_note_empty) },
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconCircleButton(
                icon = AppIcons.Trash,
                contentDescription = stringResource(R.string.reward_style_delete),
                onClick = { menu = true },
                size = 48.dp,
                tint = colors.actionText,
            )
            // 删整套会连图一起删：多点一下确认，免得手滑
            AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
                AppMenuItem(stringResource(R.string.reward_style_delete), AppIcons.Trash, destructive = true) {
                    menu = false
                    onDelete()
                }
            }
        }
    }
}

/** 「添加画风」：选一张画风图，或者只写一段描述。 */
@Composable
private fun AddStyleRow(
    loading: Boolean,
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    onNoteOnly: () -> Unit,
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Button) { menu = true }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(AppIcons.Add, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.size(12.dp))
            Text(
                text = stringResource(R.string.reward_style_add),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.actionText,
            )
        }
        AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ImageSourceItems(onCamera, onGallery, onFile) { menu = false }
            AppMenuDivider()
            AppMenuItem(stringResource(R.string.reward_style_note_only), AppIcons.Palette) {
                menu = false
                onNoteOnly()
            }
        }
    }
}
