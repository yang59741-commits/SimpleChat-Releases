package com.simplechat.app.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageDirectionOption
import com.simplechat.app.media.ImageDirectionProposal
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.media.PendingImageProposal
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.CrayonImageWaiting
import com.simplechat.app.ui.common.CrayonReveal
import com.simplechat.app.ui.common.CrumpledTile
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ImageGenerationCard(
    record: ImageGeneration,
    onOpenImage: (Attachment) -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onModify: (Attachment) -> Unit,
    onDelete: () -> Unit,
    onCircleEdit: ((ImageGeneration, Attachment) -> Unit)? = null,
    onClipToZine: ((Attachment, String) -> Unit)? = null,
    onMintSticker: ((Attachment, String) -> Unit)? = null,
    onSaveToVault: ((Attachment, String) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var details by remember(record.id) { mutableStateOf(false) }
    var journalMenu by remember(record.id) { mutableStateOf(false) }
    var moreMenu by remember(record.id) { mutableStateOf(false) }
    var notice by remember(record.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) {
            kotlinx.coroutines.delay(3_000)
            notice = null
        }
    }
    val saveFailed = stringResource(R.string.image_chat_save_failed)
    val saved = stringResource(R.string.imagegen_saved)
    val copiedPrompt = stringResource(R.string.imagegen_copied_prompt)
    val saveContract = remember {
        object : ActivityResultContracts.CreateDocument("image/png") {
            override fun createIntent(context: android.content.Context, input: String): android.content.Intent {
                val mime = when (input.substringAfterLast('.')) {
                    "jpg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/png"
                }
                return super.createIntent(context, input).setType(mime)
            }
        }
    }
    val save = rememberLauncherForActivityResult(saveContract) { uri ->
        val image = record.image
        if (uri != null && image != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val inline = AttachmentFiles.materialize(context, image)
                    val bytes = Base64.getDecoder().decode(inline.data)
                    check(bytes.isNotEmpty()) { saveFailed }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error(saveFailed)
                }
                notice = saved
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { notice = error.userMessage() }
        }
    }
    fun launchSave(image: Attachment) {
        val suffix = when (image.mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        save.launch("generated-${record.id}.$suffix")
    }
    // 看着它画的那一次（第一次组合时还在 RUNNING）才播揭开 / 皱纸动画；历史记录直接显示
    val sawRunning = remember(record.id) { record.status == ImageGenerationStatus.RUNNING }
    val failedTile = record.image == null && record.status != ImageGenerationStatus.RUNNING &&
        record.status != ImageGenerationStatus.SUCCEEDED
    val targetRatio = remember(record.options) { record.options.placeholderAspectRatio }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(when (record.status) {
                ImageGenerationStatus.RUNNING -> R.string.image_chat_running
                ImageGenerationStatus.SUCCEEDED -> R.string.image_chat_succeeded
                ImageGenerationStatus.FAILED -> R.string.image_chat_failed
                ImageGenerationStatus.STOPPED -> R.string.image_chat_stopped
                ImageGenerationStatus.INTERRUPTED -> R.string.image_chat_interrupted
            }),
            style = MaterialTheme.typography.titleSmall,
            color = if (record.status == ImageGenerationStatus.FAILED) colors.danger else colors.processText,
        )
        val image = record.image
        when {
            image != null -> CrayonReveal(play = sawRunning) {
                PolaroidGeneratedCard(
                    image = image,
                    record = record,
                    onOpen = { onOpenImage(image) },
                )
            }
            record.status == ImageGenerationStatus.RUNNING ->
                CrayonImageWaiting(
                    startedAt = record.createdAt,
                    sketchNote = record.sketchNote.takeIf { it.isNotBlank() },
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .heightIn(max = 320.dp)
                        .aspectRatio(targetRatio),
                )
            failedTile -> CrumpledTile(
                message = record.error.ifBlank {
                    stringResource(if (record.status == ImageGenerationStatus.FAILED) R.string.imagegen_failed else R.string.imagegen_stopped)
                },
                onRetry = onRetry,
                play = sawRunning,
                modifier = Modifier.size(196.dp),
            )
        }
        if (!failedTile && record.error.isNotBlank()) Text(record.error, style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
        if (record.status == ImageGenerationStatus.RUNNING) {
            CapsuleButton(text = stringResource(R.string.input_stop), onClick = onStop)
        } else {
            FlowRow(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (image != null) {
                    CapsuleButton(
                        text = stringResource(if (onCircleEdit != null) R.string.markup_action else R.string.image_chat_modify),
                        leadingIcon = AppIcons.Edit,
                        onClick = {
                            if (onCircleEdit != null) onCircleEdit(record, image) else onModify(image)
                        },
                    )
                }
                if (!failedTile) {
                    CapsuleButton(
                        text = stringResource(if (record.status == ImageGenerationStatus.SUCCEEDED) R.string.imagegen_redo else R.string.action_retry),
                        leadingIcon = AppIcons.Refresh,
                        onClick = onRetry,
                    )
                }
                if (image != null) {
                    Box {
                        CapsuleButton(
                            text = stringResource(R.string.image_card_journal),
                            leadingIcon = AppIcons.JournalBook,
                            onClick = { journalMenu = true },
                        )
                        AppMenu(expanded = journalMenu, onDismissRequest = { journalMenu = false }) {
                            if (onClipToZine != null) {
                                AppMenuItem(stringResource(R.string.zine_clip_action), AppIcons.Feather) {
                                    journalMenu = false
                                    onClipToZine(image, record.prompt)
                                }
                            }
                            if (onMintSticker != null) {
                                AppMenuItem(stringResource(R.string.sticker_mint_action), AppIcons.Sticker) {
                                    journalMenu = false
                                    onMintSticker(image, record.prompt)
                                }
                            }
                            if (onSaveToVault != null) {
                                AppMenuItem(stringResource(R.string.vault_save_as_char), AppIcons.Users) {
                                    journalMenu = false
                                    onSaveToVault(image, record.prompt)
                                }
                            }
                            AppMenuItem(stringResource(R.string.imagegen_save), AppIcons.Download) {
                                journalMenu = false
                                launchSave(image)
                            }
                        }
                    }
                }
                Box {
                    IconCircleButton(
                        icon = AppIcons.More,
                        contentDescription = stringResource(R.string.imagegen_history_actions),
                        size = 36.dp,
                        iconSize = 18.dp,
                        onClick = { moreMenu = true },
                    )
                    AppMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        if (image != null && onCircleEdit != null) {
                            AppMenuItem(stringResource(R.string.image_chat_modify), AppIcons.Image) {
                                moreMenu = false
                                onModify(image)
                            }
                        }
                        AppMenuItem(stringResource(R.string.image_chat_details), AppIcons.Info) {
                            moreMenu = false
                            details = true
                        }
                        AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                            moreMenu = false
                            onDelete()
                        }
                    }
                }
            }
        }
        notice?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.placeholder) }
    }

    if (details) JournalDialog(onDismissRequest = { details = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.image_chat_details), style = MaterialTheme.typography.titleMedium)
            val detailText = buildString {
                append(record.prompt)
                if (record.imageModel.isNotBlank()) append("\n\n").append(record.imageModel)
                val metaParts = buildList {
                    record.options.aspectRatio.takeIf { it.isNotBlank() }?.let(::add)
                    if (record.options.transparent) add("PNG 透明底")
                    if (record.seconds > 0) add("${record.seconds} s")
                    if (record.estimatedCostFen > 0) add("≈ ¥${"%.2f".format(record.estimatedCostFen / 100.0)}")
                }
                if (metaParts.isNotEmpty()) append("\n").append(metaParts.joinToString(" · "))
                if (record.vaultLabels.isNotEmpty()) {
                    append("\n").append(record.vaultLabels.joinToString(" ") { "#$it" })
                }
            }
            Text(
                text = detailText,
                modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton(
                    text = stringResource(R.string.imagegen_copy_prompt),
                    onClick = {
                        clipboard.setText(AnnotatedString(record.prompt))
                        notice = copiedPrompt
                        details = false
                    },
                    modifier = Modifier.weight(1f),
                )
                SheetButton(
                    text = stringResource(R.string.action_close),
                    onClick = { details = false },
                    modifier = Modifier.weight(1f),
                    primary = true,
                )
            }
        }
    }
}

