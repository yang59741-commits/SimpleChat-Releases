package com.simplechat.app.ui.markdown

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.simplechat.app.R
import com.simplechat.app.ui.chat.copyToClipboard
import com.simplechat.app.ui.chat.preferHorizontalScroll
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

private fun tsvValue(value: String): String =
    if (value.any { it == '\t' || it == '\n' || it == '"' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

internal fun tableClipboardText(markdown: String, rows: List<List<String>>, asMarkdown: Boolean): String =
    if (asMarkdown) markdown.replace(TableCellBreak.toString(), "<br>")
    else rows.joinToString("\n") { row ->
        row.joinToString("\t") { tsvValue(it.replace(TableCellBreak, '\n')) }
    }

@Composable
internal fun JournalMarkdownTable(
    model: MarkdownComponentModel,
    renderCell: @Composable (ASTNode, TextStyle, Float) -> Unit,
) {
    val source = model.content
    val rows = remember(model.node) {
        model.node.children.map { row -> row.children.filter { it.type == GFMTokenTypes.CELL } }.filter { it.isNotEmpty() }
    }
    val columns = rows.firstOrNull()?.size ?: return
    val markdown = remember(model.node, source) { source.substring(model.node.startOffset, model.node.endOffset) }
    val values = remember(rows, source) {
        rows.map { cells -> List(columns) { index ->
            cells.getOrNull(index)?.let { source.substring(it.startOffset, it.endOffset).trim().replace("\\|", "|") }.orEmpty()
        } }
    }
    val aligns = remember(markdown) {
        markdown.lineSequence().drop(1).firstOrNull().orEmpty().trim().trim('|').split('|').map {
            val marker = it.trim()
            when {
                marker.startsWith(':') && marker.endsWith(':') -> TextAlign.Center
                marker.endsWith(':') -> TextAlign.End
                else -> TextAlign.Start
            }
        }
    }
    val lengths = remember(values) {
        List(columns) { col ->
            values.maxOf { row -> row[col].take(32).fold(0) { width, char -> width + if (char.code > 255) 2 else 1 } }
                .coerceIn(8, 30)
        }
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val padding = LocalMarkdownDimens.current.tableCellPadding
    val background = LocalMarkdownColors.current.tableBackground
    val density = LocalDensity.current
    val table: @Composable (Boolean) -> Unit = { fullscreen ->
        Column(
            Modifier.fillMaxWidth()
                .background(background, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, colors.crayonLine.copy(alpha = .35f), width = 1.dp, wobble = .35f)
                .padding(2.dp),
        ) {
            TableHeader(
                rowCount = rows.size,
                columnCount = columns,
                fullscreen = fullscreen,
                onToggle = { expanded = !fullscreen },
                onCopy = { asMarkdown -> copyToClipboard(context, tableClipboardText(markdown, values, asMarkdown)) },
            )
            BoxWithConstraints(Modifier.fillMaxWidth().then(
                if (fullscreen) Modifier.weight(1f).verticalScroll(rememberScrollState()) else Modifier,
            )) {
                val scroll = rememberScrollState()
                val minimum = lengths.map { (it * 7f * density.fontScale).dp + padding * 2 }
                val total = minimum.sumOf { it.value.toDouble() }.toFloat()
                val stretch = (maxWidth.value / total).coerceAtLeast(1f)
                Column(Modifier.fillMaxWidth().drawWithContent {
                    drawContent()
                    val w = 20.dp.toPx().coerceAtMost(size.width / 2f)
                    if (scroll.canScrollBackward) drawRect(
                        Brush.horizontalGradient(listOf(background, Color.Transparent), 0f, w), size = Size(w, size.height))
                    if (scroll.canScrollForward) drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, background), size.width - w, size.width),
                        topLeft = Offset(size.width - w, 0f), size = Size(w, size.height))
                }.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward }
                    .horizontalScroll(scroll)) {
                    rows.forEachIndexed { rowIndex, cells ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            for (col in 0 until columns) {
                                val width = minimum[col] * stretch
                                Box(Modifier.width(width).padding(padding).semantics {
                                    if (rowIndex == 0) heading()
                                    collectionItemInfo = CollectionItemInfo(rowIndex, 1, col, 1)
                                }) {
                                    cells.getOrNull(col)?.let { cell ->
                                        val style = model.typography.table.copy(
                                            textAlign = aligns.getOrElse(col) { TextAlign.Start },
                                            fontWeight = if (rowIndex == 0) FontWeight.Bold else model.typography.table.fontWeight,
                                        )
                                        renderCell(cell, style, with(density) { (width - padding * 2).toPx() })
                                    }
                                }
                            }
                        }
                        if (rowIndex == 0) HorizontalDivider(Modifier.width((total * stretch).dp), color = colors.outline)
                    }
                }
            }
        }
    }
    table(false)
    if (expanded) Dialog(onDismissRequest = { expanded = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ApplyDialogSystemBars()
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding()) { table(true) }
    }
}

