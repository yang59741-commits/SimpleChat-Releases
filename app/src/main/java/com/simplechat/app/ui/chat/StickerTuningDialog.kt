package com.simplechat.app.ui.chat

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.PendingImageProposal
import com.simplechat.app.media.StickerDesign
import com.simplechat.app.media.StickerDrawing
import com.simplechat.app.media.StickerTemplate
import com.simplechat.app.media.rememberReferenceImagePicker
import com.simplechat.app.media.rememberVaultThumbnail
import com.simplechat.app.media.withDrawing
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.StickerTemplateManager
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.TabularNumbers
import com.simplechat.app.ui.theme.ThemeMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DefaultStickerAsset = "stickers/alie/alie_happy.webp"
private val SchemeCardWidth = 78.dp
private val SchemeThumbSize = 68.dp

private val defaultStickerThumbCache = ConcurrentHashMap<Int, ImageBitmap>(2)

private val NightStickerThumbFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.90f, 0.04f, 0.01f, 0f, 2f,
            0.01f, 0.91f, 0.01f, 0f, 2f,
            0.01f, 0.02f, 0.86f, 0f, 2f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

@Immutable
internal data class StickerSchemeOption(
    val id: String,
    val name: String,
    val thumbnailFile: File? = null,
    val previewBitmap: ImageBitmap? = null,
)

@Composable
internal fun StickerTuningDialog(
    proposal: PendingImageProposal,
    initial: StickerDrawing,
    templates: List<StickerTemplate>,
    onDismiss: () -> Unit,
    onApply: (StickerDrawing) -> Unit,
) {
    val store = (LocalContext.current.applicationContext as App).container.stickerTemplates
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(initial) }
    var managing by remember { mutableStateOf(false) }
    var customizing by remember { mutableStateOf(false) }
    var loadingSchemeId by remember { mutableStateOf<String?>(null) }
    var importingPose by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var poseError by remember(draft.pose) { mutableStateOf<String?>(null) }
    val loading = loadingSchemeId != null || importingPose
    val fixedSubject = proposal.stickerPlan?.sources?.selectedSubject == true
    val validation = remember(proposal, draft) {
        try {
            proposal.withDrawing(draft)
            null
        } catch (error: AppTextException) {
            error.text
        }
    }
    val schemes = remember(templates, store, fixedSubject) {
        templates.map { item ->
            StickerSchemeOption(
                id = item.id,
                name = item.name,
                thumbnailFile = (if (fixedSubject) item.styleFile else item.characterFile ?: item.styleFile)?.let { name ->
                    runCatching { store.file(name) }.getOrNull()
                },
            )
        }
    }
    val templatesById = remember(templates) { templates.associateBy { it.id } }
    val picker = rememberReferenceImagePicker(
        enabled = !loading,
        onSelected = { draft = draft.copy(pose = it) },
        onError = { poseError = it },
        onLoading = {
            importingPose = it
            if (it) poseError = null
        },
    )
    val poseThumbPx = with(LocalDensity.current) { 120.dp.roundToPx() }
    val currentPose = draft.pose
    val poseImageState = if (currentPose != null) rememberAttachmentImageState(currentPose, poseThumbPx) else null
    val stale = draft.templateChanged(templates)
    val selectedId = when {
        stale -> null
        draft.design == StickerDesign() -> ""
        else -> draft.template?.id
    }
    fun selectTemplate(item: StickerTemplate?) {
        managing = false
        loadError = false
        if (item == null) {
            draft = draft.copy(design = StickerDesign(), template = null)
            return
        }
        loadingSchemeId = item.id
        scope.launch {
            try {
                val design = store.load(item)
                draft = draft.copy(design = design, template = item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadError = true
            } finally {
                loadingSchemeId = null
            }
        }
    }
    if (managing) {
        StickerTemplateManager(
            templates, selectedId, enabled = !loading, styleOnly = fixedSubject,
            onDismiss = { managing = false }, onPickForSticker = ::selectTemplate,
        )
        return
    }
    if (customizing) {
        StickerStyleDialog(
            initial = draft.design, fixedSubject = fixedSubject,
            onDismiss = { customizing = false },
            onApply = { design ->
                if (design != draft.design) {
                    draft = draft.copy(design = design.copy(name = ""), template = null)
                }
                customizing = false
            },
        )
        return
    }
    val validationError = if (stale) stringResource(R.string.sticker_tune_template_changed) else validation?.resolve()
    val defaultThumbnail = rememberDefaultStickerThumbnail(SchemeThumbSize)

    JournalDialog(onDismissRequest = onDismiss, properties = DialogProperties(decorFitsSystemWindows = false)) {
        StickerTuningDialogBody(
            stickerLabel = proposal.stickerLabel,
            pose = draft.pose,
            posePrompt = draft.posePrompt,
            selectedTemplateId = selectedId,
            schemes = schemes,
            defaultThumbnail = defaultThumbnail,
            fixedSubject = fixedSubject,
            loading = loading,
            loadingSchemeId = loadingSchemeId,
            importingPose = importingPose,
            loadError = loadError,
            validationError = validationError,
            poseError = poseError,
            poseImageState = poseImageState,
            onPickPoseFromGallery = picker.gallery,
            onPickPoseFromCamera = picker.camera,
            onPickPoseFromFile = picker.file,
            onRemovePose = {
                poseError = null
                draft = draft.copy(pose = null)
            },
            onPosePromptChange = { next ->
                if (next.length <= 300) draft = draft.copy(posePrompt = next)
            },
            onSelectDefault = { selectTemplate(null) },
            onSelectScheme = { option -> templatesById[option.id]?.let(::selectTemplate) },
            onManage = { managing = true },
            onCustomize = if (stale || loadError) null else ({ customizing = true }),
            onDismiss = onDismiss,
            onApply = { onApply(draft) },
        )
    }
}

