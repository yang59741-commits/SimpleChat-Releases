package com.simplechat.app.ui.adventure

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** 输入框里的两种括号。手打的全角括号和半角一样算，与 AdventureBubbleParser 保持一致。 */
internal enum class AdventureBracket(val open: Char, val close: Char, @StringRes val label: Int) {
    THOUGHT('(', ')', R.string.adventure_input_thought),
    ACTION('[', ']', R.string.adventure_input_action),
}

private const val Openers = "([（［"
private const val Closers = ")]）］"

/** 选区完整落在哪对括号里，以及右括号的位置。括号不跨行。 */
internal fun TextFieldValue.adventureBracketAtCursor(): Pair<AdventureBracket, Int>? {
    for (i in selection.min - 1 downTo 0) {
        val c = text[i]
        if (c == '\n' || c in Closers) return null
        val kind = Openers.indexOf(c)
        if (kind < 0) continue
        val close = text.indexOf(Closers[kind], startIndex = i + 1)
        if (close < selection.max || text.substring(i, close).contains('\n')) return null
        return AdventureBracket.entries[kind % 2] to close
    }
    return null
}

/** 括号外：插入或包住选中文字。已在同类括号里：跳到括号外。在另一类里：先跳出再插入，不嵌套。 */
internal fun TextFieldValue.tapAdventureBracket(bracket: AdventureBracket): TextFieldValue {
    val (current, close) = adventureBracketAtCursor()
        ?: return wrapAdventureSelection(bracket.open, bracket.close)
    val outside = TextFieldValue(text, selection = TextRange(close + 1))
    return if (current == bracket) outside else outside.wrapAdventureSelection(bracket.open, bracket.close)
}

private fun AdventureBracket.ink(dark: Boolean) = when (this) {
    AdventureBracket.THOUGHT -> if (dark) Color(0xFFC9B3EA) else Color(0xFF6B5195)
    AdventureBracket.ACTION -> if (dark) Color(0xFFE0B483) else Color(0xFF8A5528)
}

private fun AdventureBracket.paper(dark: Boolean) = when (this) {
    AdventureBracket.THOUGHT -> if (dark) Color(0xFF43375A) else Color(0xFFE7DEF3)
    AdventureBracket.ACTION -> if (dark) Color(0xFF533E26) else Color(0xFFF8E0BF)
}

private val TintedPair = Regex("""\([^)\n]*\)|（[^）\n]*）|\[[^\]\n]*]|［[^］\n]*］""")

/** 输入框与聊天气泡共用同一套括号配色：心理用紫色，动作用棕色，扫一眼就分得清。 */
internal fun adventureTintedText(text: String, dark: Boolean): androidx.compose.ui.text.AnnotatedString =
    buildAnnotatedString {
        append(text)
        for (match in TintedPair.findAll(text)) {
            val kind = AdventureBracket.entries[Openers.indexOf(match.value.first()) % 2]
            addStyle(SpanStyle(color = kind.ink(dark)), match.range.first, match.range.last + 1)
        }
    }

/** 输入时就给括号内容上色，和对应的索引贴同色；只改颜色，不改文字和光标位置。 */
@Composable
internal fun rememberAdventureBracketTint(): VisualTransformation {
    val dark = LocalIsDarkTheme.current
    return remember(dark) {
        VisualTransformation { source ->
            TransformedText(adventureTintedText(source.text, dark), OffsetMapping.Identity)
        }
    }
}

private val TabRowHeight = 48.dp
private val TabTuck = 9.dp
private val TabShape = RoundedCornerShape(topStart = 11.dp, topEnd = 12.dp)

/** 两枚索引贴，下沿塞在输入框背后。光标在哪种括号里，哪一枚就探高一截。 */
@Composable
internal fun AdventureBracketTabs(
    draft: AdventureDraft,
    onTap: (AdventureBracket) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by remember(draft) { derivedStateOf { draft.field.adventureBracketAtCursor()?.first } }
    Row(
        modifier = modifier
            // 裁掉藏在半透明输入框背后的下沿。
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, (placeable.height - TabTuck.roundToPx()).coerceAtLeast(0)) {
                    placeable.place(0, 0)
                }
            }
            .padding(start = 44.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        AdventureBracket.entries.forEach { bracket ->
            AdventureBracketTab(bracket, active = current == bracket, onClick = { onTap(bracket) })
        }
    }
}

@Composable
private fun AdventureBracketTab(bracket: AdventureBracket, active: Boolean, onClick: () -> Unit) {
    val dark = LocalIsDarkTheme.current
    val ink = bracket.ink(dark)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val height by animateDpAsState(
        targetValue = if (active) TabRowHeight else if (pressed) 38.dp else 41.dp,
        animationSpec = tween(if (rememberMotionEnabled()) 160 else 0, easing = MotionEasing),
        label = "adventureBracketTab",
    )
    Box(
        modifier = Modifier
            .height(TabRowHeight)
            .selectable(
                selected = active,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier = Modifier
                .height(height)
                .background(bracket.paper(dark), TabShape)
                .crayonBorder(
                    TabShape,
                    color = ink.copy(alpha = 0.52f),
                    width = 1.4.dp,
                    seed = 41 + bracket.ordinal * 9,
                    wobble = 0.6f,
                    growing = true,
                )
                .padding(start = 12.dp, end = 12.dp, bottom = TabTuck),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            BracketStroke(bracket, ink, mirrored = false)
            Text(
                text = stringResource(bracket.label),
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = ink,
                maxLines = 1,
            )
            BracketStroke(bracket, ink, mirrored = true)
        }
    }
}

@Composable
private fun BracketStroke(bracket: AdventureBracket, color: Color, mirrored: Boolean) {
    Canvas(Modifier.size(width = 8.dp, height = 18.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.78f, h * 0.06f)
            if (bracket == AdventureBracket.THOUGHT) {
                quadraticTo(-w * 0.22f, h * 0.5f, w * 0.78f, h * 0.94f)
            } else {
                lineTo(w * 0.26f, h * 0.08f)
                lineTo(w * 0.22f, h * 0.92f)
                lineTo(w * 0.76f, h * 0.94f)
            }
        }
        scale(scaleX = if (mirrored) -1f else 1f, scaleY = 1f) {
            drawPath(path, color, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
