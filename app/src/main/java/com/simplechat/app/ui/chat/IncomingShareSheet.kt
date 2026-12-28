package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.system.ShareOrigin
import com.simplechat.app.system.ShareQuickAction
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.theme.LocalChatColors

private val SharePreviewShape = RoundedCornerShape(12.dp)

/**
 * 外部「分享接入」与「系统划词即问」弹出的 V3 蜡笔手账快捷卡片：
 * - 支持一键选择目标（新对话 / 加入当前对话），避免意外污染正在进行的创作或扮演会话；
 * - 划词或纯文本分享提供一键「解释 / 翻译 / 总结」快捷发送胶囊，也可直接「填入输入框」继续编辑。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IncomingShareSheet(
    share: PreparedExternalShare,
    canAppendToCurrent: Boolean,
    defaultToNewChat: Boolean,
    submitting: Boolean,
    submitError: String?,
    onInsert: (startNewChat: Boolean) -> Unit,
    onQuickAsk: (action: ShareQuickAction, startNewChat: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    var startNewChat by remember(share.id, canAppendToCurrent, defaultToNewChat) {
        mutableStateOf(if (!canAppendToCurrent) true else defaultToNewChat)
    }

    val titleRes = if (share.origin == ShareOrigin.PROCESS_TEXT) {
        R.string.share_sheet_title_process_text
    } else {
        R.string.share_sheet_title_incoming
    }

    CrayonSheet(onDismiss = { if (!submitting) onDismiss() }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (share.origin == ShareOrigin.PROCESS_TEXT) AppIcons.NotePen else AppIcons.ExternalLink,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }

        Spacer(Modifier.size(10.dp))

        if (share.text.isNotBlank()) {
            Text(
                text = share.text.trim(),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                color = colors.processText,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SharePreviewShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }

        if (share.attachments.isNotEmpty()) {
            val imageCount = share.attachments.count { it.isImage }
            val fileCount = share.attachments.size - imageCount
            val summary = buildList {
                if (imageCount > 0) add(stringResource(R.string.share_attachments_images, imageCount))
                if (fileCount > 0) add(stringResource(R.string.share_attachments_files, fileCount))
            }.joinToString(stringResource(R.string.list_separator))
            Row(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SharePreviewShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (imageCount > 0 && fileCount == 0) AppIcons.Image else AppIcons.FileText,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (share.notes.isNotEmpty()) {
            Text(
                text = share.notes.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.dangerText,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (submitError != null) {
            Text(
                text = submitError,
                style = MaterialTheme.typography.bodySmall,
                color = colors.dangerText,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (canAppendToCurrent) {
            Spacer(Modifier.size(12.dp))
            val newLabel = stringResource(R.string.share_target_new_chat)
            val currentLabel = stringResource(R.string.share_target_current_chat)
            SegmentedSwitch(
                options = listOf(true, false),
                selected = startNewChat,
                enabled = !submitting,
                onSelect = { if (!submitting) startNewChat = it },
                label = { isNew -> if (isNew) newLabel else currentLabel },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (share.text.isNotBlank()) {
            Spacer(Modifier.size(12.dp))
            Text(
                text = stringResource(R.string.share_quick_actions_label),
                style = MaterialTheme.typography.labelMedium,
                color = colors.processText,
            )
            Spacer(Modifier.size(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.share_action_explain),
                    enabled = !submitting,
                    selected = false,
                    onClick = { onQuickAsk(ShareQuickAction.EXPLAIN, startNewChat) },
                )
                CapsuleButton(
                    text = stringResource(R.string.share_action_translate),
                    enabled = !submitting,
                    selected = false,
                    onClick = { onQuickAsk(ShareQuickAction.TRANSLATE, startNewChat) },
                )
                CapsuleButton(
                    text = stringResource(R.string.share_action_summarize),
                    enabled = !submitting,
                    selected = false,
                    onClick = { onQuickAsk(ShareQuickAction.SUMMARIZE, startNewChat) },
                )
            }
        }

        Spacer(Modifier.size(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(
                text = stringResource(R.string.share_action_fill_input),
                primary = true,
                enabled = !submitting,
                onClick = { onInsert(startNewChat) },
                modifier = Modifier.fillMaxWidth(),
            )
            SheetButton(
                text = stringResource(R.string.action_cancel),
                enabled = !submitting,
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
