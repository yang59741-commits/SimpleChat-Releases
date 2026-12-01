package com.simplechat.app.ui.chat

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val stickerBitmaps = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

internal fun clearStickerBitmapCache() {
    stickerBitmaps.evictAll()
}

private val nightInk = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(
        .900f, .040f, .009f, 0f, 2f,
        .014f, .908f, .009f, 0f, 2f,
        .010f, .025f, .863f, 0f, 2f,
        0f, 0f, 0f, 1f, 0f,
    )),
)

@Composable
internal fun stickerArtLabel(sticker: AlieSticker): String =
    if (LocalConfiguration.current.locales[0].language == "zh") sticker.label else sticker.englishLabel

@Composable
fun StickerArt(sticker: AlieSticker, modifier: Modifier = Modifier) {
    val assets = LocalContext.current.assets
    var sample by remember { mutableIntStateOf(0) }
    val sampleSize = sample
    val key = "${sticker.artId}/$sampleSize"
    var bitmap by remember(key) { mutableStateOf(stickerBitmaps.get(key)) }
    LaunchedEffect(key, assets) {
        if (bitmap == null && sampleSize > 0) {
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            bitmap = withContext(Dispatchers.IO) {
                assets.open("stickers/alie/${sticker.artId}.webp").use { stream ->
                    requireNotNull(BitmapFactory.decodeStream(stream, null, options)).asImageBitmap().also { stickerBitmaps.put(key, it) }
                }
            }
        }
    }
    val night = LocalIsDarkTheme.current
    val shadow = LocalChatColors.current.hardShadow
    val shadowFilter = remember(shadow) { ColorFilter.tint(shadow) }
    val label = stickerArtLabel(sticker)
    Canvas(
        modifier = modifier
            .semantics { contentDescription = label }
            .onSizeChanged {
                val edge = minOf(it.width, it.height)
                sample = when {
                    edge <= 0 -> 0
                    edge <= 128 -> 4
                    edge <= 256 -> 2
                    else -> 1
                }
            },
    ) {
        bitmap?.let { art ->
            val edge = size.minDimension.roundToInt()
            val destination = IntSize(edge, edge)
            val offset = IntOffset((size.width.roundToInt() - edge) / 2, (size.height.roundToInt() - edge) / 2)
            drawImage(art, dstOffset = offset + IntOffset(2.dp.roundToPx(), 3.dp.roundToPx()),
                dstSize = destination, colorFilter = shadowFilter, filterQuality = FilterQuality.Medium)
            drawImage(art, dstOffset = offset, dstSize = destination,
                colorFilter = if (night) nightInk else null, filterQuality = FilterQuality.Medium)
        }
    }
}

private fun descriptionResource(id: String): Int? = when (id) {
    "alie_hug" -> R.string.sticker_art_alie_hug
    "alie_happy" -> R.string.sticker_art_alie_happy
    "alie_pat" -> R.string.sticker_art_alie_pat
    "alie_cheer" -> R.string.sticker_art_alie_cheer
    "alie_confused" -> R.string.sticker_art_alie_confused
    "alie_smug" -> R.string.sticker_art_alie_smug
    "alie_shy" -> R.string.sticker_art_alie_shy
    "alie_sweat" -> R.string.sticker_art_alie_sweat
    "alie_sad" -> R.string.sticker_art_alie_sad
    "alie_shock" -> R.string.sticker_art_alie_shock
    "alie_angry" -> R.string.sticker_art_alie_angry
    "alie_love" -> R.string.sticker_art_alie_love
    "alie_sleepy" -> R.string.sticker_art_alie_sleepy
    "alie_thinking" -> R.string.sticker_art_alie_thinking
    "alie_ok" -> R.string.sticker_art_alie_ok
    "alie_eat" -> R.string.sticker_art_alie_eat
    "alie_checkin_watch" -> R.string.sticker_art_alie_checkin_watch
    "alie_checkin_praise" -> R.string.sticker_art_alie_checkin_praise
    else -> null
}

