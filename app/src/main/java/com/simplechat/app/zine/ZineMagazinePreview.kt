package com.simplechat.app.zine

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ZineMagazinePreview(
    store: ZineStore,
    issueId: String,
    origin: Rect?,
    pageTurn: Animatable<Float, AnimationVector1D>,
    onCoverSettled: () -> Unit,
    onDismiss: () -> Unit,
    onRead: (Int) -> Unit,
) {
    val state by store.flow.collectAsStateWithLifecycle()
    val original = state.issues.firstOrNull { it.id == issueId }
    if (original == null) {
        LaunchedEffect(issueId) { onDismiss() }
        return
    }
    val privateCheckIns = LocalMedicationPrivacy.current
    val issue = remember(original, privateCheckIns, state.clippedPolaroids) {
        val safe = if (privateCheckIns) original.checkInCopy(state.clippedPolaroids) else original
        // 不在预览中盖「未拆封」角标，也不提前修改书架的阅读状态。
        safe.copy(sealed = false)
    }
    FloatingZineBook(issue, state.settings, origin, pageTurn, onDismiss, onRead, onCoverSettled)
}

private enum class BookPose { Shelf, Preview, Reading }

@Composable
internal fun FloatingZineBook(
    issue: ZineIssue,
    settings: ZineSettings,
    origin: Rect?,
    pageTurn: Animatable<Float, AnimationVector1D>,
    onDismiss: () -> Unit,
    onRead: (Int) -> Unit,
    onCoverSettled: () -> Unit = {},
) {
    val motion = rememberMotionEnabled()
    var pose by rememberSaveable(issue.id) { mutableStateOf(BookPose.Preview) }
    val lift = remember(issue.id) { Animatable(if (motion && pose == BookPose.Preview) 0f else 1f) }
    val pages = remember(issue) { issue.readerPages() }
    val pager = rememberPagerState(pageCount = { pages.size })
    val close = { if (pose == BookPose.Preview) pose = BookPose.Shelf }
    LaunchedEffect(pose, motion) {
        when (pose) {
            BookPose.Preview -> {
                if (motion) lift.animateTo(1f, tween(310)) else lift.snapTo(1f)
                // 浮起动画落稳后只准备当前封面。快速扫过或立即收回时不抢手势。
                withFrameNanos { }
                if (!pager.isScrollInProgress && pager.currentPage == 0) onCoverSettled()
            }
            BookPose.Shelf -> {
                if (motion) lift.animateTo(0f, tween(225))
                onDismiss()
            }
            BookPose.Reading -> {
                if (motion) {
                    if (lift.value < 1f) lift.animateTo(1f, tween(90))
                    pageTurn.animateTo(1f, tween(540, easing = LinearEasing))
                }
                onDismiss()
            }
        }
    }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ApplyDialogSystemBars()
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
        }
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.matchParentSize().drawBehind {
                    val shade = lift.value * (1f - pageTurn.value * 2f).coerceAtLeast(0f)
                    drawRect(Color.Black, alpha = 0.58f * shade)
                }.clickable(
                    interactionSource = null, indication = null, onClickLabel = stringResource(R.string.action_close),
                    onClick = close,
                ),
            )
            val width = minOf(maxWidth * 0.78f, maxHeight * 0.5f, 420.dp)
            val height = width * 1.5f
            val viewport = constraints
            val start = origin?.center ?: Offset(viewport.maxWidth * 0.5f, viewport.maxHeight * 0.82f)
            val paper = LocalChatColors.current.card
            val title = stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange)
            val bookShape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 5.dp, bottomEnd = 5.dp)
            Box(
                Modifier.size(width, height).graphicsLayer {
                    val raised = lift.value
                    val opening = FastOutSlowInEasing.transform((pageTurn.value * 1.7f).coerceAtMost(1f))
                    val atShelf = origin?.let { minOf(it.width / size.width, it.height / size.height) } ?: 0.66f
                    val full = minOf((viewport.maxWidth - 28.dp.toPx()) / size.width, viewport.maxHeight / size.height)
                    val zoom = lerp(atShelf, 1f, raised) * lerp(1f, full, opening)
                    scaleX = zoom
                    scaleY = zoom
                    translationX = (start.x - viewport.maxWidth / 2f) * (1f - raised)
                    translationY = (start.y - viewport.maxHeight / 2f) * (1f - raised)
                    rotationZ = -4f * (1f - raised)
                    alpha = (raised * 3f).coerceAtMost(1f)
                    shape = bookShape
                    shadowElevation = 15.dp.toPx() * raised * (1f - opening)
                }.turnMagazinePage(paper) { pageTurn.value },
            ) {
                // 纸张切口和书脊属于杂志本身，不另加对话框或操作栏。
                Box(Modifier.matchParentSize().graphicsLayer { translationX = 3.dp.toPx(); translationY = 3.dp.toPx() }
                    .background(Color(0xFFCCBCA6), bookShape))
                Box(Modifier.matchParentSize().graphicsLayer { translationX = 1.5.dp.toPx(); translationY = 1.5.dp.toPx() }
                    .background(Color(0xFFF4EBD9), bookShape))
                HorizontalPager(
                    state = pager,
                    userScrollEnabled = pose == BookPose.Preview,
                    modifier = Modifier.fillMaxSize().graphicsLayer { shape = bookShape; clip = true }
                        .background(paper).magazineSpine(),
                ) { page ->
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.matchParentSize().clearAndSetSemantics {}) {
                            if (page == 0) MagazineFront(issue, settings)
                            else ZineInteriorPage(page = pages[page], issue = issue, settings = settings)
                        }
                        // 在分页器内拦下轻点，让横向拖动仍交给分页器；预览不能触发内页操作。
                        Box(
                            Modifier.matchParentSize()
                                .semantics { contentDescription = title }
                                .clickable(
                                    interactionSource = null, indication = null, role = Role.Button,
                                    onClickLabel = stringResource(R.string.zine_open_magazine),
                                    onClick = {
                                        if (pose == BookPose.Preview) {
                                            pose = BookPose.Reading
                                            onRead(page)
                                        }
                                    },
                                ),
                        )
                    }
                }
            }
        }
    }
}

