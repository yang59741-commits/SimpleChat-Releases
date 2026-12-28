package com.simplechat.app.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import androidx.compose.ui.graphics.asAndroidBitmap
import com.simplechat.app.ui.common.transparencyGrid
import com.simplechat.app.R
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.zine.ZineCompiler
import com.simplechat.app.zine.ZineFinalizedException
import com.simplechat.app.zine.rememberIssueFinalized
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 一键「做成专属聊天贴纸」弹窗：
 * - 自动检测是否为透明底 PNG；
 * - 透明底直接加手账白边存入自制贴纸库（零额外费用）；
 * - 普通图先提示透明重提的预计费用，再加白边入库。
 */
@Composable
internal fun MintStickerDialog(
    image: Attachment,
    defaultLabel: String = "",
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val colors = LocalChatColors.current
    val assistantName = rememberAssistantProfile().name
    val scope = rememberCoroutineScope()
    val preview = rememberAttachmentImage(image, 400)
    var isTransparent by remember(image) { mutableStateOf<Boolean?>(null) }
    var label by rememberSaveable(image.name) { mutableStateOf(defaultLabel.take(12)) }
    var working by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var mintConfig by remember(image) { mutableStateOf<MediaConfig?>(null) }
    LaunchedEffect(image) {
        isTransparent = container.customStickerStore.isAlreadyTransparent(context, image)
        try {
            mintConfig = if (isTransparent == true) MediaConfig() else container.mediaConfigStore.flow.first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            errorText = error.userMessage()
        }
    }

    JournalDialog(
        onDismissRequest = { if (!working) onDismiss() },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.sticker_mint_title), style = MaterialTheme.typography.titleMedium)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(SketchShapes.Small)
                        .background(colors.fieldBackground)
                        .transparencyGrid(preview?.asAndroidBitmap()?.hasAlpha() == true)
                        .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, wobble = 0.4f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (preview != null) {
                        Image(
                            bitmap = preview,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                val options = com.simplechat.app.ui.chat.CustomStickerStore.extractOptions
                val config = mintConfig
                val hint = when {
                    isTransparent == true -> stringResource(R.string.sticker_mint_transparent_hint, assistantName)
                    config == null -> ""
                    else -> {
                        val cost = ImageOptions.estimatedCostFen(1, options = options, model = ImageOptions.pricingModel(config))
                        val price = if (cost < 0) stringResource(R.string.image_cost_unknown)
                            else "≈¥%.2f".format(java.util.Locale.US, cost / 100.0)
                        stringResource(R.string.sticker_mint_opaque_hint, price)
                    }
                }
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, seed = 7)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = label,
                    onValueChange = { if (!working && it.length <= 16) label = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (label.isEmpty()) Text(stringResource(R.string.sticker_mint_label_hint), style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                        inner()
                    },
                )
            }
            if (working) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.sticker_mint_extracting), style = MaterialTheme.typography.bodySmall, color = colors.processText)
                }
            }
            errorText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f), enabled = !working)
                SheetButton(
                    text = stringResource(R.string.sticker_mint_confirm),
                    onClick = {
                        val cfg = mintConfig ?: return@SheetButton
                        if (working || label.isBlank()) return@SheetButton
                        working = true
                        errorText = null
                        scope.launch {
                            try {
                                val record = container.customStickerStore.mintFromAttachment(
                                    context = context,
                                    image = image,
                                    label = label,
                                    mediaApi = container.mediaApi,
                                    config = cfg,
                                    onExtracted = { model, cost ->
                                        container.tokenLedgerStore.appendImage(
                                            ImageUsageEntry(
                                                id = "sticker-${System.currentTimeMillis()}",
                                                model = model,
                                                source = "sticker",
                                                referenceCount = 1,
                                                transparent = true,
                                                estimatedCostFen = cost,
                                                createdAt = System.currentTimeMillis(),
                                            ),
                                        )
                                    },
                                )
                                onDone(Res.get(R.string.sticker_mint_done, record.label))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                errorText = Res.get(R.string.sticker_mint_failed, error.userMessage())
                            } finally {
                                working = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    primary = true,
                    enabled = !working && label.isNotBlank() && mintConfig != null,
                )
            }
        }
    }
}

