package com.simplechat.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/** 布局时记录、长按时读取。多段 Markdown 和贴纸之间的文字分别计数，不触发重组。 */
internal class MessageBodyLines {
    var total = 0
        private set
    var blockCount = 0
    val isShort: Boolean get() = blockCount == 0 && total in 1..2

    inner class Part {
        private var lines = 0

        fun update(lineCount: Int) {
            total += lineCount - lines
            lines = lineCount
        }
    }
}

internal val LocalMessageBodyLines = staticCompositionLocalOf<MessageBodyLines?> { null }

@Composable
internal fun rememberMessageLinePart(
    lines: MessageBodyLines? = LocalMessageBodyLines.current,
): MessageBodyLines.Part? {
    if (lines == null) return null
    val part = remember(lines) { lines.Part() }
    DisposableEffect(part) {
        onDispose { part.update(0) }
    }
    return part
}

/** 表格、独立公式和代码卡片没有可相加的正文行数，保留侧边操作。 */
@Composable
internal fun MarkMessageBlock() {
    val lines = LocalMessageBodyLines.current ?: return
    DisposableEffect(lines) {
        lines.blockCount++
        onDispose { lines.blockCount-- }
    }
}
