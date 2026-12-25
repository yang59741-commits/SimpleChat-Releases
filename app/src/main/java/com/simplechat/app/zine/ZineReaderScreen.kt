package com.simplechat.app.zine

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.balance.deepSeekBalanceAliases
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// 新刊即使当周没有便签也已保存评语，只有缺少快照的旧刊需要本地回填。
internal fun ZineIssue.withLegacyStickyBoard(
    notes: List<StickyNote>,
    zone: ZoneId = ZoneId.systemDefault(),
): ZineIssue {
    if (stickyBoard != ZineStickyBoard()) return this
    val start = runCatching { LocalDate.parse(weekStartIso) }.getOrNull() ?: return this
    val window = ZineCompiler.weekWindow(start, zone)
    return copy(stickyBoard = ZineCompiler.collectStickyBoardSnapshot(
        notes, window.startEpochMs, window.endEpochMs, zone,
    ))
}

/**
 * 5 页可翻阅手账周刊阅读器（严格对齐 `design/weekly-zine-demo/app.js` 的 5 页结构与交互）。
 */
@Composable
fun ZineReaderScreen(
    issueId: String,
    onBack: () -> Unit,
    onExportPoster: (String) -> Unit,
    onOpenIssue: (String) -> Unit = {},
    onChat: ((String, String) -> Unit)? = null,
    onOpenMemory: (memoryId: String) -> Unit = {},
    initialPage: Int = 0,
    openingFromPreview: Boolean = false,
    preparing: Boolean = false,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = remember(context) { (context.applicationContext as App).container }
    val zineState by container.zineStore.flow.collectAsStateWithLifecycle()
    val genProgress by container.zineGenerator.progress.collectAsStateWithLifecycle()
    val original = zineState.issues.firstOrNull { it.id == issueId } ?: run {
        if (!preparing) LaunchedEffect(Unit) { onBack() }
        return
    }
    val finalized = rememberIssueFinalized(original)
    // 浮起预览不算拆封，真正进入定稿阅读器后才记为已读。
    if (preparing && !finalized) return
    if (!preparing) LaunchedEffect(original.id, finalized, original.sealed) {
        if (finalized && original.sealed) container.zineStore.unsealIssue(original.id)
    }
    val forDisplay = if (!finalized && original.stickyBoard == ZineStickyBoard()) {
        val notes by container.stickyNoteStore.flow.collectAsStateWithLifecycle()
        LaunchedEffect(container) {
            try {
                container.stickyNoteStore.read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("ZineReader", "Sticky notes unavailable", error)
            }
        }
        val zone = ZoneId.systemDefault()
        remember(original, notes.notes, zone) { original.withLegacyStickyBoard(notes.notes, zone) }
    } else original
    val privateCheckIns = LocalMedicationPrivacy.current
    val issue = remember(forDisplay, privateCheckIns, zineState.clippedPolaroids) {
        if (privateCheckIns) forDisplay.checkInCopy(zineState.clippedPolaroids) else forDisplay
    }
    val showCostInsteadOfVoice = issue.voiceClips.isEmpty()
    var weeklyCost by remember(issue.id, issue.weeklyCost, showCostInsteadOfVoice, finalized) {
        mutableStateOf(if (showCostInsteadOfVoice) issue.weeklyCost else null)
    }
    var weeklyCostLoading by remember(issue.id, issue.weeklyCost, showCostInsteadOfVoice, finalized) {
        mutableStateOf(!finalized && showCostInsteadOfVoice && shouldReloadWeeklyCost(issue))
    }
    LaunchedEffect(
        issue.id, issue.weekStartIso, issue.weekEndIso, issue.createdAt, showCostInsteadOfVoice,
        issue.weeklyCost, issue.coverFile, issue.magazineCoverFile, finalized,
    ) {
        if (finalized || !showCostInsteadOfVoice || !shouldReloadWeeklyCost(issue)) {
            weeklyCostLoading = false
            return@LaunchedEffect
        }
        weeklyCostLoading = true
        try {
            val live = ZineWeeklyCostCollector.loadForWeek(
                weekStartIso = issue.weekStartIso,
                balanceSnapshots = container.balanceSnapshots,
                tokenLedgerStore = container.tokenLedgerStore,
                database = container.database,
                deepSeekAliases = container.settingsStore.flow.first().deepSeekBalanceAliases(),
                snapshot = issue.weeklyCost,
            )
            weeklyCost = live
            val saved = issue.weeklyCost
            if (saved != null && (saved.deepSeekCny != live.deepSeekCny || saved.deepSeekUsd != live.deepSeekUsd)) {
                container.zineStore.updateWeeklyCost(issue, live)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("ZineReader", "Weekly cost unavailable", error)
            weeklyCost = issue.weeklyCost ?: ZineWeeklyCost()
        } finally {
            weeklyCostLoading = false
        }
    }
    val settings = zineState.settings
    var more by remember { mutableStateOf(false) }
    var edit by remember(privateCheckIns, finalized) { mutableStateOf(false) }
    var showLocks by remember(issue.id, finalized) { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var rebind by remember(finalized) { mutableStateOf(false) }
    var redrawMagazine by remember(issue.id, finalized, privateCheckIns) { mutableStateOf(false) }
    val canRedrawMagazine = if (!finalized && issue.magazineCoverFile != null && issue.checkInCover() != null) {
        val available by remember(container) {
            container.mediaConfigStore.flow.map { it.hasMagazineCoverChannel }.catch { emit(false) }
        }.collectAsStateWithLifecycle(initialValue = false)
        available
    } else false
    if (redrawMagazine && canRedrawMagazine) MagazineRedrawDialog(issue) { redrawMagazine = false }
    val editions = remember(zineState.issues) { zineState.issues.sortedBy { it.weekStartIso } }
    val index = editions.indexOfFirst { it.id == issue.id }
    if (showLocks) ZineLocksDialog(
        issue = issue,
        onChange = { fields, cover -> container.zineStore.setIssueLocks(issue.id, fields, cover) },
        onDismiss = { showLocks = false },
    )
    if (edit) ZineEditorialDialog(issue, original, container.zineStore) { edit = false }
    if (delete || rebind) AppConfirmDialog(
        title = stringResource(if (delete) R.string.zr_delete else R.string.zr_rebind),
        message = if (delete) issue.title else issue.title + "\n\n" +
            stringResource(R.string.zine_generate_confirm_message) + "\n\n" +
            stringResource(R.string.zine_sticky_manual_notice),
        confirmText = stringResource(if (delete) R.string.action_delete else R.string.zr_rebind),
        destructive = delete,
        onDismiss = { delete = false; rebind = false },
        onConfirm = {
            if (delete) { delete = false; container.zineStore.deleteIssue(issue.id) }
            else { rebind = false; container.zineGenerator.generate(java.time.LocalDate.parse(issue.weekStartIso)) }
        },
    )
    ZineReaderPages(
        issue = if (finalized && issue.sealed) issue.copy(sealed = false) else issue,
        finalized = finalized,
        initialPage = initialPage,
        openingFromPreview = openingFromPreview,
        settings = settings,
        weeklyCost = weeklyCost,
        weeklyCostLoading = weeklyCostLoading,
        redrawing = !finalized && genProgress.coverRedrawingIssueId == issue.id,
        onUnseal = { container.zineStore.unsealIssue(issue.id) },
        onSealCapsule = { container.zineStore.sealCapsule(issue.id) },
        onRedrawCover = if (finalized) null else { showNotice ->
            container.zineGenerator.redrawCover(issue.id) { ok, err ->
                val message = if (ok) {
                    resources.getString(R.string.zine_cover_redrawn)
                } else {
                    err ?: resources.getString(R.string.zine_cover_redraw_failed)
                }
                showNotice(message)
            }
        },
        onBack = onBack,
        onChat = onChat,
        onOpenMemory = onOpenMemory,
        onFinish = { onExportPoster(issue.id) },
        actions = {
            IconCircleButton(
                icon = AppIcons.Download,
                contentDescription = stringResource(R.string.zine_export_poster),
                onClick = { onExportPoster(issue.id) },
            )
            Box {
                IconCircleButton(icon = AppIcons.More, contentDescription = stringResource(R.string.imagegen_history_actions), onClick = { more = true })
                AppMenu(expanded = more, onDismissRequest = { more = false }) {
                    editions.getOrNull(index - 1)?.let { prev ->
                        AppMenuItem(stringResource(R.string.zr_prev), AppIcons.ChevronLeft) { more = false; onOpenIssue(prev.id) }
                    }
                    editions.getOrNull(index + 1)?.let { next ->
                        AppMenuItem(stringResource(R.string.zr_next), AppIcons.ChevronRight) { more = false; onOpenIssue(next.id) }
                    }
                    if (!finalized) {
                        AppMenuItem(stringResource(R.string.zr_edit), AppIcons.Edit) { more = false; edit = true }
                        AppMenuItem(stringResource(R.string.zine_locks), AppIcons.Pin) { more = false; showLocks = true }
                        if (canRedrawMagazine) {
                            AppMenuItem(stringResource(R.string.zine_magazine_redraw), AppIcons.Brush) {
                                more = false
                                redrawMagazine = true
                            }
                        }
                        AppMenuItem(stringResource(R.string.zr_rebind), AppIcons.Refresh) { more = false; rebind = true }
                    }
                    AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash) { more = false; delete = true }
                }
            }
        },
        messages = {
            if (!finalized && issue.editorialSource == ZineEditorialSource.LOCAL_FALLBACK) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (issue.pendingCloudRetry) R.string.zr_retry else R.string.zr_local), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    if (issue.lockedFields.size == ZineEditorialField.entries.size) {
                        Text(stringResource(R.string.zine_text_locked), style = MaterialTheme.typography.bodySmall)
                    } else {
                        SheetButton(text = stringResource(R.string.zr_polish), enabled = !genProgress.isRunning,
                            onClick = { container.zineGenerator.polishIssue(issue.id) })
                    }
                }
            }
            if (!finalized) genProgress.errorMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
    )
}
