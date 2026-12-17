package com.simplechat.app.ui.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.markdown.LocalDiagramViewport
import com.simplechat.app.ui.markdown.LocalFormulaFadeColor
import com.simplechat.app.ui.markdown.LocalReadingBodyStyle
import com.simplechat.app.ui.markdown.MarkdownWithMath
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.markdownBodyStyle

@Composable
internal fun readingBodyStyle(systemFont: Boolean = true, spacing: Float = 1.8f): TextStyle {
    val body = markdownBodyStyle(LocaleHelper.isCjkUi(LocalContext.current))
    return body.copy(
        fontFamily = if (systemFont) FontFamily.Default else body.fontFamily,
        lineHeight = (body.fontSize.value * spacing).sp,
    )
}

@Composable
internal fun FocusReadingDialog(
    text: String,
    onCopy: () -> Unit,
    onSpeak: (() -> Unit)?,
    speaking: Boolean,
    loading: Boolean,
    onDismiss: () -> Unit,
) {
    var settings by rememberSaveable { mutableStateOf(false) }
    var systemFont by rememberSaveable { mutableStateOf(true) }
    var size by rememberSaveable { mutableIntStateOf(18) }
    var spacing by rememberSaveable { mutableIntStateOf(1) }
    var tint by rememberSaveable { mutableIntStateOf(0) }
    val dark = LocalIsDarkTheme.current
    val paper = when (tint) {
        1 -> if (dark) Color(0xFF342B23) else Color(0xFFFFF2D7)
        2 -> if (dark) Color(0xFF202F2B) else Color(0xFFE6F2E7)
        else -> MaterialTheme.colorScheme.background
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ApplyDialogSystemBars()
        Surface(color = paper, contentColor = MaterialTheme.colorScheme.onBackground) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.Close, stringResource(R.string.action_close))
                    }
                    Text(
                        stringResource(R.string.focus_reading_title),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onCopy) {
                        Icon(AppIcons.Copy, stringResource(R.string.action_copy))
                    }
                    if (onSpeak != null) {
                        IconButton(onClick = onSpeak) {
                            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(
                                if (speaking) AppIcons.Stop else AppIcons.Volume,
                                stringResource(if (speaking) R.string.tts_stop else R.string.tts_speak),
                            )
                        }
                    }
                    IconToggleButton(checked = settings, onCheckedChange = { settings = it }) {
                        Icon(AppIcons.Sliders, stringResource(R.string.focus_options))
                    }
                }
                if (settings) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { size-- }, enabled = size > 14) { Text("A−") }
                        Text(size.toString())
                        TextButton(onClick = { size++ }, enabled = size < 28) { Text("A+") }
                        TextButton(onClick = { systemFont = !systemFont }) {
                            Text(stringResource(if (systemFont) R.string.focus_system else R.string.focus_kai))
                        }
                        TextButton(onClick = { spacing = (spacing + 1) % 3 }) {
                            Text(stringResource(R.string.focus_spacing, arrayOf("1.5", "1.8", "2.1")[spacing]))
                        }
                        TextButton(onClick = { tint = (tint + 1) % 3 }) {
                            Text(stringArrayResource(R.array.focus_papers)[tint])
                        }
                    }
                }
                val body = readingBodyStyle(systemFont, 1.5f + 0.3f * spacing)
                val density = LocalDensity.current
                // 缩放整个 Markdown 区域，公式与标题也跟随正文，导航栏保持原尺寸。
                val scale = remember(density, size, body.fontSize) {
                    Density(density.density, density.fontScale * size / body.fontSize.value)
                }
                CompositionLocalProvider(
                    LocalDensity provides scale,
                    LocalReadingBodyStyle provides body,
                    LocalFormulaFadeColor provides paper,
                    LocalDiagramViewport provides null,
                ) {
                    MarkdownWithMath(
                        text,
                        Modifier.widthIn(max = 760.dp).fillMaxWidth().weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}
