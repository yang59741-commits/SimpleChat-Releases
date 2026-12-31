package com.simplechat.app.ui.guide

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.R
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.zine.journalPrefs

@Composable
internal fun TourReplayButton(onClick: () -> Unit) {
    val label = stringResource(R.string.tour_replay)
    IconButton(onClick = onClick) {
        Box(
            Modifier.size(26.dp).border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                .clearAndSetSemantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Text("?", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private val TourChapter.progressKey get() = if (this == TourChapter.CORE) "tour.intro.2" else "tour.page.$name"

internal fun android.content.Context.hasCompletedPageGuide(chapter: TourChapter): Boolean =
    journalPrefs().getInt(chapter.progressKey, 0) == TourCompleted

@Composable
internal fun PageGuide(
    chapter: TourChapter,
    ready: Boolean = true,
    replay: Boolean = false,
    onExit: (TourLink?) -> Unit = {},
) {
    if (!ready || !LocalGuideReady.current) return
    val host = LocalGuideHost.current ?: return
    val context = LocalContext.current
    val prefs = remember(context) { context.journalPrefs() }
    key(chapter, replay) {
        // 旧版初见有 20 步，未读完的数字不再对应新版的七步。已见面标记仍由首页管理。
        val pref = chapter.progressKey
        // Never restore a completed automatic tour from a tab's stale saved composition.
        val player = if (replay) {
            rememberSaveable(saver = Saver(
                save = { it: TourPlayback -> it.index },
                restore = { position -> TourPlayback(chapter, true, 0).also { it.goTo(position) } },
            )) { TourPlayback(chapter, true, 0) }
        } else {
            remember { TourPlayback(chapter, false, prefs.getInt(pref, 0)) }
        }
        var ended by remember { mutableStateOf(false) }
        if (!ended && player.index != TourCompleted) {
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val window = LocalWindowInfo.current
            DisposableEffect(host, player) {
                onDispose { host.release(player) }
            }
            LaunchedEffect(host, player, lifecycle, window) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    withFrameNanos { }
                    host.acquire(player) { window.isWindowFocused }
                }
            }
            if (host.owner === player) {
                LaunchedEffect(player.index) {
                    if (!replay && player.index != prefs.getInt(pref, 0)) prefs.edit().putInt(pref, player.index).apply()
                }
                TourWindow(player, host) { exit ->
                    // The original "met" flag in RootScreen remains authoritative for the welcome tour.
                    if (chapter == TourChapter.CORE && exit.checkpoint == TourCompleted) prefs.edit().remove(pref).apply()
                    else prefs.edit().putInt(pref, exit.checkpoint).apply()
                    ended = true
                    onExit(exit.link)
                }
            }
        }
    }
}

@Composable
internal fun TourWindow(player: TourPlayback, host: GuideHost?, onExit: (TourExit) -> Unit) {
    var mounted by remember { mutableStateOf(true) }
    var contents by rememberSaveable { mutableStateOf(false) }
    val motion = rememberMotionEnabled()
    val opacity = remember { Animatable(if (motion) 0f else 1f) }
    val latestExit by rememberUpdatedState(onExit)
    val exit = player.exit
    if (!mounted) {
        // This effect runs after the outgoing Dialog has left the composition.
        // If its page disappears during the fade, the navigation is cancelled with it.
        LaunchedEffect(Unit) { latestExit(checkNotNull(exit)) }
        return
    }
    LaunchedEffect(exit, motion) {
        if (exit == null) {
            if (motion) opacity.animateTo(1f, tween(180)) else opacity.snapTo(1f)
        } else {
            if (motion) opacity.animateTo(0f, tween(145))
            mounted = false
        }
    }

    val step = player.step
    val anchor = if (contents || host == null) null else step.target?.let { target ->
        host.anchors[target] ?: when (target) {
            // The compact composer hides both chips.
            GuideTarget.ThinkingEntry, GuideTarget.StatsEntry -> host.anchors[GuideTarget.Composer]
            else -> null
        }
    }
    var positioned by remember(step, anchor, contents) { mutableStateOf(step.target == null || contents || host == null) }
    LaunchedEffect(step, anchor, contents) {
        if (positioned) return@LaunchedEffect
        withFrameNanos { }
        try {
            // Lazy or conditional controls can be absent. In that case center the explanation.
            anchor?.requester?.bringIntoView()
            withFrameNanos { }
        } finally {
            positioned = true
        }
    }
    Dialog(
        onDismissRequest = {
            when {
                contents -> contents = false
                player.preview -> player.close()
                else -> player.back()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ApplyDialogSystemBars(dark = true)
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        TourOverlay(
            player = player,
            target = anchor?.bounds?.takeUnless { it.isEmpty },
            opacity = opacity,
            positioned = positioned,
            contents = contents,
            onContents = { if (exit == null) contents = it },
        )
    }
}
