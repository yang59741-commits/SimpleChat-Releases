package com.simplechat.app.zine

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.notes.StickyNoteRules
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal const val ShortPlanLength = 24

// 旧刊可能混有待办、针对待办的点评，或只存了前六条正文。阅读时不改写原刊。
internal fun ZineStickyBoard.completedForReading(): ZineStickyBoard {
    val completed = notes.filter { it.done }
    return copy(
        notes = completed,
        activeCount = 0,
        doneCount = maxOf(doneCount, completed.size),
        assistantComment = if (activeCount > 0 || completed.size != notes.size) "" else assistantComment,
    )
}

// 快照已有最近完成顺序，稳定排序只把锁定的便签提到前面。
internal fun ZineStickyBoard.highlights(): List<ZineStickyNoteItem> = notes.asSequence()
    .filter { it.done }
    .sortedByDescending { it.locked }
    .map { it.copy(content = StickyNoteRules.normalizeContent(ZineCompiler.sanitizeDisplayText(it.content))) }
    .filter { it.content.isNotEmpty() }
    .distinctBy { it.content }
    .take(3)
    .toList()

internal fun visibleClipboards(top: Int, count: Int): IntRange = top until minOf(count, top + 4)

// 距离、松手速度都按板宽归一化。一次手势只拿开或放回一块。
internal fun releasedClipboard(top: Int, count: Int, drag: Float, velocity: Float): Int {
    val step = when {
        drag > 0 && (drag >= .23f || velocity > 1.25f) -> 1
        drag < 0 && (drag <= -.23f || velocity < -1.25f) -> -1
        else -> 0
    }
    return (top + step).coerceIn(0, count - 1)
}

internal data class ClipboardPose(val shiftX: Dp, val shiftY: Dp, val tilt: Float)

// 各块板以自己的位置为准，拿开上层时，下面的板子和夹子都留在原处。
private val deskPoses = listOf(
    ClipboardPose((-6).dp, 10.dp, -3.5f),
    ClipboardPose(15.dp, (-9).dp, 11.5f),
    ClipboardPose((-17).dp, (-7).dp, -12f),
    ClipboardPose(5.dp, (-23).dp, 3.5f),
    ClipboardPose(16.dp, 14.dp, -8.5f),
    ClipboardPose((-14).dp, 4.dp, 8.5f),
)

internal class ZineClipboardLayout(board: ZineStickyBoard, width: Dp, fontScale: Float) {
    val notes = board.notes
    val marginWidth = if (width >= 242.dp * fontScale.coerceAtLeast(1f)) {
        (width * .24f).coerceIn(66.dp, 106.dp)
    } else 0.dp
    val deckWidth = width - marginWidth
    val compact = deckWidth < 206.dp || fontScale > 1.3f
    val cardWidth = (deckWidth * .78f).coerceAtMost(268.dp)
    val cardHeight = (cardWidth * .9f).coerceIn(145.dp, 205.dp) + 32.dp * (fontScale - 1f).coerceIn(0f, 1f)
    val stageHeight = cardHeight + 62.dp
    val frame = if (compact) 5.dp else 7.dp
    val gutter = if (compact) 19.dp else 24.dp
    val boardTop = 10.dp
    val paperInsetTop = 7.dp
    val clipWidth = if (compact) 58.dp else 80.dp
    val clipHeight = if (compact) 22.dp else 26.dp
    val paperHeadroom = clipHeight - boardTop - paperInsetTop + 5.dp

    fun poseAt(index: Int): ClipboardPose {
        val pose = deskPoses[index % deskPoses.size]
        val seed = notes[index].tiltSeed
        val tilt = (pose.tilt + (Math.floorMod(seed, 5) - 2) * .44f) *
            (.74f * deckWidth.value / cardHeight.value).coerceAtMost(1f)
        // 用旋转后的外接矩形限制位移，小屏和大字号下留出阴影，避免碰到页边短评。
        val radians = Math.toRadians(abs(tilt.toDouble()))
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        val dx = ((deckWidth - cardWidth * c - cardHeight * s) / 2 - 4.dp).coerceAtLeast(0.dp)
        val dy = ((stageHeight - cardHeight * c - cardWidth * s) / 2 - 4.dp).coerceAtLeast(0.dp)
        return ClipboardPose(pose.shiftX.coerceIn(-dx, dx), pose.shiftY.coerceIn(-dy, dy), tilt)
    }
}
