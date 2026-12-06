package com.simplechat.app.zine

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.StickerArt
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonPersimmonDark
import com.simplechat.app.ui.theme.CrayonPersimmonLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val zineState by container.zineStore.flow.collectAsStateWithLifecycle()
    val genProgress by container.zineGenerator.progress.collectAsStateWithLifecycle()
    val issue = zineState.issues.firstOrNull { it.id == issueId } ?: run {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val settings = zineState.settings
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 5 })

    var viewerTarget by remember { mutableStateOf<ZineViewerTarget?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var paperDipTrigger by remember { mutableIntStateOf(0) }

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
                IconCircleButton(
                    icon = AppIcons.Download,
                    contentDescription = stringResource(R.string.zine_export_poster),
                    onClick = { onExportPoster(issue.id) },
                )
            }

            // ── 5 等分书签页签条（隔离 currentPage 读取，避免翻页重组整页） ──
            ZineBookmarkTabs(
                pagerState = pagerState,
                labels = bookmarkLabels,
                onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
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
                        .background(colors.fieldBackground, SketchShapes.Card)
                        .border(1.2.dp, colors.outline, SketchShapes.Card),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(x = 2.dp, y = 2.5.dp)
                        .rotate(-0.6f)
                        .background(colors.pageBackground, SketchShapes.Card)
                        .border(1.2.dp, colors.outline, SketchShapes.Card),
                )

                // 主翻页卡片
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .hardShadow(SketchShapes.Card, offsetX = 4.dp, offsetY = 5.dp)
                        .clip(SketchShapes.Card)
                        .background(zinePageColor, SketchShapes.Card)
                        .crayonBorder(SketchShapes.Card, seed = 42),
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
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        when (page) {
                            0 -> ZinePageCover(
                                issue = issue,
                                settings = settings,
                                zineStore = container.zineStore,
                                redrawing = genProgress.coverRedrawingIssueId == issue.id,
                                onUnseal = {
                                    haptic.performToggle(on = true)
                                    container.zineStore.unsealIssue(issue.id)
                                },
                                onRedrawCover = {
                                    container.zineGenerator.redrawCover(issue.id) { ok, err ->
                                        notice = if (ok) {
                                            context.getString(R.string.zine_cover_redrawn)
                                        } else {
                                            err ?: context.getString(R.string.zine_cover_redraw_failed)
                                        }
                                    }
                                },
                                onOpenCoverPreview = { file ->
                                    viewerTarget = ZineViewerTarget(file, issue.title, issue.coverCaption)
                                },
                            )
                            1 -> ZinePageStamps(
                                issue = issue,
                                settings = settings,
                                zineStore = container.zineStore,
                                customPawFile = container.zineStore.pawFile(settings.customPawFile),
                                onInspectImage = { file, title, sub ->
                                    viewerTarget = ZineViewerTarget(file, title, sub)
                                },
                            )
                            2 -> ZinePageTopicsMemories(
                                issue = issue,
                                onTogglePinMemory = { memId, newPinned ->
                                    scope.launch {
                                        val persistedPinned = try {
                                            val before = container.memoryStore.read()
                                            if (before.entries.none { it.id == memId }) {
                                                null
                                            } else {
                                                container.memoryStore.setPinned(memId, newPinned)
                                                container.memoryStore.read().entries.firstOrNull { it.id == memId }?.pinned
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            null
                                        }
                                        if (persistedPinned != null) {
                                            haptic.performToggle(on = persistedPinned)
                                            container.zineStore.syncMemoryPinned(memId, persistedPinned)
                                        } else {
                                            notice = context.getString(R.string.memory_op_failed)
                                        }
                                    }
                                },
                            )
                            3 -> ZinePageVoice(issue = issue)
                            else -> ZinePageLetter(
                                issue = issue,
                                settings = settings,
                                zineStore = container.zineStore,
                                dipTrigger = paperDipTrigger,
                                onSealCapsule = {
                                    haptic.performToggle(on = true)
                                    paperDipTrigger++
                                    container.zineStore.sealCapsule(issue.id)
                                    notice = context.getString(R.string.zine_capsule_sealed_toast, issue.vol)
                                },
                            )
                        }
                    }

                    // 右下角页角折耳（点一下翻到下一页；独立作用域读 currentPage）
                    ZinePageCornerFold(
                        pagerState = pagerState,
                        onNextPage = { next -> scope.launch { pagerState.animateScrollToPage(next) } },
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }

            // ── 底部翻页控制条（独立作用域读 currentPage） ──────────
            ZineBottomPagerBar(
                pagerState = pagerState,
                onScrollToPage = { page -> scope.launch { pagerState.animateScrollToPage(page) } },
                onExportPoster = { onExportPoster(issue.id) },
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
                    .hardShadow(SketchShapes.Pill)
                    .background(MaterialTheme.colorScheme.onBackground, SketchShapes.Pill)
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
        val fullImage = rememberZineImage(target.fileName, maxEdge = 1920)
        JournalImageViewer(
            title = target.title,
            subtitle = target.subtitle.takeIf { it.isNotBlank() },
            onDismiss = { viewerTarget = null },
        ) { scale ->
            if (fullImage != null) {
                Image(
                    bitmap = fullImage,
                    contentDescription = target.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale },
                )
            }
        }
    }
}

