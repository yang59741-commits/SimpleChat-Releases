package com.simplechat.app.zine

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.ui.common.asLoadedImage
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// 从封面开始预排时限制最远页，避免印章页刚露出就继续构建语音页。跳页和连续滑动不受限。
internal fun zineCoverPageLimit(coverReady: Boolean, settledPage: Int, targetPage: Int, position: Float): Int? =
    when {
        settledPage != 0 || targetPage > 1 || position > 1f -> null
        coverReady -> 2
        else -> 1
    }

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

private data class ZineViewerTarget(
    val fileName: String,
    val title: String,
    val subtitle: String,
)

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
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val zineState by container.zineStore.flow.collectAsStateWithLifecycle()
    val genProgress by container.zineGenerator.progress.collectAsStateWithLifecycle()
    val original = zineState.issues.firstOrNull { it.id == issueId } ?: run {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val forDisplay = if (original.stickyBoard == ZineStickyBoard()) {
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
    val settings = zineState.settings
    var more by remember { mutableStateOf(false) }
    var edit by remember(privateCheckIns) { mutableStateOf(false) }
    var showLocks by remember(issue.id) { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var rebind by remember { mutableStateOf(false) }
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
        message = if (delete) issue.title else issue.title + "\n\n" + stringResource(R.string.zine_sticky_manual_notice),
        confirmText = stringResource(if (delete) R.string.action_delete else R.string.zr_rebind),
        destructive = delete,
        onDismiss = { delete = false; rebind = false },
        onConfirm = {
            if (delete) { delete = false; container.zineStore.deleteIssue(issue.id) }
            else { rebind = false; container.zineGenerator.generate(java.time.LocalDate.parse(issue.weekStartIso)) }
        },
    )
    ZineReaderPages(
        issue = issue,
        settings = settings,
        redrawing = genProgress.coverRedrawingIssueId == issue.id,
        onUnseal = { container.zineStore.unsealIssue(issue.id) },
        onSealCapsule = { container.zineStore.sealCapsule(issue.id) },
        onRedrawCover = { showNotice ->
            container.zineGenerator.redrawCover(issue.id) { ok, err ->
                val message = if (ok) {
                    context.getString(R.string.zine_cover_redrawn)
                } else {
                    err ?: context.getString(R.string.zine_cover_redraw_failed)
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
                    AppMenuItem(stringResource(R.string.zr_edit), AppIcons.Edit) { more = false; edit = true }
                    AppMenuItem(stringResource(R.string.zine_locks), AppIcons.Pin) { more = false; showLocks = true }
                    AppMenuItem(stringResource(R.string.zr_rebind), AppIcons.Refresh) { more = false; rebind = true }
                    AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash) { more = false; delete = true }
                }
            }
        },
        messages = {
            if (issue.editorialSource == ZineEditorialSource.LOCAL_FALLBACK) {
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
            genProgress.errorMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        },
    )
}

@Composable
internal fun ZineReaderPages(
    issue: ZineIssue,
    settings: ZineSettings,
    onUnseal: () -> Unit,
    onSealCapsule: () -> Unit,
    onBack: () -> Unit,
    onFinish: () -> Unit,
    stickyBoard: ZineStickyBoard = issue.stickyBoard,
    redrawing: Boolean = false,
    onRedrawCover: ((showNotice: (String) -> Unit) -> Unit)? = null,
    onOpenMemory: ((String) -> Unit)? = null,
    onChat: ((String, String) -> Unit)? = null,
    actions: @Composable () -> Unit = { Spacer(Modifier.size(44.dp)) },
    messages: @Composable () -> Unit = {},
    onSampleStart: (() -> Unit)? = null,
) {
    val sample = onSampleStart != null
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 5 })
    var coverReady by remember(issue.id, issue.sealed) { mutableStateOf(false) }
    LaunchedEffect(pagerState, issue.id, issue.sealed) {
        if (issue.sealed) return@LaunchedEffect
        // 先交付封面。若读者已经起手翻页，避开这次手势再准备记忆页。
        withFrameNanos { }
        snapshotFlow { pagerState.isScrollInProgress }.first { scrolling -> !scrolling }
        coverReady = true
    }
    val coverPageLimit by remember(pagerState, issue.id, issue.sealed) {
        derivedStateOf {
            zineCoverPageLimit(
                coverReady = coverReady,
                settledPage = pagerState.settledPage,
                targetPage = pagerState.targetPage,
                position = pagerState.currentPage + pagerState.currentPageOffsetFraction,
            )
        }
    }

    var viewerTarget by remember(issue.id, issue.days, issue.polaroids, LocalMedicationPrivacy.current) {
        mutableStateOf<ZineViewerTarget?>(null)
    }
    var notice by remember { mutableStateOf<String?>(null) }
    var paperDipTrigger by remember { mutableIntStateOf(0) }

    var showMemorySection by remember(issue.id) { mutableStateOf(false) }
    fun turnPage(page: Int) {
        if (issue.sealed && page != 0) notice = context.getString(R.string.zr_unseal)
        else scope.launch { pagerState.animateScrollToPage(page) }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2600)
            notice = null
        }
    }

    BackHandler {
        if (viewerTarget != null) viewerTarget = null else onBack()
    }

    val bookmarkLabels = listOf(
        stringResource(R.string.zine_tab_cover),
        stringResource(R.string.zine_tab_stamps),
        stringResource(R.string.zine_tab_memories),
        stringResource(R.string.zine_tab_voice),
        stringResource(R.string.zine_tab_letter),
    )

    val zinePageColor = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ── 顶栏：返回 · 期号/日期 · 导出长图 ─────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconCircleButton(
                    icon = AppIcons.ChevronLeft,
                    contentDescription = stringResource(R.string.action_back),
                    onClick = onBack,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.zine_reader_vol, issue.vol),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                    )
                    Text(
                        text = issue.dateRange,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                actions()
            }

            messages()
            // ── 5 等分书签页签条（隔离 currentPage 读取，避免翻页重组整页） ──
            ZineBookmarkTabs(
                pagerState = pagerState,
                labels = bookmarkLabels,
                onSelectPage = ::turnPage,
            )

            // ── 叠页书本舞台 ─────────────────────────────────────
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                // 底部两张微斜纸页，营造实体手账本厚度
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(x = 4.dp, y = 5.dp)
                        .rotate(1.0f)
                        .background(colors.fieldBackground, ZineCardShape)
                        .border(1.dp, colors.outline, ZineCardShape),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(x = 2.dp, y = 2.5.dp)
                        .rotate(-0.6f)
                        .background(colors.pageBackground, ZineCardShape)
                        .border(1.dp, colors.outline, ZineCardShape),
                )

                // 主翻页卡片
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .hardShadow(ZineCardShape, offsetX = 2.5.dp, offsetY = 3.5.dp)
                        .clip(ZineCardShape)
                        .background(zinePageColor, ZineCardShape)
                        .border(1.1.dp, colors.outline, ZineCardShape),
                ) {
                    // 左侧虚线装订孔装饰
                    Canvas(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(12.dp)
                            .align(Alignment.CenterStart),
                    ) {
                        var py = 14f
                        while (py < size.height - 14f) {
                            drawRoundRect(
                                color = colors.outline.copy(alpha = 0.65f),
                                topLeft = Offset(3f, py),
                                size = androidx.compose.ui.geometry.Size(5f, 8f),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.5f, 2.5f),
                            )
                            py += 26f
                        }
                        drawLine(
                            color = colors.outline.copy(alpha = 0.6f),
                            start = Offset(size.width - 1f, 0f),
                            end = Offset(size.width - 1f, size.height),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                        )
                    }

                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = coverPageLimit ?: 1,
                        userScrollEnabled = !issue.sealed,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        val limit = coverPageLimit
                        if (limit != null && page > limit) {
                            Spacer(Modifier.fillMaxSize())
                            return@HorizontalPager
                        }
                        when (page) {
                            0 -> ZinePageCover(
                                issue = issue,
                                onOpenPage = { page -> showMemorySection = false; turnPage(page) },
                                onOpenMemories = { if (!issue.sealed) showMemorySection = true; turnPage(2) },
                                redrawing = redrawing,
                                sample = sample,
                                onUnseal = {
                                    haptic.performToggle(on = true)
                                    onUnseal()
                                },
                                onRedrawCover = onRedrawCover?.let { redraw -> { redraw { notice = it } } },
                                onOpenCoverPreview = { file ->
                                    viewerTarget = ZineViewerTarget(file, issue.title, issue.coverCaption)
                                },
                            )
                            1 -> ZinePageStamps(
                                issue = issue,
                                settings = settings,
                                sample = sample,
                                onInspectImage = { file, title, sub ->
                                    viewerTarget = ZineViewerTarget(file, title, sub)
                                },
                            )
                            2 -> ZinePageTopicsMemories(
                                issue = issue,
                                showMemorySection = showMemorySection,
                                onOpenMemory = onOpenMemory,
                                onChat = onChat,
                                animateSea = pagerState.settledPage == 2,
                            )
                            3 -> ZinePageVoice(issue = issue, stickyBoard = stickyBoard)
                            else -> ZinePageLetter(
                                issue = issue,
                                settings = settings,
                                dipTrigger = paperDipTrigger,
                                onSampleStart = onSampleStart,
                                onSealCapsule = {
                                    haptic.performToggle(on = true)
                                    paperDipTrigger++
                                    onSealCapsule()
                                    notice = if (sample) context.getString(R.string.sample_zine_stamp)
                                    else context.getString(R.string.zine_capsule_sealed_toast, issue.vol)
                                },
                            )
                        }
                    }

                    // 右下角页角折耳（点一下翻到下一页；独立作用域读 currentPage）
                    ZinePageCornerFold(
                        pagerState = pagerState,
                        onNextPage = ::turnPage,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }

            // ── 底部翻页控制条（独立作用域读 currentPage） ──────────
            ZineBottomPagerBar(
                pagerState = pagerState,
                onScrollToPage = ::turnPage,
                onFinish = onFinish,
                sample = sample,
            )
        }

        // 顶部浮层 Toast
        AnimatedVisibility(
            visible = notice != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 60.dp),
        ) {
            Box(
                modifier = Modifier
                    .hardShadow(ZinePillShape, offsetX = 2.dp, offsetY = 2.dp)
                    .background(MaterialTheme.colorScheme.onBackground, ZinePillShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = notice.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.pageBackground,
                )
            }
        }
    }

    // 统一暖深纸底全屏看图
    viewerTarget?.let { target ->
        val fullImage = if (sample) sampleImage(target.fileName).asLoadedImage()
        else rememberZineImageState(target.fileName, maxEdge = 1920)
        JournalImageViewer(
            title = target.title,
            subtitle = target.subtitle.takeIf { it.isNotBlank() },
            onDismiss = { viewerTarget = null },
        ) {
            Picture(fullImage, target.title)
        }
    }
}
