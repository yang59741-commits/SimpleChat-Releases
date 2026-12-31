package com.simplechat.app.ui.guide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal const val TourCompleted = -1

internal data class TourExit(val checkpoint: Int, val link: TourLink?)

/** Each chapter owns its own position. Only an explicit link can leave a page mid-tour. */
internal class TourPlayback(
    val chapter: TourChapter,
    val replay: Boolean,
    saved: Int,
    val preview: Boolean = false,
) {
    val first = if (replay && !preview && chapter == TourChapter.CORE) 1 else 0
    var index by mutableIntStateOf(when {
        replay -> first
        saved == TourCompleted || saved in chapter.steps.indices -> saved
        else -> first
    })
        private set
    val step get() = chapter.steps[index]
    val last get() = index == chapter.steps.lastIndex
    var exit by mutableStateOf<TourExit?>(null)
        private set

    fun goTo(position: Int) {
        if (exit == null && index != TourCompleted && position in first..chapter.steps.lastIndex) {
            index = position
        }
    }

    fun back() {
        if (index > first) goTo(index - 1) else close()
    }

    fun next() {
        if (last) close() else goTo(index + 1)
    }

    fun close() = leave(TourExit(TourCompleted, null))

    fun followLink() {
        if (preview || index == TourCompleted) return
        val link = step.link ?: return
        // 接入后回到发送步骤。手动重看、切换脑图和前往其他主页面都不补弹。
        val next = when {
            replay || last || link == TourLink.BRAIN -> TourCompleted
            chapter == TourChapter.CORE && link != TourLink.QUICK -> TourCompleted
            else -> index + 1
        }
        leave(TourExit(next, link))
    }

    private fun leave(request: TourExit) {
        if (exit == null && index != TourCompleted) exit = request
    }
}
