package com.simplechat.app.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.simplechat.app.R

internal fun Modifier.splashBackgroundInput(showSplash: Boolean): Modifier =
    if (showSplash) {
        // The chat is already drawn behind the turning page, including any previously focused control.
        clearAndSetSemantics { hideFromAccessibility() }
            .onPreviewKeyEvent { !it.nativeKeyEvent.isSystem }
    } else this

@Composable
internal fun Modifier.splashSkipInput(onSkip: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    val label = stringResource(R.string.skip_splash_intro)
    val currentOnSkip by rememberUpdatedState(onSkip)
    LaunchedEffect(focus) {
        if (focus.requestFocus()) focus.captureFocus()
    }
    return this
        .focusRequester(focus)
        .onPreviewKeyEvent { event ->
            if (event.nativeKeyEvent.isSystem) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyUp) {
                when (event.key) {
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar -> currentOnSkip()
                }
            }
            true
        }
        .focusable()
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick {
                currentOnSkip()
                true
            }
        }
        .pointerInput(Unit) { detectTapGestures { currentOnSkip() } }
}