/**
 * 一键「夹进本周手账周刊」邮戳卡弹窗（可选短图注与「同时设为本周封面」）。
 */
@Composable
internal fun ClipToZineDialog(
    image: Attachment,
    defaultCaption: String = "",
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = remember(context) { (context.applicationContext as App).container }
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val preview = rememberAttachmentImage(image, 400)
    var caption by rememberSaveable(image.name) { mutableStateOf(defaultCaption.take(24)) }
    val zine by container.zineStore.flow.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val weekId = remember(today) { ZineCompiler.weekWindow(today).id }
    val issue = zine.issues.firstOrNull { it.id == weekId }
    val finalized = rememberIssueFinalized(issue)
    val coverLocked = finalized || issue?.coverLockedByUser == true
    var asCover by rememberSaveable(weekId, coverLocked) { mutableStateOf(false) }
    val requestCover = asCover && !coverLocked
    var working by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    JournalDialog(
        onDismissRequest = { if (!working) onDismiss() },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.zine_clip_title), style = MaterialTheme.typography.titleMedium)
            if (finalized && !working) {
                Text(stringResource(R.string.zine_issue_finalized))
                SheetButton(stringResource(R.string.action_ok), onDismiss, Modifier.fillMaxWidth())
                return@Column
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(SketchShapes.Small)
                        .background(colors.fieldBackground)
                        .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, wobble = 0.4f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (preview != null) {
                        Image(
                            bitmap = preview,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp, seed = 9)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = caption,
                        onValueChange = { if (!working && it.length <= 24) caption = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (caption.isEmpty()) Text(stringResource(R.string.zine_clip_caption_hint), style = MaterialTheme.typography.bodySmall, color = colors.placeholder)
                            inner()
                        },
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = requestCover, enabled = !working && !coverLocked,
                        role = Role.Switch, onValueChange = { asCover = it })
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(if (coverLocked) R.string.zine_cover_manual_hint else R.string.zine_clip_as_cover),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                AppSwitch(checked = requestCover, onCheckedChange = null, enabled = !coverLocked && !working)
            }
            errorText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.dangerText) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f), enabled = !working)
                SheetButton(
                    text = stringResource(R.string.zine_clip_confirm),
                    onClick = {
                        if (working) return@SheetButton
                        working = true
                        errorText = null
                        scope.launch {
                            try {
                                val anchor = java.time.ZonedDateTime.now()
                                val weatherLabel = runCatching {
                                    val place = container.rewardStore.read().settings.place ?: return@runCatching ""
                                    container.weatherApi.forecast(place, anchor)?.let { wx ->
                                        "${ZineCompiler.weatherLabel(wx.kind)} ${wx.temperature}°"
                                    }.orEmpty()
                                }.getOrDefault("")
                                container.zineStore.clipImageToWeek(
                                    context = context,
                                    image = image,
                                    caption = caption,
                                    weather = weatherLabel,
                                    setAsCover = requestCover,
                                    anchor = anchor.toLocalDate(),
                                )
                                val week = ZineCompiler.weekWindow(anchor.toLocalDate())
                                val coverSet = requestCover && container.zineStore.read().issues.none {
                                    it.id == week.id && it.isCoverLocked()
                                }
                                if (coverSet) container.zineGenerator.magazineCovers.onCoverChanged(week.id, scheduled = false)
                                onDone(Res.get(
                                    if (coverSet) R.string.inspiration_cover_done else R.string.inspiration_clip_done,
                                    week.dateRange,
                                ))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: ZineFinalizedException) {
                                errorText = resources.getString(R.string.zine_issue_finalized)
                            } catch (error: Exception) {
                                errorText = error.userMessage()
                            } finally {
                                working = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    primary = true,
                    enabled = !working,
                )
            }
        }
    }
}
