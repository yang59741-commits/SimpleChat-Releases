package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.FoldAnimMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import kotlinx.coroutines.delay

/**
 * 过程面板（深度思考 / 未来的工具调用）。
 *
 * 三态，**由思维链自己的进度驱动，而不是整条回复的进度**：
 *
 * 1. **思维链还在流**（[reasoningStreaming]）：demo `.peek` —— 标题行下面**只露一行**，
 *    每 0.78s 换成思考里最新写完的那一句，旧句往上滑走、新句从下面滑进来（[PeekLine]）。
 * 2. **思维链写完 + 折叠**：一行摘要「已思考（用时 8 秒）⌄」。
 * 3. **思维链写完 + 展开**：完整内容，高度不限。
 *
 * ⚠️ 判据是 [reasoningStreaming]（= 还在流 **且** 思维链没写完），
 * **不是**整条消息的 `streaming`。正文一开始写，思维链就结束了，
 * 那一刻就该折叠 —— 否则用户会在正文已经写了一大半时，
 * 还看到思考栏挂着「正在思考」的尾巴在滚。
 */
@Composable
fun ProcessPanel(
    reasoning: String,
    reasoningStreaming: Boolean,
    reasoningSeconds: Long?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
    reasoningTimerStartedAt: Long? = null,
) {
    val hasReasoningText = reasoning.isNotBlank()
    Column(
        modifier = modifier
            .then(if (hasReasoningText) Modifier.fillMaxWidth() else Modifier)
            // 流式期间只有一行窥视（或无正文的闭源思考标题行），高度固定，不需要尺寸动画；
            // 折叠 / 展开 / 思维链结束时的收缩走动画 —— 时长与气泡同一档。
            .then(
                if (reasoningStreaming || !hasReasoningText) {
                    Modifier
                } else {
                    Modifier.animateContentSize(tween(FoldAnimMs, easing = MotionEasing))
                },
            ),
    ) {
        // 与扩展通道**同一个**组件、同一套措辞（见 ThinkingHeader）
        ThinkingHeader(
            label = thinkingLabel(
                running = reasoningStreaming,
                seconds = reasoningSeconds?.coerceAtLeast(1),
            ),
            expanded = expanded && hasReasoningText,
            enabled = hasReasoningText,
            onToggle = onToggleExpand,
            running = reasoningStreaming,
            reasoningTimerStartedAt = reasoningTimerStartedAt,
        )

        when {
            reasoningStreaming && !expanded && hasReasoningText -> {
                Spacer(Modifier.size(6.dp))
                PeekLine(reasoning)
            }
            expanded && hasReasoningText -> {
                Spacer(Modifier.size(8.dp))
                FullContent(reasoning)
                CollapseReasoningAction(onToggleExpand)
            }
            else -> Unit
        }
    }
}

/** [PeekLine] 当前显示的一句；[id] 只在换成**另一句**时才变（同一句写长了不重播动画）。 */
private data class Peek(val id: Int, val text: String)

private const val PeekIntervalMs = 780L
private const val PeekAnimMs = 320

/**
 * demo `.peek`：思考进行中的「一行窥视」。
 *
 * 高 21dp，左边一道 2.5dp 的思考竖线，里面只放**一句**：每 [PeekIntervalMs] 取一次
 * 思考里最新写完的那句（[peekFragment]）。换句时旧句向上滑出、新句从下面滑入；
 * 同一句只是变长时原地更新。关了系统动画就直接换字。
 *
 * 只排版一句话 —— 思考写到几千字也是常数开销。
 */
@Composable
internal fun PeekLine(reasoning: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val latest by rememberUpdatedState(reasoning)
    var peek by remember { mutableStateOf(Peek(0, peekFragment(reasoning))) }

    LaunchedEffect(Unit) {
        while (true) {
            val next = peekFragment(latest)
            val current = peek
            if (next != current.text && next.isNotEmpty()) {
                val sameSentence = next.startsWith(current.text) && current.text.isNotEmpty()
                peek = Peek(if (sameSentence) current.id else current.id + 1, next)
            }
            delay(PeekIntervalMs)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(21.dp)
            .clipToBounds()
            .drawBehind {
                val barWidth = 2.5.dp.toPx()
                drawRoundRect(
                    color = colors.processBar,
                    size = Size(barWidth, size.height),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                )
            }
            .padding(start = 12.5.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        AnimatedContent(
            targetState = peek,
            contentKey = { it.id },
            transitionSpec = {
                if (motion) {
                    (slideInVertically(tween(PeekAnimMs)) { it } + fadeIn(tween(PeekAnimMs)))
                        .togetherWith(slideOutVertically(tween(PeekAnimMs)) { -it } + fadeOut(tween(PeekAnimMs)))
                        .using(SizeTransform(clip = true))
                } else {
                    (fadeIn(tween(0)) togetherWith fadeOut(tween(0))).using(SizeTransform(clip = true))
                }
            },
            label = "peek",
        ) { state ->
            Text(
                text = state.text,
                style = ProcessTextStyle.copy(fontSize = 13.sp, lineHeight = 19.sp),
                color = colors.processText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val PeekSplit = Regex("(?<=[，。；！？!?;：:\\n])|(?<=\\. )")
private val PeekTerminators = "，。；！？!?;：:\n".toSet()

/**
 * 思考文本里「最新写完的那一句」，给 [PeekLine] 用。
 *
 * 只看末尾 400 字；按中文标点 / 换行切句。最后一段还没写完（没有句末标点）时取倒数第二段，
 * 免得窥视行里的字一个个往外蹦；整段都还没写完一句时退回半句。去掉 markdown 的 `**` 和行首 `#`。
 */
internal fun peekFragment(reasoning: String): String {
    if (reasoning.isBlank()) return ""
    val tail = if (reasoning.length > 400) reasoning.substring(reasoning.length - 400) else reasoning
    val parts = tail.split(PeekSplit)
        .map { it.replace("**", "").trim().trimStart('#').trim() }
        .filter { it.isNotEmpty() }
    if (parts.isEmpty()) return ""
    val trimmed = tail.trimEnd(' ', '\t')
    val complete = trimmed.isNotEmpty() && trimmed.last() in PeekTerminators
    return if (complete || parts.size == 1) parts.last() else parts[parts.size - 2]
}

/** 展开态：文字决定高度，竖线随文字绘制。 */
@Composable
private fun FullContent(reasoning: String) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val width = 2.5.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
                drawRoundRect(colors.processBar, Offset(x, 0f), Size(width, size.height), CornerRadius(width / 2f))
            }
            .padding(start = 12.5.dp),
    ) {
        remember(reasoning) { textChunks(reasoning) }.forEach { chunk ->
            Text(chunk, style = ProcessTextStyle, color = colors.processText)
        }
    }
}

@Composable
internal fun CollapseReasoningAction(onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(stringResource(R.string.chat_collapse_reasoning))
    }
}
