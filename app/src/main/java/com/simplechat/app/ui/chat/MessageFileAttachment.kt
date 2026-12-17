package com.simplechat.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Attachments
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.theme.WenKai
import kotlinx.coroutines.Dispatchers

internal data class MessageFileLabel(val title: String, val format: String)

internal fun Attachment.messageFileLabel(): MessageFileLabel {
    val suffix = name.substringAfterLast('.', "")
    val extension = suffix.takeIf {
        name.length > it.length + 1 && (it.length in 1..5 || it.equals("markdown", true)) &&
            it.first().isLetter() && it.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' }
    }
    val title = if (extension == null) name else name.substringBeforeLast('.')
    val format = when {
        extension.equals("markdown", true) -> "MD"
        extension != null -> extension.uppercase()
        mime == "text/markdown" -> "MD"
        else -> OriginalFileImport.extensionForMime(mime)?.uppercase() ?: "TXT"
    }
    return MessageFileLabel(title, format)
}

// 同屏多段视频串行取帧，避免滚动时同时打开多个硬件解码器。
private val videoThumbnails = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun fileInfoLabel(file: Attachment, label: MessageFileLabel): String =
    if (file.isOriginal) {
        stringResource(R.string.chat_original_summary, label.format, Attachments.formatSize(file.sizeBytes))
    } else stringResource(R.string.attach_char_count, file.data.length)

@Composable
internal fun MessageFileAttachment(file: Attachment, onClick: () -> Unit) {
    val label = remember(file.name, file.mime) { file.messageFileLabel() }
    val ink = MaterialTheme.colorScheme.onSurface
    val info = fileInfoLabel(file, label)
    Box(
        Modifier.widthIn(max = 312.dp).fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = file.name
                stateDescription = info
            },
    ) {
        Box(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            when {
                file.isOriginal && file.mime.startsWith("audio/") ->
                    IllustratedFile(R.drawable.chat_file_vinyl, label.title, info, ink)
                file.isOriginal && file.mime.startsWith("video/") ->
                    VideoAttachment(file, label.title, info, ink)
                else -> DocumentSpine(label)
            }
        }
    }
}

@Composable
private fun DocumentSpine(label: MessageFileLabel) {
    val gilding = TextStyle(
        color = Color(0xFFFFF2C8), fontFamily = WenKai, fontWeight = FontWeight.Bold,
        shadow = Shadow(Color(0xFF693329), Offset(0f, 1f), 1f),
    )
    Box(Modifier.fillMaxWidth()) {
        Image(
            painterResource(R.drawable.chat_file_spine), null, Modifier.matchParentSize(),
            contentScale = ContentScale.FillBounds,
        )
        // 对齐 312 宽矢量中的烫金分隔线，字号放大时由文字撑高书脊。
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(47f))
            FadingFileTitle(label.title, gilding.copy(fontSize = 16.sp), Modifier.weight(186f))
            Spacer(Modifier.weight(16f))
            BasicText(
                label.format, modifier = Modifier.weight(45f),
                style = gilding.copy(textAlign = TextAlign.Center),
                autoSize = TextAutoSize.StepBased(minFontSize = 4.sp, maxFontSize = 12.sp),
                maxLines = 1,
            )
            Spacer(Modifier.weight(18f))
        }
    }
}

@Composable
private fun IllustratedFile(art: Int, title: String, info: String, ink: Color) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(art), null, Modifier.fillMaxWidth(.36f))
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FadingFileTitle(title, mediaTitleStyle(ink))
            FileInfo(info, ink)
        }
    }
}

@Composable
private fun VideoAttachment(file: Attachment, title: String, info: String, ink: Color) {
    val context = LocalContext.current
    val film = rememberAttachmentThumbnail(file, "film", videoThumbnails) {
        decodeChatFilmstrip(AttachmentFiles.resolveFile(context, file), file.data)?.asImageBitmap()
    }
    if (film == LoadedImage.Missing) {
        IllustratedFile(R.drawable.chat_file_vhs, title, info, ink)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val strip = Modifier.fillMaxWidth().aspectRatio(312f / 69f)
        if (film is LoadedImage.Ready) {
            Image(film.bitmap, null, strip, contentScale = ContentScale.FillBounds)
        } else {
            Row(strip.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(3) {
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(ink.copy(alpha = .1f), RoundedCornerShape(3.dp)))
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
            if (maxWidth < 176.dp * LocalDensity.current.fontScale) {
                Column {
                    FadingFileTitle(title, mediaTitleStyle(ink))
                    FileInfo(info, ink)
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FadingFileTitle(title, mediaTitleStyle(ink), Modifier.weight(1f))
                    FileInfo(info, ink)
                }
            }
        }
    }
}

@Composable
private fun mediaTitleStyle(ink: Color) =
    MaterialTheme.typography.titleMedium.copy(color = ink, fontWeight = FontWeight.SemiBold)

@Composable
private fun FileInfo(info: String, ink: Color) {
    val style = MaterialTheme.typography.labelMedium
    BasicText(
        info, style = style.copy(color = ink.copy(alpha = .78f)), maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = style.fontSize),
    )
}

@Composable
internal fun FadingFileTitle(
    title: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
) {
    var overflow by remember(title) { mutableStateOf(false) }
    val fade = if (!overflow) Modifier else Modifier
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val colors = listOf(Color.Black, Color.Transparent)
            val mask = if (vertical) Brush.verticalGradient(
                colors, startY = size.height * .75f, endY = size.height,
            ) else Brush.horizontalGradient(
                colors,
                startX = size.width - minOf(32.dp.toPx(), size.width / 3f),
                endX = size.width,
            )
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }
    Text(
        title, modifier.then(fade), style = style, maxLines = if (vertical) Int.MAX_VALUE else 1, softWrap = false,
        overflow = TextOverflow.Clip, onTextLayout = { overflow = it.hasVisualOverflow },
    )
}
