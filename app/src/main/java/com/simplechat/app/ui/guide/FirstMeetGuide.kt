package com.simplechat.app.ui.guide

import androidx.compose.runtime.Composable

@Composable
internal fun FirstMeetGuide(
    replay: Boolean,
    onDismiss: () -> Unit,
    onOpenShelf: () -> Unit,
    onSetup: () -> Unit,
    onMore: () -> Unit,
) {
    PageGuide(TourChapter.CORE, replay = replay) { link ->
        onDismiss()
        when (link) {
            TourLink.SHELF -> onOpenShelf()
            TourLink.QUICK -> onSetup()
            TourLink.MORE -> onMore()
            else -> Unit
        }
    }
}
