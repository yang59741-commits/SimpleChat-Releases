package com.simplechat.app.ui.guide

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.abs

@Composable
internal fun TourGestureDemo(step: TourStep) {
    key(step.body) {
        when (step.body) {
            R.string.tour_text_tools -> SwipePractice(artwork = false)
            R.string.tour_text_art_versions -> SwipePractice(artwork = true)
            R.string.tour_text_note_cross -> NotePractice()
            R.string.tour_text_speak_resume -> PressPractice(speech = true)
            R.string.tour_text_sticker_pick -> PressPractice(speech = false)
            else -> Unit
        }
    }
}

@Composable
private fun PracticeRow(
    label: String,
    modifier: Modifier,
    crossed: Boolean = false,
    graphic: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.AiBubble
    Row(
        Modifier.fillMaxWidth().background(colors.aiBubble, shape).crayonBorder(shape)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .then(modifier).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        graphic()
        Text(
            label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textDecoration = if (crossed) TextDecoration.LineThrough else null,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotePractice() {
    var done by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val hint = when {
        editing -> R.string.tour_practice_edit
        done -> R.string.tour_practice_restore
        else -> R.string.tour_practice_cross
    }
    PracticeRow(
        stringResource(R.string.tour_practice_note),
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = stringResource(if (done) R.string.sticky_board_a11y_mark_active else R.string.sticky_board_a11y_mark_done),
            onClick = {
                done = !done
                editing = false
            },
            onLongClickLabel = stringResource(R.string.tour_practice_edit),
            onLongClick = { editing = true },
        ),
        crossed = done,
    ) {
        Icon(
            if (done) AppIcons.CircleCheck else AppIcons.Circle,
            contentDescription = null, tint = LocalChatColors.current.sayText,
        )
    }
    PracticeHint(stringResource(hint))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PressPractice(speech: Boolean) {
    var held by remember { mutableStateOf<Boolean?>(null) }
    val tap = if (speech) R.string.tour_practice_resume else R.string.tour_practice_send
    val hold = if (speech) R.string.tour_practice_discard else R.string.tour_practice_preview
    val hint = if (speech) R.string.tour_practice_silent else R.string.tour_practice_sticker
    PracticeRow(
        stringResource(hint),
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = stringResource(tap), onClick = { held = false },
            onLongClickLabel = stringResource(hold), onLongClick = { held = true },
        ),
    ) {
        if (speech) {
            Image(painterResource(R.drawable.chat_note_mint), contentDescription = null, modifier = Modifier.size(42.dp))
        } else {
            Icon(
                AppIcons.Sticker, contentDescription = null,
                modifier = Modifier.size(if (held == true) 44.dp else 28.dp), tint = LocalChatColors.current.sayText,
            )
        }
    }
    PracticeHint(stringResource(when (held) {
        true -> hold
        false -> tap
        null -> R.string.tour_practice_tap_hold
    }))
}

@Composable
private fun SwipePractice(artwork: Boolean) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var second by remember { mutableStateOf(artwork) }
    var comparing by remember { mutableStateOf(false) }
    var navigated by remember { mutableStateOf(false) }
    val firstLabel = stringResource(if (artwork) R.string.tour_practice_day else R.string.tour_practice_history)
    val secondLabel = stringResource(if (artwork) R.string.tour_practice_night else R.string.tour_practice_index)
    fun select(next: Boolean) {
        second = next
        navigated = true
    }
    val drag = Modifier.pointerInput(artwork, rtl) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                if (abs(distance) >= 32.dp.toPx()) select((distance < 0f) != (artwork && rtl))
            },
        ) { _, delta -> distance += delta }
    }.semantics {
        customActions = listOf(
            CustomAccessibilityAction(firstLabel) { select(false); true },
            CustomAccessibilityAction(secondLabel) { select(true); true },
        )
    }
    val compare = if (artwork && second) Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            comparing = true
            try {
                // 与画室一样，按住对比后手指移动不会顺带切换版本。
                do {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == press.id } ?: break
                    if (change.isConsumed) break
                    change.consume()
                } while (change.pressed)
            } finally {
                comparing = false
            }
        }
    } else Modifier
    val label = when {
        !artwork && !navigated -> stringResource(R.string.tour_practice_chat)
        comparing -> stringResource(R.string.tour_practice_compare)
        second -> secondLabel
        else -> firstLabel
    }
    val icon = when {
        artwork -> if (second && !comparing) AppIcons.Moon else AppIcons.Sun
        !navigated -> AppIcons.MessageCircle
        second -> AppIcons.Branch
        else -> AppIcons.Menu
    }
    PracticeRow(label, drag.then(compare)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(32.dp), tint = LocalChatColors.current.sayText)
    }
    PracticeHint(stringResource(when {
        !artwork -> R.string.tour_practice_swipe
        second -> R.string.tour_practice_hold_art
        else -> R.string.tour_practice_next_art
    }))
}

@Composable
private fun PracticeHint(text: String) {
    Text(
        text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall, color = LocalChatColors.current.sayText,
    )
}
