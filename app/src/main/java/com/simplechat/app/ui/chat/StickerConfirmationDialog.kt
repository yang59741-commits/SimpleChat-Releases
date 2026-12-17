package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.media.PendingImageProposal
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun StickerConfirmationDialog(
    proposal: PendingImageProposal,
    submitting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val motion = rememberMotionEnabled()
    val fade = remember(proposal.id, motion) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(fade) { if (motion) fade.animateTo(1f, tween(180)) }
    JournalDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        modifier = Modifier.graphicsLayer { alpha = fade.value },
    ) {
        val colors = LocalChatColors.current
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(AppIcons.Sticker, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.chat_sticker_confirm_title), style = MaterialTheme.typography.titleMedium)
        }
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val description = proposal.stickerLabel.ifBlank { proposal.sketchNote }
            if (description.isNotBlank()) {
                Text(description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
            }
            val action = proposal.userPrompt.trim()
            if (action.isNotEmpty() && action != description) {
                Text(action.take(240), style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                stringResource(R.string.chat_sticker_confirm_body, proposal.references.size),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = if (proposal.estimatedCostFen < 0) stringResource(R.string.chat_sticker_charge_unknown)
                    else stringResource(R.string.chat_sticker_charge_estimate, proposal.estimatedCostFen / 100.0),
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            JournalDialogAction(stringResource(R.string.chat_sticker_cancel), onClick = onDismiss, enabled = !submitting)
            JournalDialogAction(
                text = stringResource(R.string.chat_sticker_confirm),
                onClick = onConfirm,
                primary = true,
                enabled = !submitting,
            )
        }
    }
}
