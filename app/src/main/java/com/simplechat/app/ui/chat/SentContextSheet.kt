package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun SentContextButton(context: SentContext?) {
    Spacer(Modifier.size(8.dp))
    if (context == null) {
        Text(
            stringResource(R.string.sent_context_empty),
            style = MaterialTheme.typography.bodySmall, color = LocalChatColors.current.processText,
        )
        return
    }
    var open by remember(context) { mutableStateOf(false) }
    SheetButton(
        text = if (context.originalFileCount > 0) {
            stringResource(R.string.sent_original_open, context.messageCount, context.imageCount, context.originalFileCount)
        } else stringResource(R.string.sent_context_open, context.messageCount, context.imageCount),
        onClick = { open = true },
        modifier = Modifier.fillMaxWidth(),
    )
    if (open) SentContextSheet(context) { open = false }
}

@Composable
private fun SentContextSheet(context: SentContext, onDismiss: () -> Unit) {
    val colors = LocalChatColors.current
    val type = MaterialTheme.typography
    val primary = colors.sayText
    CrayonSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.sent_context_title), style = type.titleMedium)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 560.dp).padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(context.model, style = type.titleSmall, color = primary)
                    Text(
                        stringResource(R.string.sent_context_counts, context.messageCount, context.imageCount, context.descriptionCount),
                        style = type.bodyMedium,
                    )
                    if (context.originalFileCount > 0) Text(
                        stringResource(R.string.sent_original_count_hint, context.originalFileCount),
                        style = type.bodySmall, color = colors.processText,
                    )
                    if (context.trimmed > 0) Text(
                        stringResource(R.string.sent_context_trimmed, context.trimmed),
                        style = type.bodySmall, color = colors.warningText,
                    )
                    Text(stringResource(R.string.sent_context_hint), style = type.bodySmall, color = colors.processText)
                }
            }
            context.summary?.let { summary ->
                item {
                    var expanded by remember { mutableStateOf(false) }
                    var expandable by remember { mutableStateOf(false) }
                    Column(
                        Modifier.fillMaxWidth().background(colors.fieldBackground, RoundedCornerShape(14.dp)).padding(12.dp),
                    ) {
                        Text(stringResource(R.string.sent_context_summary), style = type.labelLarge, color = primary)
                        Text(
                            summary, style = type.bodyMedium,
                            maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!expanded) expandable = it.hasVisualOverflow },
                        )
                        if (expandable) TextButton(onClick = { expanded = !expanded }) {
                            Text(stringResource(if (expanded) R.string.process_collapse else R.string.process_expand), color = primary)
                        }
                    }
                }
            }
            val offset = context.messageCount - context.messages.size
            if (offset > 0) item {
                Text(stringResource(R.string.sent_context_limit, context.messages.size), style = type.bodySmall, color = colors.processText)
            }
            itemsIndexed(context.messages) { index, message ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val role = stringResource(if (message.user) R.string.export_role_me else R.string.export_role_ai)
                    Text(
                        stringResource(R.string.sent_context_role, offset + index + 1, role),
                        style = type.labelLarge, color = if (message.user) primary else colors.processText,
                    )
                    if (message.excerpt.isNotBlank()) Text(message.excerpt, style = type.bodyMedium)
                    message.images.forEach { name ->
                        Text(
                            stringResource(R.string.sent_context_image, name),
                            style = type.bodySmall, color = primary,
                        )
                    }
                    message.originalFiles.forEach { name ->
                        Text(
                            if (name.isBlank()) stringResource(R.string.sent_original_unnamed)
                            else stringResource(R.string.sent_original_name, name),
                            style = type.bodySmall, color = primary,
                        )
                    }
                }
            }
        }
        SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.fillMaxWidth())
    }
}