@Composable
internal fun ColumnScope.StickerTuningDialogBody(
    stickerLabel: String,
    pose: Attachment?,
    posePrompt: String,
    selectedTemplateId: String?,
    schemes: List<StickerSchemeOption>,
    defaultThumbnail: ImageBitmap?,
    fixedSubject: Boolean,
    loading: Boolean,
    loadingSchemeId: String? = null,
    importingPose: Boolean = false,
    loadError: Boolean = false,
    validationError: String? = null,
    poseError: String? = null,
    poseImageState: LoadedImage? = null,
    onPickPoseFromGallery: (() -> Unit)? = null,
    onPickPoseFromCamera: (() -> Unit)? = null,
    onPickPoseFromFile: (() -> Unit)? = null,
    onRemovePose: () -> Unit = {},
    onPosePromptChange: (String) -> Unit,
    onSelectDefault: () -> Unit,
    onSelectScheme: (StickerSchemeOption) -> Unit,
    onManage: () -> Unit,
    onCustomize: (() -> Unit)?,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val dialogTitle = stringResource(R.string.sticker_tune_title, stickerLabel)
    val poseLabel = stringResource(R.string.sticker_tune_pose_text)
    val templatesTitle = stringResource(R.string.sticker_templates_title)
    var poseFocused by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = dialogTitle,
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() },
            )
            HelpInfoButton(
                title = dialogTitle,
                message = stringResource(R.string.sticker_tune_hint),
            )
        }

        PoseReferenceCard(
            hasPose = pose != null,
            imageState = poseImageState,
            enabled = !loading,
            importing = importingPose,
            error = poseError,
            onGallery = onPickPoseFromGallery,
            onCamera = onPickPoseFromCamera,
            onFile = onPickPoseFromFile,
            onRemove = onRemovePose,
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = poseLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurface,
                )
                Text(
                    text = "${posePrompt.length} / 300",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                    color = scheme.onSurfaceVariant,
                )
            }
            val fieldShape = SketchShapes.Chip
            BasicTextField(
                value = posePrompt,
                onValueChange = { if (it.length <= 300) onPosePromptChange(it) },
                enabled = !loading,
                minLines = 2,
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { poseFocused = it.isFocused }
                    .semantics { contentDescription = poseLabel },
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.fieldBackground, fieldShape)
                            .crayonBorder(
                                shape = fieldShape,
                                color = if (poseFocused) scheme.primary.copy(alpha = 0.78f) else colors.outline,
                                width = if (poseFocused) 1.3.dp else 1.dp,
                                seed = 9,
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        if (posePrompt.isEmpty()) {
                            Text(
                                text = stringResource(R.string.sticker_tune_pose_example),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.placeholder,
                            )
                        }
                        inner()
                    }
                },
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = templatesTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    HelpInfoButton(
                        title = templatesTitle,
                        message = stringResource(R.string.sticker_tune_schemes_help),
                    )
                }
                if (schemes.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .clip(SketchShapes.Small)
                            .clickable(enabled = !loading, role = Role.Button, onClick = onManage)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.sticker_tune_manage_templates),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = if (loading) colors.placeholder else colors.actionText,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (fixedSubject) {
                Text(
                    text = stringResource(R.string.sticker_tune_subject),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            val selection = schemes.indexOfFirst { it.id == selectedTemplateId } + 1
            val listState = rememberLazyListState()
            LaunchedEffect(selection) {
                val layout = listState.layoutInfo
                if (layout.visibleItemsInfo.none {
                        it.index == selection && it.offset >= 0 && it.offset + it.size <= layout.viewportEndOffset
                    }
                ) {
                    listState.scrollToItem(selection)
                }
            }
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                item(key = "__default__") {
                    DefaultSchemeCard(
                        name = stringResource(R.string.sticker_templates_default),
                        thumbnail = defaultThumbnail,
                        selected = selectedTemplateId == "",
                        enabled = !loading,
                        onClick = onSelectDefault,
                    )
                }
                itemsIndexed(schemes, key = { _, option -> option.id }) { index, option ->
                    CustomSchemeCard(
                        option = option,
                        selected = selectedTemplateId == option.id,
                        enabled = !loading,
                        loading = loadingSchemeId == option.id,
                        seed = 17 + index * 3,
                        onClick = { onSelectScheme(option) },
                    )
                }
                if (schemes.isEmpty()) {
                    item(key = "__create__") {
                        CreateSchemeCard(
                            enabled = !loading,
                            onClick = onManage,
                        )
                    }
                }
            }

            if (onCustomize != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .clip(SketchShapes.Chip)
                        .clickable(enabled = !loading, role = Role.Button, onClick = onCustomize)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val ink = if (loading) colors.placeholder else colors.actionText
                    Icon(AppIcons.Sliders, null, Modifier.size(17.dp), tint = ink)
                    Text(
                        stringResource(R.string.sticker_tune_customize), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge, color = ink,
                    )
                    if (selectedTemplateId == null) Text(
                        stringResource(R.string.sticker_tune_custom),
                        style = MaterialTheme.typography.labelSmall, color = colors.sayText,
                    )
                    Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp), tint = ink)
                }
            }
        }

        if (loadError) {
            Text(
                text = stringResource(R.string.sticker_templates_error),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.dangerText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (validationError != null) {
            Text(
                text = validationError,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.dangerText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss)
        JournalDialogAction(
            text = stringResource(R.string.sticker_tune_apply),
            primary = true,
            enabled = !loading && validationError == null && !loadError,
            onClick = onApply,
        )
    }
}

@Composable
private fun PoseReferenceCard(
    hasPose: Boolean,
    imageState: LoadedImage?,
    enabled: Boolean,
    importing: Boolean,
    error: String?,
    onGallery: (() -> Unit)?,
    onCamera: (() -> Unit)?,
    onFile: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.Chip
    val label = stringResource(R.string.sticker_tune_pose)
    val actionDesc = stringResource(if (hasPose) R.string.sticker_design_change else R.string.sticker_design_add, label)
    val hasPicker = onGallery != null || onCamera != null || onFile != null
    var menu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, shape)
                    .then(
                        if (hasPose) {
                            Modifier.crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 5)
                        } else {
                            Modifier.dashedBorder(shape, color = colors.outline, width = 1.2.dp)
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .clickable(enabled = enabled && hasPicker, role = Role.Button) { menu = true }
                        .semantics { contentDescription = actionDesc }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val thumbShape = SketchShapes.Small
                    Box(
                        modifier = Modifier
                            .size(if (hasPose) 44.dp else 38.dp)
                            .clip(thumbShape)
                            .background(if (hasPose) colors.card else colors.capsuleSelected, thumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            importing || imageState == LoadedImage.Loading -> {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            imageState is LoadedImage.Ready -> {
                                Image(
                                    bitmap = imageState.bitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            imageState == LoadedImage.Missing -> {
                                Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.dangerText)
                            }
                            else -> {
                                Icon(AppIcons.PlusCircle, contentDescription = null, modifier = Modifier.size(20.dp), tint = colors.actionText)
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                imageState == LoadedImage.Missing -> stringResource(R.string.err_image_read)
                                hasPose -> stringResource(R.string.sticker_tune_pose_replace)
                                else -> stringResource(R.string.sticker_tune_pose_add)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (imageState == LoadedImage.Missing) colors.dangerText else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (hasPose) {
                    IconCircleButton(
                        icon = AppIcons.Trash,
                        contentDescription = stringResource(R.string.sticker_design_remove, label),
                        onClick = onRemove,
                        enabled = enabled,
                        size = 40.dp,
                        iconSize = 17.dp,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
            }
            AppMenu(expanded = menu && enabled && hasPicker, onDismissRequest = { menu = false }, scrollable = true) {
                if (onGallery != null) {
                    AppMenuItem(stringResource(R.string.attach_gallery), AppIcons.Image) { menu = false; onGallery() }
                }
                if (onCamera != null) {
                    AppMenuItem(stringResource(R.string.attach_camera), AppIcons.Camera) { menu = false; onCamera() }
                }
                if (onFile != null) {
                    AppMenuItem(stringResource(R.string.attach_file), AppIcons.FileText) { menu = false; onFile() }
                }
            }
        }
        if (error != null) {
            Text(
                text = error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = colors.dangerText,
            )
        }
    }
}

@Composable
private fun DefaultSchemeCard(
    name: String,
    thumbnail: ImageBitmap?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val dark = LocalIsDarkTheme.current
    SchemeThumbnailCard(
        name = name,
        selected = selected,
        enabled = enabled,
        loading = false,
        seed = 13,
        onClick = onClick,
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = if (dark) NightStickerThumbFilter else null,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            )
        } else {
            Icon(
                imageVector = AppIcons.Sticker,
                contentDescription = null,
                tint = if (selected) scheme.primary else colors.actionText,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun CustomSchemeCard(
    option: StickerSchemeOption,
    selected: Boolean,
    enabled: Boolean,
    loading: Boolean,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val loadedThumbnail = if (option.previewBitmap == null && option.thumbnailFile != null) {
        rememberVaultThumbnail(option.thumbnailFile)
    } else {
        null
    }
    val thumbnail = option.previewBitmap ?: loadedThumbnail
    SchemeThumbnailCard(
        name = option.name,
        selected = selected,
        enabled = enabled,
        loading = loading,
        seed = seed,
        onClick = onClick,
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = AppIcons.Palette,
                contentDescription = null,
                tint = if (selected) scheme.primary else colors.actionText,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun SchemeThumbnailCard(
    name: String,
    selected: Boolean,
    enabled: Boolean,
    loading: Boolean,
    seed: Int,
    onClick: () -> Unit,
    thumbnailContent: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.Chip

    Column(
        modifier = Modifier
            .widthIn(min = SchemeCardWidth, max = 104.dp)
            .clip(shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(SchemeThumbSize)
                .background(if (selected) colors.capsuleSelected else colors.fieldBackground, shape)
                .crayonBorder(
                    shape = shape,
                    color = if (selected) scheme.primary else colors.softLine,
                    width = if (selected) 2.dp else 1.dp,
                    seed = seed,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape),
                contentAlignment = Alignment.Center,
            ) {
                thumbnailContent()
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.card.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(19.dp)
                        .background(colors.menuBackground, CircleShape)
                        .padding(1.5.dp)
                        .background(scheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) colors.sayText else scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun CreateSchemeCard(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Chip
    val label = stringResource(R.string.sticker_tune_create_template)

    Column(
        modifier = Modifier
            .widthIn(min = SchemeCardWidth, max = 104.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(SchemeThumbSize)
                .background(colors.fieldBackground, shape)
                .dashedBorder(shape, color = colors.outline, width = 1.4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = null,
                tint = if (enabled) colors.actionText else colors.placeholder,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) colors.actionText else colors.placeholder,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun rememberDefaultStickerThumbnail(edge: Dp): ImageBitmap? {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val edgePx = with(LocalDensity.current) { edge.roundToPx() }
    val sample = if (edgePx <= 128) 4 else 2
    defaultStickerThumbCache[sample]?.let { return it }
    if (inspection) {
        return remember(context, sample) {
            runCatching {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                context.assets.open(DefaultStickerAsset).use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    var bitmap by remember(sample) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(context, sample) {
        bitmap = withContext(Dispatchers.IO) {
            defaultStickerThumbCache[sample] ?: runCatching {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                context.assets.open(DefaultStickerAsset).use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()?.also { defaultStickerThumbCache[sample] = it }
        }
    }
    return bitmap
}

@Preview(name = "Sticker tuning · schemes · day", locale = "zh", widthDp = 390)
@Preview(name = "Sticker tuning · schemes · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StickerTuningSchemesPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val resources = LocalResources.current
        val painterThumb = remember(resources) {
            runCatching { ImageBitmap.imageResource(resources, R.drawable.assistant_avatar_painter) }.getOrNull()
        }
        val happyThumb = remember(resources) {
            runCatching { ImageBitmap.imageResource(resources, R.drawable.portrait_alie_happy) }.getOrNull()
        }
        val defaultThumb = rememberDefaultStickerThumbnail(SchemeThumbSize)
        PreviewDialogSurface {
            StickerTuningDialogBody(
                stickerLabel = "挥手",
                pose = null,
                posePrompt = "眯眼笑，双手托脸",
                selectedTemplateId = "1",
                schemes = listOf(
                    StickerSchemeOption(id = "1", name = "水彩画风", previewBitmap = painterThumb),
                    StickerSchemeOption(id = "2", name = "阿烈Q版", previewBitmap = happyThumb),
                    StickerSchemeOption(id = "3", name = "复古像素"),
                    StickerSchemeOption(id = "4", name = "手账简笔"),
                ),
                defaultThumbnail = defaultThumb,
                fixedSubject = false,
                loading = false,
                onPosePromptChange = {},
                onSelectDefault = {},
                onSelectScheme = {},
                onManage = {},
                onCustomize = {},
                onDismiss = {},
                onApply = {},
            )
        }
    }
}

@Preview(name = "Sticker tuning · empty · day", locale = "zh", widthDp = 390)
@Composable
private fun StickerTuningEmptyZhPreview() = StickerTuningEmptyPreviewContent("挥手")

@Preview(name = "Sticker tuning · empty · en", locale = "en", widthDp = 390)
@Composable
private fun StickerTuningEmptyEnPreview() = StickerTuningEmptyPreviewContent("Wave")

@Composable
private fun StickerTuningEmptyPreviewContent(label: String) {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val defaultThumb = rememberDefaultStickerThumbnail(SchemeThumbSize)
        PreviewDialogSurface {
            StickerTuningDialogBody(
                stickerLabel = label,
                pose = null,
                posePrompt = "",
                selectedTemplateId = "",
                schemes = emptyList(),
                defaultThumbnail = defaultThumb,
                fixedSubject = true,
                loading = false,
                onPosePromptChange = {},
                onSelectDefault = {},
                onSelectScheme = {},
                onManage = {},
                onCustomize = {},
                onDismiss = {},
                onApply = {},
            )
        }
    }
}

@Composable
private fun PreviewDialogSurface(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .paper()
            .padding(20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hardShadow(shape, cacheMask = false)
                .background(colors.menuBackground, shape)
                .crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 17)
                .padding(18.dp),
            content = content,
        )
    }
}
