package com.simplechat.app.memory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay

// 只在主线程的 LaunchedEffect 中读写，随进程退出重置，不能随页面重建或备份恢复。
private var shownInProcess = false

@Composable
internal fun BoxScope.MemoryStatusBanner(
    visible: Boolean,
    text: String,
    onOpenSettings: () -> Unit,
) {
    if (!visible) return
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (lifecycleState != Lifecycle.State.RESUMED) return
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (shownInProcess) return@LaunchedEffect
        shownInProcess = true
        showing = true
        delay(3_000L)
        showing = false
    }

    val motion = rememberMotionEnabled()
    AnimatedVisibility(
        visible = showing,
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
            .widthIn(max = Space.ContentMaxWidth).padding(horizontal = 16.dp, vertical = 6.dp),
        enter = if (motion) slideInVertically(tween(200)) { -it } + fadeIn(tween(160)) else EnterTransition.None,
        exit = if (motion) slideOutVertically(tween(160)) { -it } + fadeOut(tween(140)) else ExitTransition.None,
    ) {
        val colors = LocalChatColors.current
        Row(
            modifier = Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .crayonPressable(
                    shape = ChipShape,
                    background = colors.card,
                    borderWidth = 1.dp,
                    borderColor = colors.softLine,
                    shadowX = 1.dp,
                    shadowY = 2.dp,
                    enabled = showing,
                    onClick = {
                        showing = false
                        onOpenSettings()
                    },
                )
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Sliders, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