@Composable
private fun ZineBookmarkTabs(
    pagerState: PagerState,
    labels: List<String>,
    onSelectPage: (Int) -> Unit,
) {
    val colors = LocalChatColors.current
    val currentPage = pagerState.currentPage
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        labels.forEachIndexed { idx, label ->
            val selected = currentPage == idx
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) colors.capsuleSelected else colors.fieldBackground)
                    .border(
                        1.3.dp,
                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        RoundedCornerShape(10.dp),
                    )
                    .clickable { onSelectPage(idx) }
                    .padding(vertical = 5.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ZinePageCornerFold(
    pagerState: PagerState,
    onNextPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val currentPage = pagerState.currentPage
    if (currentPage >= 4) return
    Box(
        modifier = modifier
            .size(34.dp)
            .clickable { onNextPage((currentPage + 1).coerceAtMost(4)) },
        contentAlignment = Alignment.BottomEnd,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val fold = Path().apply {
                moveTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(fold, color = colors.fieldBackground)
            drawLine(
                color = colors.outline,
                start = Offset(size.width, 0f),
                end = Offset(0f, size.height),
                strokeWidth = 1.4.dp.toPx(),
            )
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 6.dp, bottom = 3.dp),
        )
    }
}

@Composable
private fun ZineBottomPagerBar(
    pagerState: PagerState,
    onScrollToPage: (Int) -> Unit,
    onExportPoster: () -> Unit,
) {
    val colors = LocalChatColors.current
    val currentPage = pagerState.currentPage
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val canPrev = currentPage > 0
        Box(
            modifier = Modifier
                .crayonPressable(
                    shape = SketchShapes.Pill,
                    background = if (canPrev) colors.card else colors.fieldBackground,
                    onClick = { onScrollToPage((currentPage - 1).coerceAtLeast(0)) },
                    borderWidth = 1.4.dp,
                    seed = 7,
                    enabled = canPrev,
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
            Text(
                text = stringResource(R.string.zine_prev_page),
                style = MaterialTheme.typography.labelLarge,
                color = if (canPrev) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            )
        }

        // 页码点指示器
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(5) { idx ->
                val active = idx == currentPage
                Box(
                    modifier = Modifier
                        .height(8.dp)
                        .width(if (active) 22.dp else 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (active) MaterialTheme.colorScheme.primary else colors.outline),
                )
            }
        }

        if (currentPage < 4) {
            Box(
                modifier = Modifier
                    .crayonPressable(
                        shape = SketchShapes.Pill,
                        background = MaterialTheme.colorScheme.primary,
                        onClick = { onScrollToPage((currentPage + 1).coerceAtMost(4)) },
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_next_page),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .crayonPressable(
                        shape = SketchShapes.Pill,
                        background = MaterialTheme.colorScheme.primary,
                        onClick = onExportPoster,
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 13.dp, vertical = 7.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_export_poster_short),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZinePageCover(
    issue: ZineIssue,
    settings: ZineSettings,
    zineStore: ZineStore,
    redrawing: Boolean,
    onUnseal: () -> Unit,
    onRedrawCover: () -> Unit,
    onOpenCoverPreview: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val coverImage = rememberZineImage(issue.coverFile, maxEdge = 1200)
    var tearing by remember(issue.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val tearProgress = remember(issue.id) { Animatable(0f) }

    fun triggerUnseal() {
        if (tearing) return
        tearing = true
        scope.launch {
            tearProgress.animateTo(1f, tween(520))
            onUnseal()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
    ) {
        // Masthead + Postmark
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = String.format(Locale.US, "WEEKLY ZINE · VOL.%02d", issue.vol),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    ),
                    color = colors.sayText,
                )
                Text(
                    text = issue.dateRange,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            // Circular postmark
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .rotate(9f)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), CircleShape)
                    .border(1.6.dp, MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = issue.postmarkPlace.take(4),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Text(
                        text = issue.postmarkDate.takeLast(5),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 8.5.sp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        DashedDivider()

        // Washi-taped 4:3 cover frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp, bottom = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .hardShadow(SketchShapes.Card)
                    .clip(SketchShapes.Card)
                    .background(colors.fieldBackground)
                    .crayonBorder(SketchShapes.Card, seed = 17)
                    .clickable(enabled = !issue.sealed && issue.coverFile != null) {
                        issue.coverFile?.let(onOpenCoverPreview)
                    },
            ) {
                if (coverImage != null) {
                    Image(
                        bitmap = coverImage,
                        contentDescription = issue.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (issue.sealed || redrawing) Modifier.blur(10.dp) else Modifier),
                    )
                } else {
                    // Hand-drawn fallback cover when image gen disabled
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(colors.fieldBackground, colors.capsuleSelected),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(18.dp),
                        ) {
                            val coverSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)
                            ZineCutoutStamp(
                                animal = coverSeason,
                                tone = settings.stampTone,
                                size = 72.dp,
                                customStampFile = zineStore.seasonStampFile(settings, coverSeason),
                            )
                            Text(
                                text = issue.coverCaption.ifBlank { issue.dateRange },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                // 排线重画封面动效层
                if (redrawing) {
                    CoverHatchOverlay()
                }

                // 未拆封硫酸纸封腰
                if (issue.sealed) {
                    TracingPaperSealOverlay(
                        vol = issue.vol,
                        tearProgress = tearProgress.value,
                        isDark = isDark,
                        onTap = ::triggerUnseal,
                    )
                } else if (!redrawing) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xA8221A15), RoundedCornerShape(999.dp))
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.zine_cover_badge),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = Color(0xFFFFF8EC),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .background(Color(0xEBFFFCF4), RoundedCornerShape(999.dp))
                                .clickable(onClick = onRedrawCover)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = AppIcons.Refresh,
                                    contentDescription = null,
                                    tint = Color(0xFF3A2E2A),
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = stringResource(R.string.zine_cover_redraw),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                    ),
                                    color = Color(0xFF3A2E2A),
                                )
                            }
                        }
                    }
                }
            }

            // 两条倾斜手账胶带（Washi tape TL & TR）
            val tape1 = if (isDark) Color(0xDE544335) else Color(0xDCF2E0BD)
            val tape2 = if (isDark) Color(0xD2364D5C) else Color(0xD2D6EAF3)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 16.dp, y = (-7).dp)
                    .width(62.dp)
                    .height(15.dp)
                    .rotate(-9f)
                    .background(tape1)
                    .border(0.8.dp, colors.outline),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-18).dp, y = (-6).dp)
                    .width(54.dp)
                    .height(15.dp)
                    .rotate(11f)
                    .background(tape2)
                    .border(0.8.dp, colors.outline),
            )
        }

        // Title & Epigraph
        Text(
            text = issue.title,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .background(colors.fieldBackground, RoundedCornerShape(topEnd = 11.dp, bottomEnd = 11.dp)),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(52.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
            Text(
                text = issue.epigraph,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        // 4 Stat boxes
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CoverStatBox("${issue.stats.turns}", stringResource(R.string.zine_stat_turns), Modifier.weight(1f))
            CoverStatBox("+${issue.stats.newMemories}", stringResource(R.string.zine_stat_new_mem), Modifier.weight(1f))
            CoverStatBox("${issue.stats.medDone}/${issue.stats.medTotal}", stringResource(R.string.zine_badge_stat_stamps), Modifier.weight(1f))
            CoverStatBox("${issue.stats.voiceMinutes}m", stringResource(R.string.zine_stat_voice), Modifier.weight(1f))
        }

        // Mood hashtags ribbon
        if (issue.moods.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                issue.moods.forEach { mood ->
                    Box(
                        modifier = Modifier
                            .background(colors.capsuleSelected, RoundedCornerShape(999.dp))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "# $mood",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverStatBox(value: String, label: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .background(colors.card, RoundedCornerShape(11.dp))
            .border(1.1.dp, colors.outline, RoundedCornerShape(11.dp))
            .padding(vertical = 7.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            ),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun TracingPaperSealOverlay(
    vol: Int,
    tearProgress: Float,
    isDark: Boolean,
    onTap: () -> Unit,
) {
    val colors = LocalChatColors.current
    val wrapColor = if (isDark) Color(0xDC2D241E) else Color(0xD2FBF5EA)
    val seamColor = if (isDark) Color(0x9EE2D1B8) else Color(0x945E4A3A)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Upper and lower torn halves splitting apart
        Canvas(modifier = Modifier.fillMaxSize()) {
            val shift = tearProgress * size.height * 0.45f
            val alpha = (1f - tearProgress * 1.15f).coerceIn(0f, 1f)
            val midY = size.height * 0.5f

            val topPath = Path().apply {
                moveTo(0f, -shift)
                lineTo(size.width, -shift)
                lineTo(size.width, midY - shift)
                var x = size.width
                var up = true
                while (x > 0f) {
                    x = (x - 16f).coerceAtLeast(0f)
                    lineTo(x, midY - shift + if (up) -6f else 6f)
                    up = !up
                }
                close()
            }
            drawPath(topPath, color = wrapColor.copy(alpha = wrapColor.alpha * alpha))

            val botPath = Path().apply {
                moveTo(0f, midY + shift)
                var x = 0f
                var up = false
                while (x < size.width) {
                    x = (x + 16f).coerceAtMost(size.width)
                    lineTo(x, midY + shift + if (up) -6f else 6f)
                    up = !up
                }
                lineTo(size.width, size.height + shift)
                lineTo(0f, size.height + shift)
                close()
            }
            drawPath(botPath, color = wrapColor.copy(alpha = wrapColor.alpha * alpha))

            if (tearProgress < 0.25f) {
                drawLine(
                    color = seamColor.copy(alpha = (1f - tearProgress * 4f).coerceIn(0f, 1f)),
                    start = Offset(12f, midY),
                    end = Offset(size.width - 12f, midY),
                    strokeWidth = 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                )
            }
        }

        if (tearProgress < 0.35f) {
            Column(
                modifier = Modifier
                    .graphicsLayer {
                        val a = (1f - tearProgress * 3f).coerceIn(0f, 1f)
                        alpha = a
                        scaleX = 0.9f + a * 0.1f
                        scaleY = 0.9f + a * 0.1f
                    }
                    .hardShadow(SketchShapes.Card)
                    .background(colors.card.copy(alpha = 0.94f), SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, width = 1.6.dp, seed = 5)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_seal_title, vol),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.zine_seal_sub),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.zine_seal_cta),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CoverHatchOverlay(label: String = stringResource(R.string.zine_cover_drawing)) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "hatch")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "hatchPhase",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.card.copy(alpha = 0.86f)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val count = 12
            val step = (size.width + size.height) / count
            for (i in 0 until count) {
                val p = ((phase * 1.4f - i * 0.06f).coerceIn(0f, 1f))
                if (p <= 0f) continue
                val sx = i * step
                val sy = 0f
                val ex = sx - size.height
                val ey = size.height
                drawLine(
                    color = primary.copy(alpha = 0.35f),
                    start = Offset(sx, sy),
                    end = Offset(sx + (ex - sx) * p, sy + (ey - sy) * p),
                    strokeWidth = 3.5.dp.toPx(),
                )
            }
        }
        Box(
            modifier = Modifier
                .hardShadow(SketchShapes.Pill)
                .background(colors.card, SketchShapes.Pill)
                .crayonBorder(SketchShapes.Pill, width = 1.4.dp, seed = 19)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun ZinePageStamps(
    issue: ZineIssue,
    settings: ZineSettings,
    zineStore: ZineStore,
    customPawFile: java.io.File?,
    onInspectImage: (file: String, title: String, sub: String) -> Unit,
) {
    val colors = LocalChatColors.current
    val profile = rememberAssistantProfile()
    val issueSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ZineSectionHeader(
            title = stringResource(R.string.zine_badge_page2_stamps_title),
            minor = stringResource(R.string.zine_page2_stamps_minor, issue.stats.medDone, issue.stats.medTotal),
        )

        // 7-day cutout stamp strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.pageBackground, RoundedCornerShape(14.dp))
                .border(1.3.dp, colors.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 4.dp, vertical = 9.dp),
        ) {
            issue.days.take(7).forEachIndexed { idx, day ->
                val targetFile = day.rewardFile ?: day.photoFile
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = targetFile != null) {
                            targetFile?.let {
                                onInspectImage(
                                    it,
                                    day.rewardTitle.ifBlank { "${day.wd} ${day.date}" },
                                    listOf(day.time, day.weather, day.temp).filter { s -> s.isNotBlank() }.joinToString(" · "),
                                )
                            }
                        }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = day.wd,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (day.done) {
                        val animal = ZineStamps.pickAnimal(settings.stampMode, issueSeason, idx, settings.seasonOverride)
                        ZineCutoutStamp(
                            animal = animal,
                            tone = settings.stampTone,
                            size = 38.dp,
                            tiltDeg = ZineStamps.dayTilt(idx),
                            milestone = day.milestone,
                            customStampFile = zineStore.seasonStampFile(settings, animal),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .padding(2.dp)
                                .border(1.3.dp, colors.outline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("·", color = colors.placeholder)
                        }
                    }
                    Text(
                        text = if (day.done) day.time.ifBlank { "✓" } else "—",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    if (day.weather.isNotBlank()) {
                        Text(
                            text = "${day.weather}${day.temp}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Full-attendance paw medal card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.pageBackground, RoundedCornerShape(14.dp))
                .border(1.3.dp, colors.outline, RoundedCornerShape(14.dp))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ZineAttendanceStamp(
                done = issue.medSummary.done,
                total = issue.medSummary.total,
                tone = settings.stampTone,
                customPawFile = customPawFile,
                size = 92.dp,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AssistantAvatar(avatar = profile.avatar, size = 22.dp, contentDescription = profile.name)
                    Text(
                        text = stringResource(R.string.zine_badge_medal_by, profile.name),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.sayText,
                    )
                }
                Text(
                    text = issue.medSummary.headline,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold, lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (issue.medSummary.avgTime.isNotBlank()) {
                        stringResource(R.string.zine_paw_avg_time, issue.medSummary.avgTime)
                    } else {
                        stringResource(R.string.zine_paw_tap_hint)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Weather Polaroids grid
        if (issue.polaroids.isNotEmpty()) {
            ZineSectionHeader(
                title = stringResource(R.string.zine_page2_polaroids_title),
                minor = stringResource(R.string.zine_page2_polaroids_hint),
            )
            val rows = issue.polaroids.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEachIndexed { rIdx, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        pair.forEachIndexed { cIdx, pol ->
                            val rot = if ((rIdx * 2 + cIdx) % 2 == 0) -1.6f else 1.8f
                            PolaroidTile(
                                polaroid = pol,
                                rotationDeg = rot,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    pol.imageFile?.let {
                                        onInspectImage(it, pol.title, "${pol.day} ${pol.date} · ${pol.weather}")
                                    }
                                },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun PolaroidTile(
    polaroid: ZinePolaroid,
    rotationDeg: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val image = rememberZineImage(polaroid.imageFile, maxEdge = 640)
    val gold = if (isDark) Color(0xFFF0B85B) else Color(0xFFD9942A)

    Column(
        modifier = modifier
            .rotate(rotationDeg)
            .crayonPressable(
                shape = SketchShapes.Small,
                background = colors.card,
                onClick = onClick,
                borderWidth = 1.4.dp,
                seed = polaroid.date.hashCode(),
            )
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(7.dp))
                .background(colors.fieldBackground),
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = polaroid.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (polaroid.weather.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .background(Color(0xA81C1612), RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = polaroid.weather,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                        ),
                        color = Color(0xFFFFF8EC),
                    )
                }
            }
            if (polaroid.milestone) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .background(gold, RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "★",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 9.5.sp),
                        color = Color(0xFF2B211A),
                    )
                }
            }
        }
        Text(
            text = polaroid.title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            text = "${polaroid.day} · ${polaroid.date}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun ZinePageTopicsMemories(
    issue: ZineIssue,
    onTogglePinMemory: (memoryId: String, newPinned: Boolean) -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val barPalette = if (isDark) {
        listOf(CrayonPersimmonDark, CrayonSkyDark, CrayonMossDark, CrayonGrapeDark)
    } else {
        listOf(CrayonPersimmonLight, CrayonSkyLight, CrayonMossLight, CrayonGrapeLight)
    }
    var expandedTopic by remember(issue.id) { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZineSectionHeader(
            title = stringResource(R.string.zine_page3_topics_title),
            minor = stringResource(R.string.zine_page3_topics_hint),
        )

        if (issue.topics.isEmpty()) {
            Text(
                text = stringResource(R.string.zine_page3_topics_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            issue.topics.forEachIndexed { idx, topic ->
                val expanded = expandedTopic == idx
                val barColor = barPalette[idx % barPalette.size]
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (expanded) colors.card else colors.pageBackground)
                        .border(
                            1.3.dp,
                            if (expanded) MaterialTheme.colorScheme.primary else colors.outline,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { expandedTopic = if (expanded) -1 else idx }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "# ${topic.name}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(R.string.zine_topic_turns, topic.turns),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = colors.sayText,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.fieldBackground),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((topic.pct / 100f).coerceIn(0.18f, 1f))
                                .height(7.dp)
                                .background(barColor, RoundedCornerShape(999.dp)),
                        )
                    }
                    AnimatedVisibility(
                        visible = expanded && topic.quote.isNotBlank(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(modifier = Modifier.padding(top = 7.dp)) {
                            DashedDivider()
                            Text(
                                text = "${topic.date} · “${topic.quote}”",
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        ZineSectionHeader(
            title = stringResource(R.string.zine_page3_memories_title, issue.memories.size),
            minor = stringResource(R.string.zine_page3_memories_hint),
        )

        if (issue.memories.isEmpty()) {
            Text(
                text = stringResource(R.string.zine_page3_memories_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val memBg = if (isDark) Color(0xFF3A3142) else Color(0xFFECE3F5)
            val memInk = if (isDark) Color(0xFFC1ACE3) else Color(0xFF7D62A6)
            issue.memories.forEach { mem ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(memBg, RoundedCornerShape(13.dp))
                        .border(1.3.dp, memInk.copy(alpha = 0.45f), RoundedCornerShape(13.dp))
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "[${memoryCategoryLabel(mem.category)}] ${mem.topic}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = memInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { onTogglePinMemory(mem.id, !mem.pinned) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (mem.pinned) AppIcons.Pin else AppIcons.PinOff,
                                contentDescription = stringResource(R.string.zine_memory_pin_toggle),
                                tint = if (mem.pinned) MaterialTheme.colorScheme.primary else memInk.copy(alpha = 0.7f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = mem.content,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (mem.source.isNotBlank()) {
                        Text(
                            text = mem.source,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun resolveCustomZineSticker(stickerId: String): AlieSticker? {
    if (stickerId.isNotBlank()) {
        AlieStickers.byId[stickerId]?.takeIf { it.isCustom }?.let { return it }
    }
    return AlieStickers.all.firstOrNull { it.isCustom }
}

@Composable
private fun ZinePageVoice(issue: ZineIssue) {
    val customStickers by AlieStickers.customFlow.collectAsStateWithLifecycle()
    var playingId by remember(issue.id) { mutableStateOf<String?>(null) }
    var activeLineIdx by remember(issue.id) { mutableIntStateOf(0) }

    LaunchedEffect(playingId) {
        val clip = issue.voiceClips.firstOrNull { it.id == playingId } ?: return@LaunchedEffect
        val totalLines = maxOf(1, clip.lines.size)
        activeLineIdx = 0
        while (playingId == clip.id) {
            delay(1800)
            activeLineIdx = (activeLineIdx + 1) % totalLines
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZineSectionHeader(
            title = stringResource(R.string.zine_page4_voice_title),
            minor = stringResource(R.string.zine_page4_voice_minor, issue.stats.voiceMinutes),
        )

        if (issue.voiceClips.isEmpty()) {
            val emptySticker = remember(customStickers) { resolveCustomZineSticker("") }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (emptySticker != null) {
                    StickerArt(emptySticker, modifier = Modifier.size(84.dp), sizeHint = 84.dp)
                } else {
                    ZineNeutralEmblem(kind = ZineEmblemKind.VOICE, size = 76.dp)
                }
                Text(
                    text = stringResource(R.string.zine_page4_voice_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            issue.voiceClips.forEach { clip ->
                val playing = playingId == clip.id
                VoiceClipCard(
                    clip = clip,
                    playing = playing,
                    activeLineIdx = if (playing) activeLineIdx else -1,
                    onTogglePlay = {
                        playingId = if (playing) null else clip.id
                    },
                )
            }
        }
    }
}

@Composable
private fun VoiceClipCard(
    clip: ZineVoiceClip,
    playing: Boolean,
    activeLineIdx: Int,
    onTogglePlay: () -> Unit,
) {
    val colors = LocalChatColors.current
    val customStickers by AlieStickers.customFlow.collectAsStateWithLifecycle()
    val sticker = remember(clip.stickerId, customStickers) { resolveCustomZineSticker(clip.stickerId) }
    val waveTransition = rememberInfiniteTransition(label = "wave")
    val wavePhase by waveTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "wavePhase",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 3.dp)
            .background(colors.card, SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, width = 1.5.dp, seed = clip.id.hashCode())
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .hardShadow(CircleShape, offsetX = 2.dp, offsetY = 2.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (playing) AppIcons.Stop else AppIcons.Play,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${clip.whenLabel} · ${clip.duration}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Cassette waveform bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val bars = clip.bars.ifEmpty { ZineVoiceClip.DEFAULT_WAVE_BARS }
            bars.forEachIndexed { idx, h ->
                val mod = if (playing) {
                    val osc = (0.72f + 0.28f * kotlin.math.sin(wavePhase + idx * 0.55f))
                    (h / 100f * osc).coerceIn(0.2f, 1f)
                } else {
                    (h / 100f).coerceIn(0.2f, 1f)
                }
                val lit = playing || idx < 10
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(mod)
                        .background(
                            if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                            RoundedCornerShape(3.dp),
                        ),
                )
            }
        }

        // Quote
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.pageBackground, RoundedCornerShape(10.dp)),
        ) {
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(44.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
            Text(
                text = "“${clip.quote}”",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            )
        }

        if (clip.memorySaved) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                ZineSmallTag(stringResource(R.string.zine_voice_memory_saved), accent = true)
            }
        }

        AnimatedVisibility(
            visible = playing && clip.lines.isNotEmpty(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DashedDivider()
                clip.lines.forEachIndexed { idx, line ->
                    val on = idx == activeLineIdx
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            lineHeight = 19.sp,
                        ),
                        color = if (on) colors.sayText else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }
        }

        if (clip.note.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sticker != null) {
                    StickerArt(sticker, modifier = Modifier.size(40.dp), sizeHint = 40.dp)
                } else {
                    ZineNeutralEmblem(kind = ZineEmblemKind.QUOTE, size = 38.dp)
                }
                Text(
                    text = clip.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ZinePageLetter(
    issue: ZineIssue,
    settings: ZineSettings,
    zineStore: ZineStore,
    dipTrigger: Int,
    onSealCapsule: () -> Unit,
) {
    val colors = LocalChatColors.current
    val profile = rememberAssistantProfile()
    val customStickers by AlieStickers.customFlow.collectAsStateWithLifecycle()
    val sticker = remember(issue.letter.stickerId, customStickers) {
        resolveCustomZineSticker(issue.letter.stickerId)
    }
    val issueSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)
    val sealAnimal = ZineStamps.pickAnimal(settings.stampMode, issueSeason, 6, settings.seasonOverride)

    val dipOffset = remember { Animatable(0f) }
    var lastPlayedDip by remember { mutableIntStateOf(dipTrigger) }
    LaunchedEffect(dipTrigger) {
        if (dipTrigger > lastPlayedDip) {
            lastPlayedDip = dipTrigger
            delay(180)
            dipOffset.animateTo(2.5f, tween(110))
            dipOffset.animateTo(0f, tween(200))
        } else {
            lastPlayedDip = dipTrigger
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = dipOffset.value }
                .background(colors.pageBackground, RoundedCornerShape(14.dp))
                .border(1.4.dp, colors.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (sticker != null) {
                    StickerArt(sticker, modifier = Modifier.size(54.dp), sizeHint = 54.dp)
                } else {
                    ZineNeutralEmblem(kind = ZineEmblemKind.LETTER, size = 50.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.zine_letter_heading, profile.name),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.zine_letter_sub, issue.postmarkDate),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 信纸横线正文
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (issue.letter.action.isNotBlank()) {
                        Text(
                            text = issue.letter.action,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 26.sp),
                            color = colors.actionText,
                        )
                    }
                    issue.letter.paragraphs.forEach { para ->
                        Text(
                            text = para,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 26.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // 落款 + 时间胶囊盖章
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "—— ${profile.name}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.sayText,
                    modifier = Modifier.padding(end = 6.dp),
                )
                ZineCapsuleSeal(
                    vol = issue.vol,
                    animal = sealAnimal,
                    tone = settings.stampTone,
                    sealed = issue.capsuleSealed,
                    onStamp = onSealCapsule,
                    customStampFile = zineStore.seasonStampFile(settings, sealAnimal),
                )
            }
        }

        // 书尾版权页注脚
        Text(
            text = stringResource(R.string.zine_colophon_quote),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}

@Composable
private fun ZineSectionHeader(title: String, minor: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(16.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 15.5.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = minor,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DashedDivider(modifier: Modifier = Modifier) {
    val lineColor = LocalChatColors.current.outline
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        drawLine(
            color = lineColor,
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
        )
    }
}

@Composable
private fun memoryCategoryLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> stringResource(R.string.settings_memory)
}
