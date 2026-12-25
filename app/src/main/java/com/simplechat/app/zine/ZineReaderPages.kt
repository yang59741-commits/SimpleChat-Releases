package com.simplechat.app.zine

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.asLoadedImage
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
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

private data class ZineViewerTarget(
    val fileName: String,
    val title: String,
    val subtitle: String,
)

@Composable
internal fun ZineReaderPages(
    issue: ZineIssue,
    settings: ZineSettings,
    onUnseal: () -> Unit,
    onSealCapsule: () -> Unit,
    onBack: () -> Unit,
    onFinish: () -> Unit,
    stickyBoard: ZineStickyBoard = issue.stickyBoard,
    weeklyCost: ZineWeeklyCost? = null,
    weeklyCostLoading: Boolean = false,
    redrawing: Boolean = false,
    onRedrawCover: ((showNotice: (String) -> Unit) -> Unit)? = null,
    onOpenMemory: ((String) -> Unit)? = null,
    onChat: ((String, String) -> Unit)? = null,
    actions: @Composable () -> Unit = { Spacer(Modifier.size(44.dp)) },
    messages: @Composable () -> Unit = {},
    onSampleStart: (() -> Unit)? = null,
    finalized: Boolean = false,
    initialPage: Int = 0,
    openingFromPreview: Boolean = false,
) {
    val sample = onSampleStart != null
    val resources = LocalResources.current
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = initialPage.coerceIn(0, 4), pageCount = { 5 })
    var coverReady by remember(issue.id, issue.sealed) { mutableStateOf(false) }
    LaunchedEffect(pagerState, issue.id, issue.sealed, openingFromPreview) {
        if (issue.sealed || openingFromPreview) return@LaunchedEffect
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
    var confirmCover by remember(issue.id, finalized, issue.coverLockedByUser) { mutableStateOf(false) }
    if (confirmCover && onRedrawCover != null) {
        AppConfirmDialog(
            title = stringResource(R.string.zine_cover_redraw),
            message = stringResource(R.string.zine_cover_redraw_confirm),
            confirmText = stringResource(R.string.zine_cover_redraw),
            onDismiss = { confirmCover = false },
            onConfirm = {
                confirmCover = false
                onRedrawCover { notice = it }
            },
        )
    }
    var paperDipTrigger by remember { mutableIntStateOf(0) }

    var showMemorySection by remember(issue.id) { mutableStateOf(false) }
    fun turnPage(page: Int) {
        if (issue.sealed && page != 0) notice = resources.getString(R.string.zr_unseal)
        else scope.launch { pagerState.animateScrollToPage(page) }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2600)
            notice = null
        }
    }

    BackHandler(enabled = !openingFromPreview) {
        if (viewerTarget != null) viewerTarget = null else onBack()
    }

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
            if (!finalized) {
                val bookmarkLabels = listOf(
                    stringResource(R.string.zine_tab_cover),
                    stringResource(R.string.zine_tab_stamps),
                    stringResource(R.string.zine_tab_memories),
                    stringResource(if (issue.voiceClips.isEmpty()) R.string.zine_tab_cost else R.string.zine_tab_voice),
                    stringResource(R.string.zine_tab_letter),
                )
                ZineBookmarkTabs(
                    pagerState = pagerState,
                    labels = bookmarkLabels,
                    onSelectPage = ::turnPage,
                )
            }

            ZineReaderPaper(Modifier.weight(1f).fillMaxWidth()) {
                HorizontalPager(
                    state = pagerState,
                    // 预览翻开时先交付选中页，待翻页结束再预排印章和记忆，避免三页同时抢首帧。
                    beyondViewportPageCount = if (openingFromPreview) 0 else coverPageLimit ?: 1,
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
                            onRedrawCover = onRedrawCover?.let { { confirmCover = true } },
                            onOpenCoverPreview = { file ->
                                viewerTarget = ZineViewerTarget(file, issue.title, issue.coverCaption)
                            },
                        )
                        else -> ZineInteriorPage(
                            page = page,
                            issue = issue,
                            settings = settings,
                            stickyBoard = stickyBoard,
                            weeklyCost = weeklyCost,
                            weeklyCostLoading = weeklyCostLoading,
                            showMemorySection = showMemorySection,
                            animateSea = page == 2 && pagerState.settledPage == 2,
                            onOpenMemory = onOpenMemory,
                            onChat = onChat,
                            onInspectImage = { file, title, sub ->
                                viewerTarget = ZineViewerTarget(file, title, sub)
                            },
                            dipTrigger = paperDipTrigger,
                            onSampleStart = onSampleStart,
                            onSealCapsule = if (finalized) null else ({
                                haptic.performToggle(on = true)
                                paperDipTrigger++
                                onSealCapsule()
                                notice = if (sample) resources.getString(R.string.sample_zine_stamp)
                                else resources.getString(R.string.zine_capsule_sealed_toast, issue.vol)
                            }),
                        )
                    }
                }
                ZinePageCornerFold(
                    pagerState = pagerState,
                    onNextPage = ::turnPage,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
            if (!finalized) {
                ZineBottomPagerBar(
                    pagerState = pagerState,
                    onScrollToPage = ::turnPage,
                    onFinish = onFinish,
                    sample = sample,
                )
            }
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

@Composable
internal fun ZineInteriorPage(
    page: Int,
    issue: ZineIssue,
    settings: ZineSettings,
    stickyBoard: ZineStickyBoard = issue.stickyBoard,
    weeklyCost: ZineWeeklyCost? = issue.weeklyCost,
    weeklyCostLoading: Boolean = false,
    showMemorySection: Boolean = false,
    animateSea: Boolean = false,
    onOpenMemory: ((String) -> Unit)? = null,
    onChat: ((String, String) -> Unit)? = null,
    onInspectImage: (String, String, String) -> Unit = { _, _, _ -> },
    dipTrigger: Int = 0,
    onSampleStart: (() -> Unit)? = null,
    onSealCapsule: (() -> Unit)? = null,
) {
    when (page) {
        1 -> ZinePageStamps(
            issue = issue,
            settings = settings,
            sample = onSampleStart != null,
            onInspectImage = onInspectImage,
        )
        2 -> ZinePageTopicsMemories(
            issue = issue,
            showMemorySection = showMemorySection,
            onOpenMemory = onOpenMemory,
            onChat = onChat,
            animateSea = animateSea,
        )
        3 -> ZinePageVoice(
            issue = issue,
            stickyBoard = stickyBoard,
            weeklyCost = weeklyCost,
            weeklyCostLoading = weeklyCostLoading,
        )
        4 -> ZinePageLetter(
            issue = issue,
            settings = settings,
            dipTrigger = dipTrigger,
            onSampleStart = onSampleStart,
            onSealCapsule = onSealCapsule,
        )
    }
}

@Composable
private fun ZineReaderPaper(
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val zinePageColor = if (LocalIsDarkTheme.current) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val colors = LocalChatColors.current
    Box(modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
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
            content()
        }
    }
}
