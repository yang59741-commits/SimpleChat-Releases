package com.simplechat.app.zine

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.StickerArt
import com.simplechat.app.stickers.StickerPart
import com.simplechat.app.ui.common.CharacterKitStore

internal data class JournalLine(val text: AnnotatedString, val body: String, val art: List<AlieSticker>)

internal fun journalLine(raw: String, unavailable: String, chinese: Boolean): JournalLine {
    // 消息摘要和手动选区都可能在贴纸标记中间截断。
    val visible = AlieStickers.interruptedText(raw).ifBlank { unavailable }
    val parts = AlieStickers.inlineParts(visible, unavailable)
    val art = mutableListOf<AlieSticker>()
    val body = StringBuilder()
    // 视觉上将贴纸移到页边，读屏仍按它们在原句中的位置朗读。
    val text = buildAnnotatedString {
        for (part in parts) when (part) {
            is StickerPart.Text -> {
                append(part.value)
                body.append(part.value)
            }
            is StickerPart.Art -> {
                val sticker = part.sticker
                art += sticker
                append(if (chinese) sticker.label else sticker.englishLabel)
            }
        }
    }
    return JournalLine(text, if (art.isEmpty()) text.text else body.toString().trim(), art)
}

internal data class StickerPose(val x: Int, val y: Int, val tilt: Float)

private val straight = StickerPose(0, 0, 0f)
private val paperPoses = listOf(
    StickerPose(-2, -2, -6f), StickerPose(1, 2, 5f), StickerPose(-2, 1, -3f), StickerPose(2, -2, 7f),
)

internal fun journalStickerPose(sticker: AlieSticker, seed: Long, index: Int, overrideActive: Boolean): StickerPose {
    if (sticker.isCustom || overrideActive) return straight
    val phase = (seed + seed / 1000).toInt() + sticker.id.last().code + index
    return paperPoses[Math.floorMod(phase, paperPoses.size)]
}

internal data class StickerLane(val width: Dp, val cell: Dp)

internal fun journalStickerLane(width: Dp, count: Int, hasBody: Boolean): StickerLane {
    val available = if (hasBody) width * 0.40f else width
    val columns = when {
        !hasBody && count >= 3 && available >= 150.dp -> 3
        count >= 2 && available >= 80.dp -> 2
        else -> 1
    }
    val lane = minOf(available, if (columns == 1) 76.dp else 60.dp * columns)
    // 预留像素取整空间，避免两张贴纸刚好等宽却被挤成两行。
    return StickerLane(lane, if (columns == 1) lane else (lane - 1.dp) / columns)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JournalStickerText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = Int.MAX_VALUE,
    seed: Long = 0,
    heading: (@Composable () -> Unit)? = null,
) {
    val line = if (AlieStickers.mayContainSticker(text)) {
        val custom by AlieStickers.customFlow.collectAsState()
        val unavailable = stringResource(R.string.daily_sticker_missing)
        val chinese = LocalConfiguration.current.locales[0].language == "zh"
        remember(text, custom, unavailable, chinese) { journalLine(text, unavailable, chinese) }
    } else null
    if (line == null || line.art.isEmpty()) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            heading?.invoke()
            Text(line?.body ?: text, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val context = LocalContext.current
    val kit by remember(context) { CharacterKitStore.get(context).state }.collectAsState()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val (width, cell) = journalStickerLane(maxWidth, line.art.size, line.body.isNotEmpty() || heading != null)
        val edge = cell - minOf(16.dp, cell * 0.32f)
        Row(Modifier.fillMaxWidth()) {
            Column(
                Modifier.weight(1f).align(if (heading == null && line.art.size == 1) Alignment.CenterVertically else Alignment.Top),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                heading?.invoke()
                if (line.body.isNotEmpty()) {
                    Text(line.body, Modifier.clearAndSetSemantics { this.text = line.text }, color = color, style = style,
                        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                }
            }
            FlowRow(
                modifier = Modifier.width(width).align(if (heading == null) Alignment.Top else Alignment.CenterVertically)
                    .clearAndSetSemantics { if (line.body.isEmpty()) this.text = line.text },
                horizontalArrangement = Arrangement.End,
            ) {
                line.art.forEachIndexed { index, sticker ->
                    val pose = journalStickerPose(sticker, seed, index, kit.overrideVersion != 0L)
                    Box(Modifier.size(cell), contentAlignment = Alignment.Center) {
                        StickerArt(sticker, Modifier.size(edge).offset(pose.x.dp, pose.y.dp).rotate(pose.tilt), sizeHint = edge)
                    }
                }
            }
        }
    }
}
