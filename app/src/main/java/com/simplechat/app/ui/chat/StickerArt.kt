package com.simplechat.app.ui.chat

import com.simplechat.app.stickers.StickerPart
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.softLine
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
    when {
        LocalConfiguration.current.locales[0].language == "zh" -> sticker.label
        else -> sticker.englishLabel
    }

private fun stickerSampleForEdge(edgePx: Int): Int = when {
    edgePx <= 0 -> 0
    edgePx <= 128 -> 4
    edgePx <= 256 -> 2
    else -> 1
}

@Composable
fun StickerArt(sticker: AlieSticker, modifier: Modifier = Modifier, sizeHint: Dp? = null) {
    val context = LocalContext.current
    if (!sticker.isCustom) {
        val appearance = com.simplechat.app.ui.common.rememberCharacterOverride()
        if (appearance != null) {
            CharacterSticker(appearance, stickerArtLabel(sticker), modifier)
            return
        }
    }
    val assets = context.assets
    val density = LocalDensity.current
    val hintedSample = remember(sizeHint, density) {
        sizeHint?.let { stickerSampleForEdge(with(density) { it.roundToPx() }) } ?: 0
    }
    var sample by remember(hintedSample) { mutableIntStateOf(hintedSample) }
    val sampleSize = sample
    val artId = sticker.id
    val key = "$artId/${sticker.customFile.orEmpty()}/$sampleSize"
    val cached = if (sampleSize > 0) stickerBitmaps.get(key) else null
    var bitmap by remember(key) { mutableStateOf(cached) }
    LaunchedEffect(key, assets) {
        if (bitmap == null && sampleSize > 0) {
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val custom = sticker.customFile
                    val decoded = if (!custom.isNullOrBlank()) {
                        val file = java.io.File(java.io.File(context.applicationContext.filesDir, CustomStickerStore.DIR_NAME), custom)
                        if (file.isFile) BitmapFactory.decodeFile(file.absolutePath, options) else null
                    } else {
                        assets.open("stickers/alie/$artId.webp").use { stream ->
                            BitmapFactory.decodeStream(stream, null, options)
                        }
                    }
                    decoded?.asImageBitmap()?.also { stickerBitmaps.put(key, it) }
                }.getOrNull()
            }
        }
    }
    val night = LocalIsDarkTheme.current
    val shadow = LocalChatColors.current.hardShadow
    val shadowFilter = remember(shadow) { ColorFilter.tint(shadow) }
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
        activeBitmap?.let { art ->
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
    "alie_mischief" -> R.string.sticker_art_alie_mischief
    "alie_silly" -> R.string.sticker_art_alie_silly
    "alie_proud" -> R.string.sticker_art_alie_proud
    "alie_bashful" -> R.string.sticker_art_alie_bashful
    "alie_bonk" -> R.string.sticker_art_alie_bonk
    "alie_defeat" -> R.string.sticker_art_alie_defeat
    "alie_xmas_hug" -> R.string.sticker_art_alie_xmas_hug
    "alie_xmas_heart" -> R.string.sticker_art_alie_xmas_heart
    "alie_delighted" -> R.string.sticker_art_alie_delighted
    "alie_salute" -> R.string.sticker_art_alie_salute
    "alie_flower" -> R.string.sticker_art_alie_flower
    "alie_yawn" -> R.string.sticker_art_alie_yawn
    "alie_peek" -> R.string.sticker_art_alie_peek
    "alie_tears" -> R.string.sticker_art_alie_tears
    "alie_cake" -> R.string.sticker_art_alie_cake
    "alie_boba" -> R.string.sticker_art_alie_boba
    "alie_facepalm" -> R.string.sticker_art_alie_facepalm
    "alie_eyeroll" -> R.string.sticker_art_alie_eyeroll
    "alie_sigh" -> R.string.sticker_art_alie_sigh
    "alie_nope" -> R.string.sticker_art_alie_nope
    "alie_please" -> R.string.sticker_art_alie_please
    "alie_kiss" -> R.string.sticker_art_alie_kiss
    "alie_clap" -> R.string.sticker_art_alie_clap
    "alie_party" -> R.string.sticker_art_alie_party
    "alie_melon" -> R.string.sticker_art_alie_melon
    "alie_waiting" -> R.string.sticker_art_alie_waiting
    "alie_morning" -> R.string.sticker_art_alie_morning
    "alie_typing" -> R.string.sticker_art_alie_typing
    else -> null
}