private fun Modifier.magazineSpine(): Modifier = drawWithContent {
    drawContent()
    drawRect(Brush.horizontalGradient(
        0f to Color(0x52362718), 0.22f to Color(0x24FFFFFF),
        0.42f to Color(0x26362718), 1f to Color.Transparent,
        endX = 13.dp.toPx(),
    ))
}

@Composable
private fun MagazineFront(issue: ZineIssue, settings: ZineSettings) {
    val paper = rememberZineImageState(issue.magazineCoverFile, maxEdge = 1500, useShelfPreview = true)
    if (paper is LoadedImage.Ready && issue.magazineCoverIsFull) {
        MagazineFullCover(issue, paper.bitmap, isLatest = false)
        return
    }
    val needArt = !issue.magazineCoverIsFull || paper is LoadedImage.Missing
    val art = rememberZineImageState(if (needArt) issue.coverFile else null, maxEdge = 1100, useShelfPreview = true)
    when {
        paper is LoadedImage.Ready && art is LoadedImage.Ready ->
            MagazineLayout(issue, paper.bitmap, art.bitmap, isLatest = false)
        paper is LoadedImage.Loading || art is LoadedImage.Loading ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> {
            val photo = art is LoadedImage.Ready
            val ink = if (photo) Color.White else MaterialTheme.colorScheme.onSurface
            Box(Modifier.fillMaxSize()) {
                if (art is LoadedImage.Ready) {
                    Image(art.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        listOf(Color(0x66000000), Color.Transparent, Color(0xCC100D09)),
                    )))
                }
                Column(
                    Modifier.fillMaxSize().padding(22.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.zine_reader_vol, issue.vol), color = ink, style = MaterialTheme.typography.titleSmall)
                    if (!photo) ZineCutoutStamp(ZineSeasonAnimal.fromId(issue.seasonAnimal), settings.stampTone, size = 96.dp)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(ZineCompiler.sanitizeDisplayText(issue.title), color = ink, style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(issue.dateRange, color = ink, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
