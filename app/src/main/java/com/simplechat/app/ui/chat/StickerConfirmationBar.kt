package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.media.PendingImageProposal
import com.simplechat.app.media.StickerDesign
import com.simplechat.app.media.StickerDrawing
import com.simplechat.app.media.withDrawing
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

@Composable
internal fun StickerConfirmationBar(
    proposal: PendingImageProposal,
    editorFocusRequester: FocusRequester,
    submitting: Boolean,
    onAdjust: (StickerDrawing) -> Unit,
    onConfirm: (PendingImageProposal) -> Unit,
    onDismiss: () -> Unit,
    guideReady: Boolean = false,
) {
    val store = (LocalContext.current.applicationContext as App).container.stickerTemplates
    var failed by remember(proposal.id) { mutableStateOf(false) }
    val templates by remember(store, proposal.id) {
        store.flow.catch { failed = true }
    }.collectAsStateWithLifecycle(initialValue = null)
    val active = templates?.active
    var editing by remember(proposal.id) { mutableStateOf(false) }
    val chatView = LocalView.current
    var restoreKeyboard by remember(proposal.id, editorFocusRequester) { mutableStateOf(false) }
    val chosen = proposal.stickerPlan?.adjustment
    var initial by remember(proposal.id, active, chosen != null) { mutableStateOf<StickerDrawing?>(null) }
    LaunchedEffect(proposal.id, templates != null, active, chosen != null) {
        if (templates == null || chosen != null) return@LaunchedEffect
        failed = false
        try {
            initial = StickerDrawing(active?.let { store.load(it) } ?: StickerDesign(), template = active)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val drawing = chosen ?: initial
    val templateChanged = templates?.let { chosen?.templateChanged(it.items) } == true
    val ready = drawing?.takeIf { it.template == null || (templates != null && !templateChanged) }
    val prepared = remember(proposal, ready) {
        ready?.let { try { Result.success(proposal.withDrawing(it)) } catch (error: AppTextException) { Result.failure(error) } }
    }
    val preview = prepared?.getOrNull()
    val error = prepared?.exceptionOrNull() as? AppTextException
    if (editing) {
        StickerTuningDialog(
            proposal, drawing ?: StickerDrawing(), templates?.items.orEmpty(),
            guideReady = guideReady,
            onDismiss = { editing = false },
            onApply = { onAdjust(it); editing = false },
        )
    } else if (restoreKeyboard) {
        // 微调有独立窗口。主窗口重新取得焦点后，再把输入连接交还给原会话的草稿。
        val window = LocalWindowInfo.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(editorFocusRequester) {
            snapshotFlow { window.isWindowFocused }.first { it }
            if (editorFocusRequester.requestFocus()) {
                withFrameNanos { }
                keyboard?.show()
            }
            restoreKeyboard = false
        }
    }
    val motion = rememberMotionEnabled()
    val fade = remember(proposal.id, motion) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(fade) { if (motion) fade.animateTo(1f, tween(180)) }
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.CardNeat
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .graphicsLayer { alpha = fade.value }
            .background(colors.card, shape)
            .crayonBorder(shape, color = scheme.primary.copy(alpha = 0.55f), width = 1.4.dp, seed = 47)
            .heightIn(max = 240.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.size(28.dp).background(scheme.primary.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Sticker, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(17.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.chat_sticker_confirm_title, proposal.stickerLabel),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                    Text(
                        text = if (preview == null || preview.estimatedCostFen < 0) stringResource(R.string.chat_sticker_charge_unknown)
                            else stringResource(R.string.chat_sticker_charge_estimate, preview.estimatedCostFen / 100.0),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.processText,
                    )
                }
                Text(
                    text = when {
                        templateChanged -> stringResource(R.string.sticker_tune_template_changed)
                        error != null -> error.text.resolve()
                        failed && preview == null -> stringResource(R.string.sticker_templates_error)
                        preview == null -> stringResource(R.string.sticker_tune_loading)
                        preview.references.isEmpty() -> stringResource(R.string.chat_sticker_text_only)
                        else -> stringResource(R.string.chat_sticker_confirm_body, preview.references.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (templateChanged || error != null || (failed && preview == null)) colors.dangerText else scheme.onSurfaceVariant,
                )
                if (!templateChanged && (chosen != null || active != null)) Text(
                    text = if (chosen != null) stringResource(R.string.sticker_tune_changed)
                        else stringResource(R.string.sticker_tune_active, active?.name.orEmpty()),
                    style = MaterialTheme.typography.labelSmall, color = scheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            CapsuleButton(
                text = stringResource(R.string.sticker_tune),
                onClick = {
                    restoreKeyboard = ViewCompat.getRootWindowInsets(chatView)
                        ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                    editing = true
                },
                enabled = !submitting && ((drawing != null && templates != null) || failed),
                tintedPaper = true,
            )
            CapsuleButton(
                text = stringResource(R.string.chat_sticker_cancel),
                onClick = onDismiss,
                enabled = !submitting,
            )
            CapsuleButton(
                text = stringResource(R.string.chat_sticker_confirm),
                onClick = { preview?.let(onConfirm) },
                selected = true,
                enabled = !submitting && preview != null,
            )
        }
    }
}