@Composable
fun StickerPreview(
    sticker: AlieSticker,
    onDismiss: () -> Unit,
    onSend: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    attachToDraft: Boolean = false,
) {
    val colors = LocalChatColors.current
    var confirmDelete by remember(sticker.id) { mutableStateOf(false) }
    if (confirmDelete && onDelete != null) {
        AppConfirmDialog(
            title = stringResource(R.string.sticker_custom_delete),
            message = stringResource(R.string.sticker_confirm_delete_body, stickerArtLabel(sticker)),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                onDelete()
                onDismiss()
            },
        )
    }
    CrayonSheet(onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                StickerArt(
                    sticker = sticker,
                    modifier = Modifier.padding(horizontal = if (onDelete == null) 0.dp else 44.dp)
                        .widthIn(max = 176.dp).fillMaxWidth().aspectRatio(1f)
                        .background(colors.pageBackground, SketchShapes.Card)
                        .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 6).padding(10.dp),
                    sizeHint = 156.dp,
                )
                if (onDelete != null) {
                    IconCircleButton(
                        icon = AppIcons.Trash,
                        contentDescription = stringResource(R.string.sticker_custom_delete),
                        onClick = { confirmDelete = true },
                        modifier = Modifier.align(Alignment.TopEnd),
                        size = 44.dp,
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stickerArtLabel(sticker), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(
                        when {
                            sticker.isCustom -> R.string.sticker_custom_badge
                            else -> R.string.sticker_art_core
                        },
                    ),
                    modifier = Modifier.background(colors.capsuleSelected, SketchShapes.Small)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.sayText,
                )
            }
            descriptionResource(sticker.id)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (sticker.isCustom) CustomStickerActions(sticker.id)
            Text(sticker.token, modifier = Modifier.background(colors.fieldBackground, SketchShapes.Small)
                .padding(horizontal = 9.dp, vertical = 3.dp), color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.weight(1f))
            if (onSend != null) {
                val action = if (attachToDraft) R.string.sticker_attach_to_draft else R.string.sticker_art_send
                SheetButton(stringResource(action), {
                    onDismiss()
                    onSend()
                }, Modifier.weight(1f), primary = true)
            }
        }
    }
}

internal fun UiMessage.visibleStickerText(raw: String = content): String {
    val interrupted = status == MessageStatus.STOPPED || status == MessageStatus.ERROR ||
        stopReason == ReplyMaxTokens || stopReason == "length"
    return if (role == MessageRole.ASSISTANT && interrupted) AlieStickers.interruptedText(raw) else raw
}

private val customStickerToken = Regex("""\[\[sticker:custom_[a-z0-9_]{3,24}]]""")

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
    if (!streaming && parsed.parts.isEmpty() && parsed.trailing.isEmpty() && customStickerToken.matches(raw.trim())) {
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
    pressListener: Modifier = Modifier,
    anchorHolder: AnchorBoundsHolder? = null,
    fallbackAnchor: Boolean = parsed?.pure == true,
) {
    if (parsed == null || parsed.trailing.isEmpty()) return
    val standalone = parsed.pure
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (standalone) 0.dp else 2.dp),
        contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        FlowRow(
            modifier = Modifier.trackBookmarkAnchor(
                target = anchorHolder,
                pressListener = pressListener,
                fallbackToLayout = fallbackAnchor,
            ),
            horizontalArrangement = Arrangement.spacedBy(6.dp, if (user) Alignment.End else Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            parsed.trailing.forEachIndexed { index, sticker ->
                MessageSticker(
                    sticker,
                    "$seed-tr-$index",
                    if (standalone) 132.dp else 118.dp,
                    Modifier,
                    interactive,
                    onActions,
                    onPreview,
                )
            }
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
            onClickLabel = stringResource(R.string.sticker_art_preview),
            onLongClickLabel = stringResource(R.string.chat_message_options),
            onClick = preview,
            onLongClick = onActions?.let { actions -> { actions(sticker) } },
        ).rotate(tilt),
        sizeHint = edge,
    )
    if (localPreview) StickerPreview(sticker, onDismiss = { localPreview = false })
}