@Composable
fun StickerPreview(sticker: AlieSticker, onDismiss: () -> Unit, onSend: (() -> Unit)? = null) {
    val colors = LocalChatColors.current
    CrayonSheet(onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StickerArt(
                sticker, Modifier.size(176.dp).background(colors.pageBackground, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, width = 1.6.dp, seed = 6).padding(10.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stickerArtLabel(sticker), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(if (sticker.checkIn) R.string.sticker_art_checkin else R.string.sticker_art_core),
                    modifier = Modifier.background(colors.capsuleSelected, SketchShapes.Small)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.sayText,
                )
            }
            descriptionResource(sticker.artId)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(sticker.token, modifier = Modifier.background(colors.fieldBackground, SketchShapes.Small)
                .padding(horizontal = 9.dp, vertical = 3.dp), color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.weight(1f))
                if (onSend != null) {
                    SheetButton(stringResource(R.string.sticker_art_send), {
                        onDismiss()
                        onSend()
                    }, Modifier.weight(1f), primary = true)
                }
            }
        }
    }
}

internal fun UiMessage.visibleStickerText(raw: String = content): String {
    val interrupted = status == MessageStatus.STOPPED || status == MessageStatus.ERROR ||
        stopReason == ReplyMaxTokens || stopReason == "length"
    return if (role == MessageRole.ASSISTANT && interrupted) AlieStickers.interruptedText(raw) else raw
}

@Composable
internal fun rememberStickerMessage(
    raw: String,
    streaming: Boolean = false,
    singleTrailing: Boolean = false,
): StickerMessage? =
    remember(raw, streaming, singleTrailing) {
        if (AlieStickers.mayContainSticker(raw, streaming)) {
            AlieStickers.parse(raw, streaming, singleTrailing = singleTrailing)
        } else null
    }

@Composable
internal fun MessageStickerBody(
    raw: String,
    parsed: StickerMessage?,
    seed: String,
    interactive: Boolean,
    onActions: ((AlieSticker) -> Unit)?,
    onPreview: ((AlieSticker) -> Unit)?,
    text: @Composable (String) -> Unit,
) {
    if (parsed == null) {
        text(raw)
    } else {
        parsed.parts.forEachIndexed { index, part ->
            when (part) {
                is StickerPart.Text -> text(part.value)
                is StickerPart.Art -> MessageSticker(
                    part.sticker, "$seed-$index", 108.dp, Modifier.padding(vertical = 6.dp),
                    interactive, onActions, onPreview,
                )
            }
        }
    }
}

@Composable
internal fun MessageStickerTrail(
    parsed: StickerMessage?,
    seed: String,
    user: Boolean,
    interactive: Boolean,
    onActions: ((AlieSticker) -> Unit)?,
    onPreview: ((AlieSticker) -> Unit)?,
) {
    if (parsed == null || parsed.trailing.isEmpty()) return
    val standalone = parsed.pure
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = if (standalone) 0.dp else 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, if (user) Alignment.End else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        parsed.trailing.forEachIndexed { index, sticker ->
            MessageSticker(sticker, "$seed-tr-$index", if (standalone) 132.dp else 118.dp, Modifier,
                interactive, onActions, onPreview)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageSticker(
    sticker: AlieSticker,
    seed: String,
    edge: Dp,
    modifier: Modifier,
    interactive: Boolean,
    onActions: ((AlieSticker) -> Unit)?,
    onPreview: ((AlieSticker) -> Unit)?,
) {
    val tilt = remember(seed, sticker.id) { (Math.floorMod((seed + sticker.id).hashCode(), 9) - 4) * .55f }
    var localPreview by remember(sticker.id) { mutableStateOf(false) }
    val preview = { if (onPreview != null) onPreview(sticker) else localPreview = true }
    StickerArt(sticker, modifier.size(edge).combinedClickable(
        enabled = interactive, role = Role.Button,
        onLongClickLabel = stringResource(R.string.sticker_art_preview),
        onClick = { if (onActions != null) onActions(sticker) else preview() }, onLongClick = preview,
    ).rotate(tilt))
    if (localPreview) StickerPreview(sticker, onDismiss = { localPreview = false })
}
