package com.simplechat.app.ui.guide

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay

@Composable
internal fun TourOverlay(
    player: TourPlayback,
    target: Rect?,
    opacity: Animatable<Float, AnimationVector1D>,
    positioned: Boolean,
    contents: Boolean,
    onContents: (Boolean) -> Unit,
) {
    val title = stringResource(player.chapter.heading)
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value }.semantics { paneTitle = title }) {
        Spotlight(target)
        var space by remember { mutableStateOf(Rect.Zero) }
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)
                .onGloballyPositioned { space = it.boundsInWindow() },
        ) {
            if (!positioned || space.isEmpty) return@BoxWithConstraints
            val above = target != null && target.center.y > space.center.y
            val alignment = when {
                target == null -> Alignment.Center
                above -> Alignment.TopCenter
                else -> Alignment.BottomCenter
            }
            val limit = if (target == null) maxHeight else with(LocalDensity.current) {
                val free = if (above) target.top - space.top else space.bottom - target.bottom
                (free.toDp() - 18.dp).coerceIn(minOf(maxHeight, 170.dp), maxHeight)
            }
            val compact = limit < if (player.step.link == null) 350.dp else 420.dp
            val shape = SketchShapes.Card
            val motion = rememberMotionEnabled()
            val enter = remember(player.index, contents) { Animatable(if (motion) 0f else 1f) }
            LaunchedEffect(enter, motion) {
                if (motion) enter.animateTo(1f, tween(170)) else enter.snapTo(1f)
            }
            Column(
                Modifier.align(alignment).widthIn(max = 460.dp).fillMaxWidth().heightIn(max = limit)
                    .graphicsLayer {
                        alpha = enter.value
                        translationY = (if (above) -1 else 1) * (1f - enter.value) * 12.dp.toPx()
                    }
                    .hardShadow(shape).background(LocalChatColors.current.card, shape)
                    .crayonBorder(shape, color = LocalChatColors.current.softLine, width = SoftLineWidth, seed = 13).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (contents) {
                    TourContents(player, Modifier.weight(1f, fill = false)) { onContents(false) }
                } else {
                    val scrollAll = limit < 248.dp || LocalDensity.current.fontScale > 1.45f
                    val scroll = key(player.index) { rememberScrollState() }
                    val contentModifier = if (scrollAll) Modifier else Modifier.weight(1f, fill = false)
                    Column(if (scrollAll) Modifier.verticalScroll(scroll) else Modifier) {
                        key(player.index) {
                            TourExplanation(
                                player, compact, onContents,
                                if (scrollAll) contentModifier else contentModifier.verticalScroll(scroll),
                            )
                        }
                        TourControls(player)
                    }
                }
            }
        }
    }
}

@Composable
private fun TourExplanation(
    player: TourPlayback,
    compact: Boolean,
    onContents: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val step = player.step
    val welcome = player.chapter == TourChapter.CORE && player.index == 0
    val title = if (welcome) stringResource(step.title, rememberAssistantProfile().name)
        else stringResource(step.visibleTitle(LocalMedicationPrivacy.current))
    val text = step.visibleBody(LocalMedicationPrivacy.current)
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!compact) {
            TourHeading(player, onContents)
            TourProgress(player)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TourPortrait(step, Modifier.size(if (compact) 66.dp else 106.dp))
            Column(Modifier.weight(1f)) {
                if (compact) TourHeading(player, onContents)
                Text(
                    title, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold,
                )
            }
        }
        if (compact) TourProgress(player)
        Text(
            stringResource(text),
            style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (step.body == R.string.tour_text_hold) BookmarkTourDemo()
        TourGestureDemo(step)
    }
}

@Composable
private fun TourHeading(player: TourPlayback, onContents: (Boolean) -> Unit) {
    val ink = LocalChatColors.current.sayText
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(player.chapter.heading),
            Modifier.padding(end = 6.dp), color = ink,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.guide_progress, player.index + 1 - player.first, player.chapter.steps.size - player.first),
                Modifier.background(LocalChatColors.current.fieldBackground, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(onClick = { onContents(true) }) { Text(stringResource(R.string.tour_contents), color = ink) }
        }
    }
}

