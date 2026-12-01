package com.simplechat.app.ui.markdown

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.layout.LayoutBoundsHolder

/** Inline diagrams wait until the message list has stopped before attaching a WebView. */
internal val LocalIsListScrolling = compositionLocalOf { false }

/** Bounds of the chat reading area in window coordinates. Standalone previews use the window. */
internal val LocalDiagramViewport = compositionLocalOf<LayoutBoundsHolder?> { null }
