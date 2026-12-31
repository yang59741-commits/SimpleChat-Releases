package com.simplechat.app.ui.guide

import androidx.compose.runtime.Composable

@Composable
internal fun FirstMeetGuide(
    replay: TourChapter?,
    onDismiss: () -> Unit,
    onOpenShelf: () -> Unit,
    onOpenCenter: () -> Unit,
    onSetup: () -> Unit,
    onMore: () -> Unit,
) {
    PageGuide(replay ?: TourChapter.CORE, replay = replay != null) { link ->
        if (link != TourLink.QUICK || replay != null) onDismiss()
        when (link) {
            TourLink.CENTER -> onOpenCenter()
            TourLink.SHELF -> onOpenShelf()
            TourLink.QUICK -> onSetup()
            TourLink.MORE -> onMore()
            else -> Unit
        }
    }
}
