package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun CompactionSection(
    compaction: CompactionEntity?,
    compacting: Boolean,
    compactPreview: String,
    onCompact: () -> Unit,
    onCancelCompact: () -> Unit,
    onClearCompaction: () -> Unit,
    onUpdateSummary: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    var editing by remember(compaction?.id, compaction?.updatedAt) { mutableStateOf(false) }
    var draft by remember(compaction?.id) { mutableStateOf(compaction?.summary.orEmpty()) }

    PanelSectionTitle(text = stringResource(R.string.compact_title), modifier = Modifier.guideAnchor(GuideTarget.Summary))

    Spacer(Modifier.size(6.dp))

    Text(
        text = stringResource(R.string.compact_note),
        style = MaterialTheme.typography.labelSmall,
        color = colors.placeholder,
    )

    Spacer(Modifier.size(12.dp))

    when {
        // ── 正在压缩 ─────────────────────────────────────
        compacting -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.compact_running),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.sayText,
                    modifier = Modifier.weight(1f),
                )
                CapsuleButton(text = stringResource(R.string.action_cancel), onClick = onCancelCompact)
            }
            if (compactPreview.isNotBlank()) {
                Spacer(Modifier.size(8.dp))
                ReadOnlyBox(text = compactPreview, maxHeight = 160.dp)
            }
        }

        // ── 已有摘要 ─────────────────────────────────────
        compaction != null -> {
            Text(
                text = stringResource(R.string.compact_summarized),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
            Spacer(Modifier.size(8.dp))

            if (editing) {
                if (compaction.segments.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.compact_edit_sections),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warningText,
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, PanelFieldShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 260.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.size(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = {
                            draft = compaction.summary
                            editing = false
                        },
                    )
                    Spacer(Modifier.size(8.dp))
                    CapsuleButton(
                        text = stringResource(R.string.action_save),
                        selected = true,
                        onClick = {
                            onUpdateSummary(draft)
                            editing = false
                        },
                    )
                }
            } else {
                ReadOnlyBox(text = compaction.summary, maxHeight = 200.dp)
                if (compaction.segments.size > 1) RecapPages(compaction)
                Spacer(Modifier.size(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.action_edit),
                        leadingIcon = AppIcons.Edit,
                        onClick = {
                            draft = compaction.summary
                            editing = true
                        },
                    )
                    CapsuleButton(
                        text = stringResource(R.string.compact_redo),
                        leadingIcon = AppIcons.Refresh,
                        onClick = onCompact,
                    )
                    CapsuleButton(
                        text = stringResource(R.string.compact_discard),
                        leadingIcon = AppIcons.Close,
                        onClick = onClearCompaction,
                    )
                }
            }
        }

        // ── 尚未压缩 ─────────────────────────────────────
        else -> {
            CapsuleButton(
                text = stringResource(R.string.compact_start),
                leadingIcon = AppIcons.Collapse,
                /*
                 * ⚠️ 这里**不要** `selected = true`。
                 *
                 * `selected` 的语义是"这个选项当前是开着的"，而这个分支的前提恰恰是
                 * **还没压缩** —— 顶着一个选中态等于告诉用户"已经压过了"。
                 * 之前它的底色是淡蓝、不扎眼；换成别的主题色之后一眼就是错的。
                 *
                 * 这一屏只有它一个按钮、下面还跟着说明，本来就是视觉重心，
                 * 不需要再借选中态来强调。
                 */
                onClick = onCompact,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = stringResource(R.string.compact_desc),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
        }
    }
}

@Composable
private fun RecapPages(record: CompactionEntity) {
    val pages = record.segments
    var selected by remember(record.id, record.updatedAt, pages.size) { mutableStateOf<Int?>(null) }
    Spacer(Modifier.size(8.dp))
    CapsuleButton(
        text = if (selected == null) stringResource(R.string.compact_sections, pages.size)
            else stringResource(R.string.md_collapse),
        onClick = { selected = if (selected == null) pages.lastIndex else null },
    )
    selected?.let { index ->
        Spacer(Modifier.size(6.dp))
        androidx.compose.runtime.key(index) { ReadOnlyBox(pages[index].text, maxHeight = 180.dp) }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            CapsuleButton(
                text = stringResource(R.string.compact_section_previous),
                enabled = index > 0, onClick = { selected = index - 1 },
            )
            Text(text = "${index + 1} / ${pages.size}", style = MaterialTheme.typography.labelMedium)
            CapsuleButton(
                text = stringResource(R.string.compact_section_next),
                enabled = index < pages.lastIndex, onClick = { selected = index + 1 },
            )
        }
    }
}

@Composable
private fun ReadOnlyBox(text: String, maxHeight: androidx.compose.ui.unit.Dp) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.fieldBackground, PanelFieldShape)
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
    }
}
