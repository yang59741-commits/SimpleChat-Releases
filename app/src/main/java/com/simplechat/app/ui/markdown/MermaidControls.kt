package com.simplechat.app.ui.markdown

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import android.webkit.WebView
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.ui.chat.copyToClipboard
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun CopyDiagramSource(code: String) {
    val context = LocalContext.current
    IconCircleButton(AppIcons.Copy, stringResource(R.string.action_copy),
        onClick = { copyToClipboard(context, code) }, size = 38.dp)
}

@Composable
internal fun MermaidViewer(code: String, onDismiss: () -> Unit) {
    val colors = LocalChatColors.current
    var view by remember { mutableStateOf<WebView?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(colors.pageBackground).navigationBarsPadding()) {
            SettingsTopBar(title = stringResource(R.string.mermaid_label), onBack = onDismiss, action = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WebPreviewImageActions(view, diagram = true)
                }
            })
            MermaidDiagram(
                code,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                fullScreen = true,
                onWebView = { view = it },
            )
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.mermaid_zoom_out),
                    modifier = Modifier.clickable(role = Role.Button) { view?.evaluateJavascript("diagramZoom(0.8)", null) }.minimumInteractiveComponentSize().padding(12.dp),
                    color = colors.sayText,
                )
                Text(
                    stringResource(R.string.mermaid_fit),
                    modifier = Modifier.clickable(role = Role.Button) { view?.evaluateJavascript("diagramFit()", null) }.minimumInteractiveComponentSize().padding(12.dp),
                    color = colors.sayText,
                )
                Text(
                    stringResource(R.string.mermaid_zoom_in),
                    modifier = Modifier.clickable(role = Role.Button) { view?.evaluateJavascript("diagramZoom(1.25)", null) }.minimumInteractiveComponentSize().padding(12.dp),
                    color = colors.sayText,
                )
            }
            Text(
                stringResource(R.string.mermaid_gestures),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
            )
        }
    }
}

/** 图表 / 代码 两种形态的切换头（对齐官方的「图表 · 代码」）。 */
@Composable
fun MermaidHeader(
    showDiagram: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onExpand: (() -> Unit)? = null,
    code: String? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.mermaid_label),
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                if (showDiagram) R.string.mermaid_show_code else R.string.mermaid_show_diagram,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = colors.sayText,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onToggle)
                .minimumInteractiveComponentSize()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        if (code != null) CopyDiagramSource(code)
        if (showDiagram && onExpand != null) {
            Text(
                stringResource(R.string.mermaid_expand),
                style = MaterialTheme.typography.labelMedium,
                color = colors.sayText,
                modifier = Modifier.clickable(role = Role.Button, onClick = onExpand)
                    .minimumInteractiveComponentSize().padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
