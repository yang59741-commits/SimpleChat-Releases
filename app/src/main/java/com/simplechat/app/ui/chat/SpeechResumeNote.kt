package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.markdown.LocalReadingBodyStyle

@Composable
internal fun SpeechResumeNote(
    messageId: String,
    paused: Boolean,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    val artwork = when (bubbleBorderSeed(messageId) % 4) {
        0 -> R.drawable.chat_note_apricot
        1 -> R.drawable.chat_note_mint
        2 -> R.drawable.chat_note_lilac
        else -> R.drawable.chat_note_denim
    }
    val below = LocalReadingBodyStyle.current != null
    val motion = rememberMotionEnabled()
    val visible = remember(messageId) { MutableTransitionState(false) }
    visible.targetState = paused
    // 保持与原消息绑定至收回结束，播放无需等待动画。
    AnimatedVisibility(
        visibleState = visible,
        modifier = Modifier.clipToBounds(),
        enter = if (!motion) EnterTransition.None else {
            val pull = if (below) slideInVertically(tween(225)) { -it }
                else slideInHorizontally(tween(225)) { -it }
            pull + fadeIn(tween(120)) + scaleIn(tween(200), initialScale = .78f)
        },
        exit = if (!motion) ExitTransition.None else {
            val tuck = if (below) slideOutVertically(tween(155)) { -it }
                else slideOutHorizontally(tween(155)) { -it }
            tuck + fadeOut(tween(130)) + scaleOut(tween(155), targetScale = .78f)
        },
    ) {
        Image(
            painter = painterResource(artwork),
            contentDescription = stringResource(R.string.speech_note_resume),
            modifier = Modifier.size(46.dp, 42.dp).combinedClickable(
                enabled = paused,
                role = Role.Button,
                onClick = onResume,
                onLongClickLabel = stringResource(R.string.speech_note_discard),
                onLongClick = onDiscard,
            ),
        )
    }
}
