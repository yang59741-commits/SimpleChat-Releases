package com.simplechat.app.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ExportFormat { Json, Markdown, Text }

internal class ChatExportActions(
    val hint: String?,
    val markdown: (() -> Unit)?,
    val text: (() -> Unit)?,
    val json: (() -> Unit)?,
)

@Composable
internal fun rememberChatExportActions(vm: ChatViewModel, scope: CoroutineScope): ChatExportActions {
    val context = LocalContext.current
    var exportHint by remember { mutableStateOf<String?>(null) }

    /** 系统文件选择器返回后，按选中的格式写出当前会话。 */
    suspend fun exportTo(uri: Uri, format: ExportFormat) {
        val text = try {
            when (format) {
                ExportFormat.Markdown -> vm.exportCurrentConversationMarkdown()
                ExportFormat.Text -> vm.exportCurrentConversationText()
                ExportFormat.Json -> vm.exportCurrentConversation()
            }
        } catch (error: AppTextException) {
            exportHint = error.userMessage()
            return
        }
        if (text == null) {
            exportHint = Res.get(R.string.chat_export_empty)
            return
        }
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(text.toByteArray())
                } ?: error(Res.get(R.string.error_write_failed))
            }.isSuccess
        }
        exportHint = if (ok) Res.get(R.string.export_done) else Res.get(R.string.export_failed_short)
    }

    /** 导出文件名：会话标题去掉文件系统不认的字符。 */
    fun exportFileName(extension: String): String {
        val base = vm.conversationTitle()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            // 40 个字符足够放下绝大多数标题；截断后把悬空的左括号/空白收掉，
            // 免得出现「…（副本 .md」这种切一半的名字
            .take(40)
            .trim()
            .trimEnd('（', '(', '[', '<', ' ', '·', '-', '_')
            .ifBlank { "conversation" }
        return "$base.$extension"
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) scope.launch { exportTo(uri, ExportFormat.Json) }
    }

    val exportMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri != null) scope.launch { exportTo(uri, ExportFormat.Markdown) }
    }

    val exportTextLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) scope.launch { exportTo(uri, ExportFormat.Text) }
    }

    fun exportAction(launcher: ActivityResultLauncher<String>, extension: String): (() -> Unit)? {
        if (vm.currentConversationId == null) return null
        return {
            exportHint = null
            launcher.launch(exportFileName(extension))
        }
    }

    return ChatExportActions(
        hint = exportHint,
        markdown = exportAction(exportMarkdownLauncher, "md"),
        text = exportAction(exportTextLauncher, "txt"),
        json = exportAction(exportJsonLauncher, "json"),
    )
}
