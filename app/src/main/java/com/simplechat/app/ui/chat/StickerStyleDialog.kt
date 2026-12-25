package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.media.StickerDesign
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.StickerDesignFields

/** 聊天里的临时调整只回写当前草稿，和方案库的保存操作分开。 */
@Composable
internal fun StickerStyleDialog(
    initial: StickerDesign,
    fixedSubject: Boolean,
    onDismiss: () -> Unit,
    onApply: (StickerDesign) -> Unit,
) {
    var design by remember { mutableStateOf(initial) }
    var importing by remember { mutableStateOf(false) }
    JournalDialog(
        onDismissRequest = { if (!importing) onDismiss() },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.sticker_tune_customize),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
            )
            StickerDesignFields(
                design, onChange = { design = it }, enabled = !importing,
                onLoading = { importing = it }, showCharacter = !fixedSubject,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss, enabled = !importing)
            JournalDialogAction(
                stringResource(R.string.action_ok), primary = true, enabled = !importing,
                onClick = { onApply(design) },
            )
        }
    }
}
