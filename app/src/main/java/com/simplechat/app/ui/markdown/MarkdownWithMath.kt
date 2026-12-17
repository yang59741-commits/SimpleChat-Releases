package com.simplechat.app.ui.markdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.MarkMessageBlock
import com.simplechat.app.ui.theme.SimpleChatTypography

/** Display equations retain their own row. Inline equations are measured by the same
 * native LaTeX engine and inserted into the surrounding Markdown paragraph. */
@Composable
fun MarkdownWithMath(
    content: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
) {
    val streamingSplitter = remember { StreamingMathSplitter() }
    val parts = remember(content, streaming) {
        if (streaming) {
            streamingSplitter.parts(content)
        } else {
            streamingSplitter.takeFinalParts(content)?.also { MarkdownMathCache.put(content, it) }
                ?: MarkdownMathCache.get(content)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEachIndexed { index, part ->
            key(index, part is MathPart.Display) {
                when (part) {
                    is MathPart.Prose -> {
                        val tail = streaming && index == parts.lastIndex
                        MarkdownBody(
                            part.text, Modifier, tail, tail, part.formulas,
                            completedProse = if (streaming) null else part,
                        )
                    }
                    is MathPart.Display -> {
                        MarkMessageBlock()
                        DisplayFormula(
                            tex = part.tex,
                            streaming = streaming,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Inline math matches Markdown body prose size (`17 * TypeScale 0.925 = 15.725sp`). */
internal val InlineFormulaFontSize = SimpleChatTypography.bodyLarge.fontSize

/** Display equations sit one step larger than body prose while scaling with [SimpleChatTypography]. */
internal val DisplayFormulaFontSize = (SimpleChatTypography.bodyLarge.fontSize.value * 1.12f).sp

internal val AnswerFormulaFontSize = (SimpleChatTypography.bodyLarge.fontSize.value * 1.30f).sp

internal val LatexFontSize = DisplayFormulaFontSize
