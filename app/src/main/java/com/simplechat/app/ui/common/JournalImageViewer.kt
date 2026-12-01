package com.simplechat.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.simplechat.app.R

private val ViewerPaper = Color(0xFF211B18)
private val ViewerInk = Color(0xFFFFF3DF)
private val ViewerFineInk = Color(0xFFDED0BE)

/** Shared frame for images and their context-specific actions. The page owns its image decoding. */
@Composable
internal fun JournalImageViewer(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    count: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable BoxScope.(Float) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        var zoomed by rememberSaveable { mutableStateOf(false) }
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }

        CompositionLocalProvider(LocalContentColor provides ViewerInk) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ViewerPaper)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        onClick = onDismiss,
                        size = 48.dp,
                        iconSize = 22.dp,
                        tint = ViewerInk,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = ViewerFineInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (count != null) {
                        Text(count, style = MaterialTheme.typography.labelMedium, color = ViewerFineInk)
                    }
                    IconCircleButton(
                        icon = AppIcons.ImageZoom,
                        contentDescription = stringResource(
                            if (zoomed) R.string.v3_viewer_fit else R.string.v3_viewer_zoom,
                        ),
                        onClick = { zoomed = !zoomed },
                        size = 48.dp,
                        iconSize = 22.dp,
                        tint = ViewerInk,
                    )
                }
                Box(
                    modifier = Modifier.weight(1f).widthIn(max = Space.ContentMaxWidth).fillMaxWidth().clipToBounds(),
                    contentAlignment = Alignment.Center,
                ) {
                    content(if (zoomed) 1.3f else 1f)
                }
                if (footer != null) {
                    CompositionLocalProvider(LocalContentColor provides ViewerFineInk) {
                        Column(
                            modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = footer,
                        )
                    }
                }
            }
        }
    }
}
