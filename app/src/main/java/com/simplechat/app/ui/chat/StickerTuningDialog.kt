package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.simplechat.app.media.withDrawing
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.StickerTemplateManager
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    guideReady: Boolean = false,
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
    val defaultThumbnail = rememberDefaultStickerThumbnail()

    JournalDialog(onDismissRequest = onDismiss, properties = DialogProperties(decorFitsSystemWindows = false)) {
        ChatPageGuide(TourChapter.MAKE_STICKER, ready = guideReady && !loading)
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
                    .guideAnchor(GuideTarget.StickerAdjust)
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