@Composable
private fun TourProgress(player: TourPlayback) {
    val primary = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val count = player.chapter.steps.size - player.first
        val pitch = size.width / count
        val inset = minOf(4.dp.toPx(), pitch * 0.30f)
        repeat(count) { i ->
            drawLine(
                if (i <= player.index - player.first) primary else primary.copy(alpha = 0.17f),
                Offset(i * pitch + inset, size.height / 2),
                Offset((i + 1) * pitch - inset, size.height / 2),
                size.height, StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun TourPortrait(step: TourStep, modifier: Modifier) {
    val profile = rememberAssistantProfile()
    val filter = if (LocalIsDarkTheme.current) DarkAvatarFilterSoft else null
    if (!profile.bundledAvatar) {
        profile.avatar?.let { Image(it, null, modifier, contentScale = ContentScale.Fit, colorFilter = filter) }
        return
    }
    val motion = rememberMotionEnabled()
    var showAction by remember(step, motion) { mutableStateOf(!motion) }
    val lift = remember(step, motion) { Animatable(0f) }
    LaunchedEffect(step, motion) {
        if (motion) {
            delay(390)
            lift.animateTo(-0.35f, tween(75))
            showAction = true
            lift.animateTo(1f, tween(105))
            lift.animateTo(0f, tween(180))
        }
    }
    Image(
        painterResource(if (showAction) step.finish else step.start), null,
        modifier.graphicsLayer { translationY = -lift.value * 5.dp.toPx() },
        contentScale = ContentScale.Fit, colorFilter = filter,
    )
}

@Composable
private fun TourControls(player: TourPlayback) {
    player.step.link?.takeUnless { player.preview }?.let { link ->
        OutlinedButton(onClick = player::followLink, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(link.label), color = LocalChatColors.current.sayText)
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (!player.last) {
            TextButton(onClick = player::close) {
                Text(
                    stringResource(when {
                        player.preview -> R.string.tour_to_directory
                        player.chapter == TourChapter.CORE -> R.string.guide_skip
                        else -> R.string.tour_skip_page
                    }),
                    color = LocalChatColors.current.sayText,
                )
            }
        }
        if (player.index > player.first) {
            TextButton(onClick = player::back) { Text(stringResource(R.string.guide_previous), color = LocalChatColors.current.sayText) }
        }
        Button(onClick = player::next) {
            val label = when {
                player.preview && player.last -> R.string.tour_to_directory
                player.last && player.chapter == TourChapter.CORE -> R.string.tour_begin_chat
                player.last -> R.string.tour_done
                player.chapter == TourChapter.CORE && player.index == 0 -> R.string.tour_start
                else -> R.string.guide_next
            }
            Text(stringResource(label))
        }
    }
}

@Composable
private fun TourContents(player: TourPlayback, modifier: Modifier, onReturn: () -> Unit) {
    var browse by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (browse) {
        TourDirectory(modifier, onClose = { browse = false })
        return
    }
    val name = rememberAssistantProfile().name
    Text(stringResource(R.string.tour_topics), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface)
    Column(modifier.verticalScroll(rememberScrollState())) {
        player.chapter.steps.forEachIndexed { index, step ->
            if (index >= player.first) {
                TextButton(
                    onClick = { player.goTo(index); onReturn() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text((index - player.first + 1).toString(), Modifier.padding(end = 12.dp))
                    Text(
                        if (step.title == R.string.tour_title_hello) stringResource(step.title, name)
                        else stringResource(step.visibleTitle(LocalMedicationPrivacy.current)),
                        Modifier.weight(1f), fontWeight = if (player.index == index) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
    if (!player.preview) {
        OutlinedButton(onClick = { browse = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.journal_replay))
        }
    }
    TextButton(onClick = onReturn, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.tour_back)) }
}

@Composable
private fun Spotlight(target: Rect?) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    // The modal window intercepts all taps, including those inside the transparent cutout.
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInWindow().topLeft }) {
        val hole = target?.let { RoundRect(it.translate(-origin).inflate(5.dp.toPx()), 20.dp.toPx(), 20.dp.toPx()) }
        val backdrop = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            if (hole != null) addRoundRect(hole)
        }
        drawPath(backdrop, Color(0xFF19151B).copy(alpha = 0.62f))
        if (hole != null) {
            drawPath(Path().apply { addRoundRect(hole) }, Color(0xFFFFD477), style = Stroke(3.dp.toPx()))
        }
    }
}
