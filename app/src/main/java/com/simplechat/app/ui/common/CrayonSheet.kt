package com.simplechat.app.ui.common

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.simplechat.app.ui.guide.LocalGuideReady
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.ui.theme.LocalChatColors

/** demo `.sheet` 的 `border-radius: 26px 30px 24px 28px`。 */
private val SheetShape = SketchShape(26.dp to 26.dp, 30.dp to 30.dp, 24.dp to 24.dp, 28.dp to 28.dp)

/**
 * 底部弹出的手账卡片（demo 的 `.sheet`）：离屏幕三边各留 8dp、顶上一根抓手、硬投影，从下往上滑出来。
 *
 * 点卡片外面关闭。卡片本身不描蜡笔边 —— demo 里也只有投影，大块面板描边会显得框太重。
 */
@Composable
fun CrayonSheet(
    onDismiss: () -> Unit,
    dismissEnabled: Boolean = true,
    confirmDismiss: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    JournalSheetWindow(onDismiss = onDismiss, dismissEnabled = dismissEnabled, confirmDismiss = confirmDismiss) { handle, _ ->
        Column(
            modifier = Modifier
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .padding(start = 8.dp, end = 11.dp, bottom = 12.dp)
                .hardShadow(SheetShape, cacheMask = false)
                .background(colors.card, SheetShape)
                .clickable(interactionSource = null, indication = null, onClick = {})
                .padding(start = 14.dp, end = 14.dp, bottom = 16.dp),
        ) {
            SheetHandle(handle.align(Alignment.CenterHorizontally))
            content()
        }
    }
}

@Composable
internal fun SheetHandle(modifier: Modifier = Modifier) {
    Box(modifier.width(96.dp).height(32.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(40.dp).height(4.dp).background(LocalChatColors.current.outline, RoundedCornerShape(3.dp)))
    }
}

@Composable
internal fun ApplyDialogSystemBars(dark: Boolean = LocalIsDarkTheme.current) {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.navigationBarDividerColor = android.graphics.Color.TRANSPARENT
        }
    }
}

/** Keep the dialog mounted until a back, scrim or handle dismissal finishes animating. */
@Composable
internal fun JournalSheetWindow(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    scrim: Color = Color.Transparent,
    dismissEnabled: Boolean = true,
    confirmDismiss: Boolean = false,
    content: @Composable (handle: Modifier, dismiss: () -> Unit) -> Unit,
) {
    val mounted = remember { MutableTransitionState(false) }
    var closing by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (!closing) mounted.targetState = true
    }
    val dismiss = {
        if (dismissEnabled) {
            if (confirmDismiss) {
                dragOffset = 0f
                onDismiss()
            } else {
                closing = true
                mounted.targetState = false
            }
        }
    }
    LaunchedEffect(closing, mounted.isIdle) {
        if (closing && mounted.isIdle && !mounted.currentState) {
            latestDismiss()
            // A draft guard can keep the sheet open behind its confirmation.
            closing = false
            dragOffset = 0f
            mounted.targetState = true
        }
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ApplyDialogSystemBars()
        val density = LocalDensity.current
        val handle = Modifier.draggable(
            state = rememberDraggableState { delta -> dragOffset = (dragOffset + delta).coerceAtLeast(0f) },
            orientation = Orientation.Vertical,
            enabled = dismissEnabled && !closing,
            onDragStopped = { velocity ->
                if (dragOffset > with(density) { 64.dp.toPx() } ||
                    (dragOffset > 0f && velocity > with(density) { 700.dp.toPx() })
                ) dismiss()
                else animate(dragOffset, 0f, animationSpec = tween(150)) { value, _ -> dragOffset = value }
            },
        )
        Box(
            modifier = modifier.fillMaxSize().background(scrim)
                .clickable(interactionSource = null, indication = null, onClick = dismiss)
                .navigationBarsPadding().imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedVisibility(
                visibleState = mounted,
                enter = slideInVertically(tween(240)) { it / 2 } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(150)),
            ) {
                Box(Modifier.graphicsLayer { translationY = dragOffset }) {
                    CompositionLocalProvider(
                        LocalGuideReady provides (LocalGuideReady.current && mounted.isIdle && mounted.currentState && !closing),
                    ) {
                        content(handle, dismiss)
                    }
                }
            }
        }
    }
}

/**
 * 弹层底部的按钮（demo 的 `.sheet .cancel`、编辑框的「保存 / 取消」）：圆角 16、无描边。
 *
 * @param primary 主操作：主题色底、纸色字；否则是浅底墨色字。
 */
@Composable
fun SheetButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    val shape = RoundedCornerShape(16.dp)
    val bg = when {
        !enabled -> colors.fieldBackground
        destructive -> colors.danger
        primary -> MaterialTheme.colorScheme.primary
        else -> colors.fieldBackground
    }
    val fg: Color = when {
        !enabled -> colors.placeholder
        primary -> MaterialTheme.colorScheme.onPrimary
        destructive -> colors.card
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier.crayonPressable(
            shape = shape,
            background = bg,
            onClick = onClick,
            shadow = false,
            borderWidth = 0.dp,
            enabled = enabled,
        ).padding(vertical = 10.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
            color = fg,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
