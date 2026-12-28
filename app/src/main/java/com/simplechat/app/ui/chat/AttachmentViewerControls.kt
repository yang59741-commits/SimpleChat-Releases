package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.ViewerFineInk
import com.simplechat.app.ui.common.ViewerInk
import com.simplechat.app.ui.common.ViewerPaper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay

internal val ViewerStarGold = Color(0xFFFFD166)
private val ViewerActionShape = RoundedCornerShape(12.dp)
private val ViewerPeekBg = Color(0xC7211B18)
private val ViewerPeekShape = RoundedCornerShape(14.dp)
private val ViewerToastShape = RoundedCornerShape(15.dp)

@Composable
internal fun ViewerTopIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    interactive: Boolean,
    onClick: () -> Unit,
    iconModifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (pressed && interactive) ViewerInk.copy(alpha = 0.10f) else Color.Transparent)
            .then(
                if (interactive) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp).then(iconModifier),
        )
    }
}

@Composable
internal fun ViewerActionButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    interactive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = (pressed && interactive) || highlighted
    val contentColor = if (active) ViewerInk else ViewerFineInk
    val clickModifier = when {
        !interactive -> Modifier
        onLongClick != null -> Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onLongClickLabel = onLongClickLabel,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
            onClick = onClick,
        )
        else -> Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    }
    Column(
        modifier = modifier
            .heightIn(min = 58.dp)
            .clip(ViewerActionShape)
            .background(if (active) ViewerInk.copy(alpha = 0.10f) else Color.Transparent)
            .then(clickModifier)
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .then(
                if (interactive) Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
internal fun ViewerPeekHint(
    pageKey: Any,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = rememberMotionEnabled()
    var showing by remember(pageKey) { mutableStateOf(true) }
    LaunchedEffect(pageKey) {
        showing = true
        delay(2600L)
        showing = false
    }
    AnimatedVisibility(
        visible = showing && visible,
        enter = if (motion) fadeIn(tween(160)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(if (visible) 800 else 160)) else ExitTransition.None,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .background(ViewerPeekBg, ViewerPeekShape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Text(
                text = stringResource(R.string.viewer_peek_original),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                color = ViewerFineInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ViewerToast(
    text: String?,
    error: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = rememberMotionEnabled()
    val colors = LocalChatColors.current
    var lastText by remember { mutableStateOf("") }
    var lastError by remember { mutableStateOf(false) }
    if (!text.isNullOrBlank()) {
        lastText = text
        lastError = error
    }
    AnimatedVisibility(
        visible = !text.isNullOrBlank(),
        enter = if (motion) fadeIn(tween(160)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(160)) else ExitTransition.None,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .background(
                    color = if (lastError) colors.danger else ViewerInk,
                    shape = ViewerToastShape,
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = lastText,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = if (lastError) Color.White else ViewerPaper,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