@Composable
private fun PolaroidGeneratedCard(
    image: Attachment,
    record: ImageGeneration,
    onOpen: () -> Unit,
) {
    val colors = LocalChatColors.current
    val bitmap = rememberAttachmentImage(image, 1024)
    val ratio = when {
        bitmap != null && bitmap.height > 0 -> bitmap.width.toFloat() / bitmap.height
        image.width > 0 && image.height > 0 -> image.width.toFloat() / image.height
        else -> record.options.placeholderAspectRatio
    }.coerceIn(0.48f, 2.1f)
    val shape = SketchShapes.CardNeat
    Column(
        modifier = Modifier
            .fillMaxWidth(0.84f)
            .hardShadow(shape, offsetX = 2.dp, offsetY = 3.dp)
            .clip(shape)
            .background(colors.card)
            .crayonBorder(shape, colors.crayonLine.copy(alpha = 0.5f), width = 1.3.dp, seed = 19)
            .clickable(enabled = bitmap != null, onClick = onOpen)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .aspectRatio(ratio)
                .clip(SketchShapes.Small)
                .background(colors.fieldBackground),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = stringResource(R.string.imagegen_image_a11y),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
            val badgeParts = buildList {
                if (record.options.transparent) add("PNG")
                else if (record.options.aspectRatio.isNotBlank()) add(record.options.aspectRatio)
                else add("2K")
                if (record.seconds > 0) add("${record.seconds}s")
            }
            if (badgeParts.isNotEmpty()) {
                Text(
                    text = badgeParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(Color(0xA614161E), SketchShapes.Chip)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        if (record.vaultLabels.isNotEmpty()) {
            Text(
                text = record.vaultLabels.joinToString(" ") { "#$it" },
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * 非阻塞「手账确认便签卡」：用于自然闲聊触发的隐式生图，展示构图摘要与预估费用，点「落笔开画」才扣费。
 */
@Composable
internal fun PendingImageConfirmCard(
    proposal: PendingImageProposal,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.CardNeat
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .background(colors.card, shape)
            .crayonBorder(shape, MaterialTheme.colorScheme.primary.copy(alpha = 0.72f), width = 1.4.dp, seed = 31)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(AppIcons.Brush, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(
                text = stringResource(R.string.image_confirm_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (proposal.estimatedCostFen < 0) stringResource(R.string.image_cost_unknown)
                else stringResource(R.string.imagegen_est_cost, proposal.estimatedCostFen / 100.0),
                style = MaterialTheme.typography.labelMedium,
                color = colors.processText,
            )
        }
        Text(
            text = proposal.sketchNote.ifBlank { proposal.prompt },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        val tags = buildList {
            if (proposal.options.aspectRatio.isNotBlank()) add(proposal.options.aspectRatio)
            if (proposal.options.transparent) add(stringResource(R.string.imagegen_opt_transparent))
            if (!proposal.options.watermark) add(stringResource(R.string.imagegen_opt_watermark_off))
            proposal.vaultLabels.forEach { add("#$it") }
            if (proposal.references.isNotEmpty()) add(stringResource(R.string.vault_ref_count, proposal.references.size))
        }
        if (tags.isNotEmpty()) {
            Text(
                text = tags.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(
                text = stringResource(R.string.image_confirm_dismiss),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            SheetButton(
                text = stringResource(R.string.image_confirm_draw),
                onClick = onConfirm,
                modifier = Modifier.weight(1.3f),
                primary = true,
            )
        }
    }
}

/**
 * 模糊意图时的「2–3 张手账方向便签」：先用极低成本文字确认风格/构图，点一张即直出 2K 成图。
 */
@Composable
internal fun ImageDirectionsCard(
    proposal: ImageDirectionProposal,
    enabled: Boolean,
    onSelect: (ImageDirectionOption) -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(AppIcons.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(
                text = stringResource(R.string.image_directions_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            )
            Text(
                text = stringResource(R.string.image_directions_hint),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
        }
        proposal.options.forEachIndexed { idx, option ->
            val shape = SketchShapes.CardNeat
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .crayonPressable(
                        shape = shape,
                        background = colors.card,
                        onClick = { onSelect(option) },
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = colors.outline,
                        seed = 40 + idx * 7,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${idx + 1}. ${option.title}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.weight(1f),
                    )
                    val meta = listOfNotNull(
                        option.aspectRatio.takeIf { it.isNotBlank() && it != "auto" },
                        if (option.transparent) "PNG" else null,
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(
                    text = option.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
