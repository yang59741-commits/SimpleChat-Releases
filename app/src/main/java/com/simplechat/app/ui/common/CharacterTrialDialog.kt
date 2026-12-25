package com.simplechat.app.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CharacterTrialEntry(enabled: Boolean, estimate: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    SettingsCard {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AppIcons.Brush, null, Modifier.size(20.dp), tint = scheme.primary)
                Text(stringResource(R.string.character_trial_title), style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(R.string.character_trial_hint), style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(estimate, style = MaterialTheme.typography.bodySmall, color = scheme.onSurface)
                CapsuleButton(stringResource(R.string.character_trial_draw), onClick = onClick,
                    selected = enabled, enabled = enabled)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CharacterTrialDialog(
    image: ImageBitmap,
    remaining: Int,
    total: Int,
    totalPrice: String?,
    estimate: String,
    replacements: Int,
    uniformActive: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    onApplyAll: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shortScreen = LocalWindowInfo.current.containerSize.height <= with(LocalDensity.current) { 680.dp.roundToPx() }
    val previewSize = when {
        shortScreen && LocalDensity.current.fontScale >= 1.2f -> 128.dp
        shortScreen -> 166.dp
        else -> 210.dp
    }
    // 样图和中断前已画好的素材只保留在本次会话里，点到蒙层不应直接丢弃。
    JournalDialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.character_trial_title), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, fontWeight = FontWeight.Bold)
            if (uniformActive) Text(stringResource(R.string.character_trial_uniform),
                style = MaterialTheme.typography.bodySmall, color = colors.warningText)
            if (total - remaining > 1) Text(stringResource(R.string.character_trial_partial, total - remaining - 1),
                style = MaterialTheme.typography.bodySmall, color = colors.warningText)
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.fu_slot_avatar_day),
                contentScale = ContentScale.Fit,
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = previewSize).fillMaxWidth()
                    .aspectRatio(1f).hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, SketchShapes.CardNeat)
                    .crayonBorder(SketchShapes.CardNeat, colors.softLine, width = 1.2.dp, seed = 26)
                    .padding(7.dp),
            )
            Text(stringResource(R.string.character_trial_reuse), style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface)
            // 追加付费的操作和对应张数、费用一起滚动，避免在小屏上只看到按钮。
            Column(
                Modifier.fillMaxWidth().background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, colors.outline, width = 1.dp).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(stringResource(R.string.character_trial_set, total),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                if (totalPrice != null) Text(stringResource(R.string.character_trial_total, totalPrice),
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                Text(stringResource(R.string.character_trial_more, total - remaining, remaining),
                    style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                Text(estimate, style = MaterialTheme.typography.bodyMedium, color = scheme.primary)
                if (replacements > 0) Text(stringResource(R.string.character_draw_replace, replacements),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Box(Modifier.align(Alignment.End).background(colors.card, SketchShapes.PillNeat)
                    .crayonBorder(SketchShapes.PillNeat, colors.softLine, width = 1.2.dp)) {
                    JournalDialogAction(stringResource(R.string.character_trial_apply_all), onClick = onApplyAll,
                        icon = AppIcons.Brush)
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.compact_discard), onClick = onDismiss)
            JournalDialogAction(stringResource(R.string.character_trial_apply), onClick = onApply, primary = true)
        }
    }
}
