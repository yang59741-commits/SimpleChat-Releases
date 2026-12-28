package com.simplechat.app.ui.chat

import com.simplechat.app.chat.withoutAssistantCitations
import com.simplechat.app.stickers.StickerPart
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.zine.ZineExcerptSource
import com.simplechat.app.zine.ZineStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val stickyColors = listOf(Color(0xFFFFDD89), Color(0xFFFFB9C7), Color(0xFFAFD6F8), Color(0xFFAFE0B9))
private const val MaxExcerpt = 2000
private const val MaxAnnotation = 160
private const val ExcerptSticker = "excerpt-sticker"

/** 选区显示可读名称，完整选中的贴纸保留原 ID，避免重名的自制贴纸被替换。 */
internal fun UiMessage.journalExcerptText(): AnnotatedString {
    val raw = withoutAssistantCitations(visibleStickerText())
    if (!AlieStickers.mayContainSticker(raw)) return AnnotatedString(raw)
    val assistant = if (role == MessageRole.ASSISTANT) AlieStickers.parse(raw, singleTrailing = true) else null
    return buildAnnotatedString {
        fun sticker(item: AlieSticker) {
            val start = length
            append("[表情：${item.label}]")
            addStringAnnotation(ExcerptSticker, item.token, start, length)
        }
        for (part in assistant?.parts ?: AlieStickers.inlineParts(raw, unavailable = "")) when (part) {
            is StickerPart.Text -> append(part.value)
            is StickerPart.Art -> sticker(part.sticker)
        }
        assistant?.trailing?.firstOrNull()?.let {
            if (length > 0) append("\n")
            sticker(it)
        }
    }
}

internal fun AnnotatedString.selectedExcerpt(range: TextRange): String {
    val start = if (range.collapsed) 0 else range.min
    val end = if (range.collapsed) length else range.max
    val tags = getStringAnnotations(ExcerptSticker, start, end)
    if (tags.isEmpty()) return text.substring(start, end).trim()
    return buildString {
        var cursor = start
        for (tag in tags) {
            if (tag.start < start || tag.end > end) continue
            append(text, cursor, tag.start)
            append(tag.item)
            cursor = tag.end
        }
        append(text, cursor, end)
    }.trim()
}

internal suspend fun ZineStore.clipChatExcerpt(
    conversationId: String,
    conversationTitle: String,
    message: UiMessage,
    text: String,
    note: String,
    color: Int,
) = withContext(Dispatchers.IO) {
    val source = if (conversationId.isBlank()) null else ZineExcerptSource(
        conversationId = conversationId,
        conversationTitle = conversationTitle,
        messageId = message.id,
        variantIndex = message.variantIndex,
        role = message.role.name.lowercase(),
        createdAt = message.createdAt,
    )
    clipExcerpt(text, note, color, source = source)
}

@Composable
internal fun JournalExcerptDialog(
    text: AnnotatedString,
    onDismiss: () -> Unit,
    onSave: suspend (String, String, Int) -> Unit,
) {
    // 只保存选区，避免把长回复写进 Activity 的状态 Bundle。
    var start by rememberSaveable(text) { mutableIntStateOf(0) }
    var end by rememberSaveable(text) { mutableIntStateOf(0) }
    var note by rememberSaveable(text) { mutableStateOf("") }
    var color by rememberSaveable(text) { mutableIntStateOf(0) }
    val value = remember(text, start, end) { TextFieldValue(text, TextRange(start, end)) }
    val excerpt = remember(value) { text.selectedExcerpt(value.selection) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun save() {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                onSave(excerpt, note.trim(), color)
            } catch (_: IOException) {
                failed = true
            } catch (_: SecurityException) {
                failed = true
            } catch (_: IllegalArgumentException) {
                failed = true
            } finally {
                saving = false
            }
            if (!failed) onDismiss()
        }
    }
    JournalDialog(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.focus_clip_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.focus_clip_hint), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = value,
                onValueChange = {
                    // 转去写批注时输入框会折叠选区，保留片段直到显式切回全文。
                    if (!it.selection.collapsed) {
                        start = it.selection.start
                        end = it.selection.end
                    }
                },
                enabled = !saving,
                readOnly = true,
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 8,
                isError = excerpt.length > MaxExcerpt,
                supportingText = {
                    Text(stringResource(
                        if (value.selection.collapsed) R.string.focus_entire else R.string.focus_selection,
                        excerpt.length, MaxExcerpt,
                    ))
                },
            )
            if (!value.selection.collapsed) {
                TextButton(enabled = !saving, onClick = { start = 0; end = 0 }) {
                    Text(stringResource(R.string.focus_use_all))
                }
            }
            OutlinedTextField(
                value = note,
                enabled = !saving,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.focus_note)) },
                maxLines = 3,
                isError = note.length > MaxAnnotation,
                supportingText = { Text("${note.length} / $MaxAnnotation") },
            )
            val labels = stringArrayResource(R.array.focus_colors)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                stickyColors.forEachIndexed { index, shade ->
                    IconToggleButton(enabled = !saving, checked = color == index, onCheckedChange = { color = index }) {
                        Box(Modifier.size(32.dp).background(shade, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.Check,
                                labels[index],
                                tint = if (color == index) Color(0xFF332921) else Color.Transparent,
                            )
                        }
                    }
                }
            }
            if (failed) {
                Text(stringResource(R.string.journal_clip_failed), color = MaterialTheme.colorScheme.error)
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss, enabled = !saving)
                JournalDialogAction(
                    text = stringResource(R.string.focus_clip_title),
                    onClick = ::save,
                    primary = true,
                    enabled = !saving && excerpt.length in 1..MaxExcerpt && note.length <= MaxAnnotation,
                )
            }
        }
    }
}
