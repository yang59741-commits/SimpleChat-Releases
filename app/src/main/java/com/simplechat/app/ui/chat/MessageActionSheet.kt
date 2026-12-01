package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

/** 长按动作面板里的一格。点了先关面板再执行。 */
internal class MessageAction(
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

private val QuoteShape = RoundedCornerShape(12.dp)
private val ActIconShape = SketchShape(16.dp to 16.dp, 19.dp to 19.dp, 15.dp to 15.dp, 18.dp to 18.dp)
private const val ActColumns = 4

/**
 * 长按消息弹出的动作面板（demo `msgSheetHTML`）：
 * 抓手 → 这条消息的引用（最多三行）→ 四列图标格 → 整宽「取消」。
 */
@Composable
internal fun MessageActionSheet(
    quote: String,
    actions: List<MessageAction>,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    CrayonSheet(onDismiss = onDismiss) {
        val text = quote.trim()
        if (text.isNotEmpty()) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                color = colors.processText,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .background(colors.fieldBackground, QuoteShape)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.chunked(ActColumns).forEachIndexed { rowIndex, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.forEachIndexed { i, action ->
                        ActionTile(
                            action = action,
                            seed = 31 + rowIndex * ActColumns + i,
                            onClick = {
                                onDismiss()
                                action.onClick()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(ActColumns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        SheetButton(
            text = stringResource(R.string.action_cancel),
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
        )
    }
}

@Composable
private fun ActionTile(
    action: MessageAction,
    seed: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val tint = if (action.destructive) colors.danger else MaterialTheme.colorScheme.onSurface
    Column(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(colors.fieldBackground, ActIconShape)
                .crayonBorder(ActIconShape, width = 1.8.dp, seed = seed),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = action.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
            color = tint,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 局部自由选词弹窗：供用户从长回复里拖选并复制任意一句、链接或片段。 */
@Composable
internal fun SelectTextDialog(
    text: String,
    onCopyAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.msg_select_text),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Box(
            modifier = Modifier
                .padding(top = 12.dp)
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .background(colors.fieldBackground, QuoteShape)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            SelectionContainer {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 23.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_close), onClick = onDismiss)
            JournalDialogAction(
                text = stringResource(R.string.action_copy),
                primary = true,
                onClick = {
                    onCopyAll()
                    onDismiss()
                },
            )
        }
    }
}
