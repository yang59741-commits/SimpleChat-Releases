package com.simplechat.app.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.ImportFailure
import com.simplechat.app.data.ImportMode
import com.simplechat.app.data.Res
import com.simplechat.app.data.archive.ArchiveEncryption
import com.simplechat.app.data.labelRes
import com.simplechat.app.data.userMessage
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** File pickers must stay registered even when the data page is outside AnimatedContent. */
internal class SettingsTransfer(
    val busy: Boolean,
    val renderPage: @Composable () -> Unit,
    val renderDialog: @Composable (SettingsDialog.Transfer) -> Unit,
)

@Composable
internal fun rememberSettingsTransfer(
    dialogState: MutableState<SettingsDialog?>,
    scope: CoroutineScope,
): SettingsTransfer {
    val context = LocalContext.current
    val repository = (context.applicationContext as App).container.chatRepository
    var dialog by dialogState
    var importFailures by remember { mutableStateOf(emptyList<ImportFailure>()) }
    var dataMessage by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<File?>(null) }
    var dataError by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf(false) }
    var archivePassword by remember { mutableStateOf<CharArray?>(null) }
    var protectedExport by rememberSaveable { mutableStateOf(false) }
    var includeUsage by rememberSaveable { mutableStateOf(false) }
    val backupPrefs = remember(context) { context.getSharedPreferences("backup_transfer", android.content.Context.MODE_PRIVATE) }
    var lastBackup by remember { mutableLongStateOf(backupPrefs.getLong("lastFullBackup", 0L)) }
    DisposableEffect(Unit) {
        onDispose {
            archivePassword?.fill('\u0000')
            pendingImport?.delete()
        }
    }
    fun discardPendingImport() {
        val file = pendingImport
        pendingImport = null
        archivePassword?.fill('\u0000')
        archivePassword = null
        dialog = null
        file?.delete()
    }
    // 导入进度：null = 没在导入；0..1 = 解析进度（拷贝阶段是 indeterminate）
    val importProgress = remember { MutableStateFlow<Float?>(null) }
    val importPercent by importProgress.collectAsState()
    // 读文件 / 开包阶段：没有可用进度，界面给循环进度条 + 「读取中」
    var importReading by remember { mutableStateOf(false) }

    // ── 文件读写：导出 / 导入 ─────────────────────────────

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            exportBusy = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        repository.exportBackup(out) { p -> importProgress.value = p }
                    } ?: error(Res.get(R.string.error_write_failed))
                }
            }
            importProgress.value = null
            exportBusy = false
            dataError = outcome.isFailure
            dataMessage = outcome.fold(
                onSuccess = { Res.get(R.string.export_done) },
                onFailure = { Res.get(R.string.export_failed, it.userMessage()) },
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            /*
             * **流式**落到缓存文件，不再整包读进内存。
             *
             * 实测一份 228MB 的 DeepSeek 导出包：`readBytes()` 会直接 OOM，
             * 或者卡到用户以为"点了没反应"。这里改成按块拷贝 —— 内存占用是常量，
             * 之后 `ZipFile` 直接按中央目录读这个文件。
             */
            importReading = true
            importFailures = emptyList()
            dataMessage = null
            var staged: File? = null
            try {
                val file = withContext(Dispatchers.IO) {
                    val target = File.createTempFile("import-", ".bak", context.cacheDir)
                    staged = target
                    val job = currentCoroutineContext()
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                job.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                            }
                        }
                    } ?: error(Res.get(R.string.import_read_failed))
                    if (target.length() == 0L) error(Res.get(R.string.import_read_failed))
                    target
                }
                val encrypted = withContext(Dispatchers.IO) { ArchiveEncryption.isEncrypted(file) }
                importProgress.value = null
                pendingImport = file
                staged = null
                dialog = if (encrypted) SettingsDialog.ArchivePassword else SettingsDialog.ImportMode
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dataError = true
                dataMessage = Res.get(R.string.error_import_failed, e.userMessage())
            } finally {
                importReading = false
                withContext(NonCancellable + Dispatchers.IO) { staged?.delete() }
            }
        }
    }

    fun startExport() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        dataMessage = null
        exportLauncher.launch("Fu chat-$stamp.json")
    }

    /*
     * ZIP 归档：同一份备份 + 每个会话一份 Markdown 文稿。
     *
     * 与 JSON 导出并列而不是替换：JSON 好读好 diff，ZIP 好传好归档
     * （一个大文件里既有可导入的数据，也有能直接看的文稿）。
     */
    val archiveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        val password = archivePassword
        archivePassword = null
        if (uri == null) password?.fill('\u0000')
        if (uri == null) return@rememberLauncherForActivityResult
        if (protectedExport && password == null) {
            dataError = true
            dataMessage = Res.get(R.string.backup_password_required)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            exportBusy = true
            try {
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error(Res.get(R.string.error_write_failed))
                    out.use { repository.exportArchive(it, password, includeUsage) { p -> importProgress.value = p } }
                }
                lastBackup = System.currentTimeMillis()
                backupPrefs.edit().putLong("lastFullBackup", lastBackup).apply()
                dataError = false
                dataMessage = Res.get(R.string.export_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dataError = true
                dataMessage = Res.get(R.string.export_failed, e.userMessage())
            } finally {
                password?.fill('\u0000')
                exportBusy = false
                importProgress.value = null
            }
        }
    }

    fun startArchiveExport(password: CharArray?, usage: Boolean) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        dataMessage = null
        archivePassword = password
        protectedExport = password != null
        includeUsage = usage
        archiveLauncher.launch("Fu chat-$stamp." + if (protectedExport) "scbackup" else "zip")
    }

    return SettingsTransfer(
        busy = importPercent != null || importReading || exportBusy,
        renderPage = {
            DataPage(
                message = dataMessage,
                messageIsError = dataError,
                exporting = exportBusy,
                lastBackup = lastBackup,
                hasFailures = importFailures.isNotEmpty(),
                onShowFailures = { dialog = SettingsDialog.ImportFailures },
                progress = importPercent,
                reading = importReading,
                onExport = { startExport() },
                onExportArchive = { dialog = SettingsDialog.ArchiveOptions },
                onImport = {
                    // 全放行：Chatbox 的备份是 .zip，有的设备报的 MIME 还很不标准。
                    // 真正的判定放在解析那一步，认不出来会给出明确原因。
                    importLauncher.launch(arrayOf("*/*"))
                },
                onDeleteAll = { dialog = SettingsDialog.DeleteAll },
            )
        },
        renderDialog = { activeDialog ->
            when (activeDialog) {
                SettingsDialog.DeleteAll -> AppConfirmDialog(
                    title = stringResource(R.string.settings_delete_all_title),
                    message = stringResource(R.string.settings_delete_all_body),
                    confirmText = stringResource(R.string.settings_delete_all_confirm),
                    destructive = true,
                    onDismiss = { dialog = null },
                    onConfirm = {
                        dialog = null
                        scope.launch {
                            val outcome = runCatching { repository.deleteAllConversations() }
                            dataMessage = outcome.fold(
                                onSuccess = { Res.get(R.string.settings_delete_all_done) },
                                onFailure = { Res.get(R.string.error_delete_failed, it.userMessage()) },
                            )
                        }
                    },
                )

                SettingsDialog.ImportFailures -> CrayonSheet(onDismiss = { dialog = null }) {
                    Text(
                        text = stringResource(R.string.import_failure_details),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 360.dp)) {
                        items(importFailures) { failure ->
                            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                                Text(
                                    text = failure.title?.takeIf(String::isNotBlank) ?: failure.reference
                                        ?: stringResource(R.string.import_failure_unknown),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(failure.reason.labelRes()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    SheetButton(
                        text = stringResource(R.string.action_close),
                        onClick = { dialog = null },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SettingsDialog.ArchiveOptions -> ArchiveOptionsDialog(false, { dialog = null }) { password, usage ->
                    dialog = null
                    startArchiveExport(password, usage)
                }
                SettingsDialog.ArchivePassword -> ArchiveOptionsDialog(true, ::discardPendingImport) { password, _ ->
                    archivePassword = password
                    dialog = SettingsDialog.ImportMode
                }
                SettingsDialog.ImportMode -> ChoiceDialog(
                    title = stringResource(R.string.import_mode_title),
                    options = listOf(
                        ImportMode.MERGE to stringResource(R.string.import_mode_merge),
                        ImportMode.REPLACE_SAME to stringResource(R.string.import_mode_replace_same),
                        ImportMode.RENAME to stringResource(R.string.import_mode_rename),
                    ),
                    selected = null,
                    onDismiss = ::discardPendingImport,
                    onSelect = { mode -> dialog = SettingsDialog.CheckImport(mode) },
                )
                is SettingsDialog.CheckImport -> ImportPreviewDialog(
                    mode = activeDialog.mode,
                    load = { progress ->
                        val file = pendingImport ?: error(Res.get(R.string.import_read_failed))
                        repository.previewImport(file, context.cacheDir, activeDialog.mode, archivePassword, progress)
                    },
                    onChangeMode = { dialog = SettingsDialog.ImportMode },
                    onDismiss = ::discardPendingImport,
                    onError = { error ->
                        discardPendingImport()
                        dataError = true
                        dataMessage = Res.get(R.string.error_import_failed, error.userMessage())
                    },
                    onConfirm = {
                        if (dialog != activeDialog) return@ImportPreviewDialog
                        val file = pendingImport ?: return@ImportPreviewDialog
                        dialog = null
                        scope.launch {
                            pendingImport = null
                            val password = archivePassword
                            archivePassword = null
                            dataMessage = Res.get(R.string.import_working)
                            dataError = false
                            importReading = true
                            try {
                                val (report, summary) = repository.importExternal(file, context.cacheDir, activeDialog.mode, password) { p ->
                                    if (p > 0f) importProgress.value = p.coerceIn(0f, 1f)
                                }
                                importFailures = report.failures
                                dataError = report.hasLoss
                                dataMessage = summary
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                dataError = true
                                dataMessage = Res.get(R.string.error_import_failed, error.userMessage())
                            } finally {
                                password?.fill('\u0000')
                                importProgress.value = null
                                importReading = false
                                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
                            }
                        }
                    },
                )

            }
        },
    )
}
