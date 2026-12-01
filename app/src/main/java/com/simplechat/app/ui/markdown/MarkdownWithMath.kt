package com.simplechat.app.ui.markdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Display equations retain their own row. Inline equations are measured by the same
 * native LaTeX engine and inserted into the surrounding Markdown paragraph. */
@Composable
fun MarkdownWithMath(
    content: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
) {
    val parts = remember(content) { markdownMathParts(content) }
    val single = parts.singleOrNull()
    if (single is MathPart.Prose) {
        MarkdownBody(single.text, modifier, streaming, streaming, single.formulas)
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.forEachIndexed { index, part ->
                when (part) {
                    is MathPart.Prose -> {
                        val tail = streaming && index == parts.lastIndex
                        MarkdownBody(part.text, Modifier, tail, tail, part.formulas)
                    }
                    is MathPart.Display -> DisplayFormula(
                        tex = part.tex,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

internal val LatexFontSize = 17.sp
