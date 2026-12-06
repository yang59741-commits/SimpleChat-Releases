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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
    runCatching { stickerBitmaps.evictAll() }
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

private fun stickerSampleForEdge(edgePx: Int): Int = when {
    edgePx <= 0 -> 0
    edgePx <= 128 -> 4
    edgePx <= 256 -> 2
    else -> 1
}

@Composable
fun StickerArt(sticker: AlieSticker, modifier: Modifier = Modifier, sizeHint: Dp? = null) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hintedSample = remember(sizeHint, density) {
        sizeHint?.let { stickerSampleForEdge(with(density) { it.roundToPx() }) } ?: 0
    }
    var sample by remember(hintedSample) { mutableIntStateOf(hintedSample) }
    val sampleSize = sample
    val custom = sticker.customFile
    val key = "${sticker.id}/${custom.orEmpty()}/$sampleSize"
    val cached = if (sampleSize > 0) stickerBitmaps.get(key) else null
    var bitmap by remember(key) { mutableStateOf(cached) }
    var loadAttempted by remember(key) {
        mutableStateOf(cached != null || custom.isNullOrBlank() || !CustomStickerStore.isImageName(custom))
    }
    LaunchedEffect(key) {
        if (bitmap == null && sampleSize > 0) {
            if (custom.isNullOrBlank() || !CustomStickerStore.isImageName(custom)) {
                loadAttempted = true
                return@LaunchedEffect
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val file = java.io.File(
                        java.io.File(context.applicationContext.filesDir, CustomStickerStore.DIR_NAME),
                        custom,
                    )
                    if (file.isFile) {
                        BitmapFactory.decodeFile(file.absolutePath, options)
                            ?.asImageBitmap()
                            ?.also { stickerBitmaps.put(key, it) }
                    } else {
                        null
                    }
                }.getOrNull()
            }
            loadAttempted = true
        }
    }
    val night = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val shadow = colors.hardShadow
    val shadowFilter = remember(shadow) { ColorFilter.tint(shadow) }
    val dashEffect = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f) }
    }
    val sparklePath = remember { Path() }
    val label = stickerArtLabel(sticker)
    val activeBitmap = cached ?: bitmap
    Canvas(
        modifier = modifier
            .semantics { contentDescription = label }
            .onSizeChanged {
                val measured = stickerSampleForEdge(minOf(it.width, it.height))
                if (measured > 0 && measured != sample) sample = measured
            },
    ) {
        if (activeBitmap != null) {
            val edge = size.minDimension.roundToInt()
            val destination = IntSize(edge, edge)
            val offset = IntOffset((size.width.roundToInt() - edge) / 2, (size.height.roundToInt() - edge) / 2)
            drawImage(activeBitmap, dstOffset = offset + IntOffset(2.dp.roundToPx(), 3.dp.roundToPx()),
                dstSize = destination, colorFilter = shadowFilter, filterQuality = FilterQuality.Medium)
            drawImage(activeBitmap, dstOffset = offset, dstSize = destination,
                colorFilter = if (night) nightInk else null, filterQuality = FilterQuality.Medium)
        } else if (loadAttempted) {
            val edge = size.minDimension
            if (edge > 0f) {
                val cardSize = edge * 0.74f
                val left = (size.width - cardSize) / 2f
                val top = (size.height - cardSize) / 2f
                val radius = cardSize * 0.24f
                drawRoundRect(
                    color = colors.fieldBackground,
                    topLeft = Offset(left, top),
                    size = Size(cardSize, cardSize),
                    cornerRadius = CornerRadius(radius, radius),
                )
                drawRoundRect(
                    color = colors.outline,
                    topLeft = Offset(left, top),
                    size = Size(cardSize, cardSize),
                    cornerRadius = CornerRadius(radius, radius),
                    style = Stroke(width = 1.4.dp.toPx(), pathEffect = dashEffect),
                )
                val cx = size.width / 2f
                val cy = size.height / 2f
                val rOuter = cardSize * 0.24f
                val rInner = rOuter * 0.36f
                sparklePath.reset()
                sparklePath.moveTo(cx, cy - rOuter)
                sparklePath.lineTo(cx + rInner, cy - rInner)
                sparklePath.lineTo(cx + rOuter, cy)
                sparklePath.lineTo(cx + rInner, cy + rInner)
                sparklePath.lineTo(cx, cy + rOuter)
                sparklePath.lineTo(cx - rInner, cy + rInner)
                sparklePath.lineTo(cx - rOuter, cy)
                sparklePath.lineTo(cx - rInner, cy - rInner)
                sparklePath.close()
                drawPath(
                    path = sparklePath,
                    color = colors.processText.copy(alpha = 0.72f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

@Composable
fun StickerPreview(
    sticker: AlieSticker,
    onDismiss: () -> Unit,
    onSend: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    CrayonSheet(onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StickerArt(
                sticker = sticker,
                modifier = Modifier.size(176.dp).background(colors.pageBackground, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, width = 1.6.dp, seed = 6).padding(10.dp),
                sizeHint = 156.dp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stickerArtLabel(sticker), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(R.string.sticker_custom_badge),
                    modifier = Modifier.background(colors.capsuleSelected, SketchShapes.Small)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.sayText,
                )
            }
            sticker.sceneHint.trim().takeIf { it.isNotEmpty() }?.let { hint ->
                Text(hint, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(sticker.token, modifier = Modifier.background(colors.fieldBackground, SketchShapes.Small)
                .padding(horizontal = 9.dp, vertical = 3.dp), color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onDelete != null) {
                    SheetButton(
                        text = stringResource(R.string.sticker_custom_delete),
                        onClick = { onDismiss(); onDelete() },
                        modifier = Modifier.weight(1f),
                        destructive = true,
                    )
                } else {
                    SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.weight(1f))
                }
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

private val standaloneStickerToken = Regex("""\[\[sticker:[a-zA-Z0-9_-]{2,40}]]""")

@Composable
internal fun rememberStickerMessage(
    raw: String,
    streaming: Boolean = false,
    singleTrailing: Boolean = false,
): StickerMessage? {
    if (!AlieStickers.mayContainSticker(raw, streaming)) return null
    val custom by AlieStickers.customFlow.collectAsState()
    val parsed = remember(raw, streaming, singleTrailing, custom) {
        AlieStickers.parse(raw, streaming, singleTrailing = singleTrailing)
    }
    if (!streaming && parsed.parts.isEmpty() && parsed.trailing.isEmpty() && standaloneStickerToken.matches(raw.trim())) {
        return StickerMessage(listOf(StickerPart.Text(stringResource(R.string.sticker_custom_unavailable))), emptyList(), false)
    }
    return parsed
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
    StickerArt(
        sticker = sticker,
        modifier = modifier.size(edge).combinedClickable(
            enabled = interactive, role = Role.Button,
            onLongClickLabel = stringResource(R.string.sticker_art_preview),
            onClick = { if (onActions != null) onActions(sticker) else preview() }, onLongClick = preview,
        ).rotate(tilt),
        sizeHint = edge,
    )
    if (localPreview) StickerPreview(sticker, onDismiss = { localPreview = false })
}