@Composable
private fun TableHeader(
    rowCount: Int,
    columnCount: Int,
    fullscreen: Boolean,
    onToggle: () -> Unit,
    onCopy: (asMarkdown: Boolean) -> Unit,
) {
    val colors = LocalChatColors.current
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val toggleLabel = stringResource(if (fullscreen) R.string.action_close else R.string.table_expand)
    Row(
        Modifier.fillMaxWidth()
            .background(colors.fieldBackground, RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp))
            .padding(end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .clickable(interactionSource = null, indication = null, onClickLabel = toggleLabel, onClick = onToggle)
                .heightIn(min = 48.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (fullscreen) {
                Icon(AppIcons.ChevronLeft, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
            } else {
                val accent = colors.sayText
                Canvas(
                    Modifier.size(17.dp, 16.dp)
                        .crayonBorder(RoundedCornerShape(3.dp), ink, width = 1.3.dp, wobble = .25f),
                ) {
                    val inset = 1.5.dp.toPx()
                    val stroke = 1.1.dp.toPx()
                    val w = size.width
                    val h = size.height
                    drawRect(accent.copy(alpha = .3f), Offset(inset, inset), Size(w - 2 * inset, h * .25f))
                    drawLine(ink, Offset(inset, h * .36f), Offset(w - inset, h * .35f), stroke, StrokeCap.Round)
                    drawLine(ink, Offset(inset, h * .64f), Offset(w - inset, h * .65f), stroke, StrokeCap.Round)
                    drawLine(ink, Offset(w * .4f, h * .36f), Offset(w * .38f, h - inset), stroke, StrokeCap.Round)
                }
            }
            Text(
                if (fullscreen) toggleLabel else stringResource(R.string.table_size, rowCount, columnCount),
                style = MaterialTheme.typography.labelMedium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TableCopySticker(onCopy)
    }
}

@Composable
private fun TableCopySticker(onCopy: (asMarkdown: Boolean) -> Unit) {
    val colors = LocalChatColors.current
    val markdownLabel = stringResource(R.string.table_copy_markdown)
    var copied by remember { mutableStateOf(false) }
    if (copied) LaunchedEffect(Unit) {
        delay(1500)
        copied = false
    }
    fun copy(asMarkdown: Boolean) {
        onCopy(asMarkdown)
        copied = true
    }
    val fill = if (copied) CrayonMossLight.copy(alpha = .28f) else colors.emphasisHighlight
    Row(
        modifier = Modifier.padding(vertical = 7.dp).widthIn(min = 80.dp)
            .semantics { onLongClick(label = markdownLabel, action = null) }
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = fill.compositeOver(colors.card),
                borderWidth = SoftLineWidth,
                borderColor = colors.softLine,
                shadowX = 1.5.dp,
                shadowY = 2.dp,
                wobble = .4f,
                onClickLabel = stringResource(R.string.table_copy),
                onClick = { copy(false) },
                onLongClick = { copy(true) },
            )
            .heightIn(min = 31.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = if (copied) AppIcons.Check else AppIcons.Copy,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(15.dp),
        )
        Text(
            stringResource(if (copied) R.string.md_copied else R.string.action_copy),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
