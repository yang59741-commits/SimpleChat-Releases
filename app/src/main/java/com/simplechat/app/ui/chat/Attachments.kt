package com.simplechat.app.ui.chat

import com.simplechat.app.ui.common.favoritePop
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Attachments
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuHeader
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.ContainerShape
import com.simplechat.app.ui.common.FloatingImageViewer
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.asLoadedImage
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.ViewerFineInk
import com.simplechat.app.ui.common.ViewerInk
import com.simplechat.app.ui.common.ViewerPaper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.selectedEdge
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * 附件在界面上的三种样子。
 *
 * 全都**不引图片库**：附件就在数据库里躺着 base64，解码两步就完事，
 * 为一个"显示一张本地图"的需求拖进 Coil 不值得（设计文档 §8）。
 * 关键是**按显示尺寸采样解码** —— 直接解一张 1600×1600 的位图是 10MB 内存，
 * 在一屏聊天里滚两下就 OOM 了。
 */

/** 缩略图边长。 */
private val ThumbSize = 64.dp

/** 消息里图片的最大宽度 / 高度。 */
private val BubbleImageWidth = 220.dp
private val BubbleImageMaxHeight = 300.dp

// ══════════════════════════════════════════════════════════
//  解码
// ══════════════════════════════════════════════════════════

private object AttachmentImageCache {
    private const val MaxBytes = 24 * 1024 * 1024
    private val cache = object : LruCache<String, ImageBitmap>(MaxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    init {
        AttachmentFiles.onFileDeleted = ::evictByPath
    }

    fun keyOf(attachment: Attachment, variant: String): String =
        if (attachment.isStored) {
            "path:${attachment.path}@$variant"
        } else {
            val data = attachment.data
            val head = if (data.length <= 24) data.hashCode() else data.substring(0, 24).hashCode()
            val tail = if (data.length <= 24) head else data.substring(data.length - 24).hashCode()
            "inline:${data.length}:${data.hashCode()}:$head:$tail@$variant"
        }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }

    fun evictByPath(path: String) {
        val prefix = "path:$path@"
        val keys = runCatching { cache.snapshot().keys }.getOrNull() ?: return
        for (key in keys) {
            if (key.startsWith(prefix)) cache.remove(key)
        }
    }

    fun clear() {
        runCatching { cache.evictAll() }
    }
}

/** 释放进程级附件图片解码缓存（供 `App.onTrimMemory` 与清理流程调用）。 */
fun clearAttachmentImageCache() {
    AttachmentImageCache.clear()
}

/**
 * 按需解码，**按显示尺寸采样**并命中进程级字节预算 LRU 缓存。
 *
 * 首次组合优先同步读取缓存避免滚出滚回闪烁；未命中时在 IO 线程直接流式降采样落盘文件。
 */
@Composable
fun rememberAttachmentImage(attachment: Attachment, targetPx: Int): ImageBitmap? =
    rememberAttachmentImageState(attachment, targetPx).bitmapOrNull

@Composable
internal fun rememberAttachmentImageState(attachment: Attachment, targetPx: Int): LoadedImage {
    val context = LocalContext.current
    val safeTargetPx = targetPx.coerceAtLeast(1)
    return rememberAttachmentThumbnail(attachment, safeTargetPx.toString(), Dispatchers.IO) {
        val stored = if (attachment.isStored) {
            AttachmentFiles.resolveFile(context, attachment)?.let { decodeSampledFile(it.absolutePath, safeTargetPx) }
        } else null
        stored ?: if (attachment.data.isNotEmpty()) {
            runCatching { Base64.decode(attachment.data, Base64.NO_WRAP) }.getOrNull()
                ?.let { decodeSampledBytes(it, safeTargetPx) }
        } else null
    }
}

/** 图片和胶片条共享同一份内存预算，删除附件时一并失效。 */
@Composable
internal fun rememberAttachmentThumbnail(
    attachment: Attachment,
    variant: String,
    dispatcher: CoroutineDispatcher,
    load: suspend () -> ImageBitmap?,
): LoadedImage {
    val cacheKey = remember(attachment.path, attachment.data, variant) {
        AttachmentImageCache.keyOf(attachment, variant)
    }
    var state by remember(cacheKey) {
        mutableStateOf<LoadedImage>(AttachmentImageCache.get(cacheKey)?.let(LoadedImage::Ready) ?: LoadedImage.Loading)
    }
    if (state == LoadedImage.Loading) {
        LaunchedEffect(cacheKey) {
            state = withContext(dispatcher) {
                AttachmentImageCache.get(cacheKey) ?: load()?.also { AttachmentImageCache.put(cacheKey, it) }
            }.asLoadedImage()
        }
    }
    return state
}

private fun sampleSizeFor(outWidth: Int, outHeight: Int, targetPx: Int): Int {
    val safeTarget = targetPx.coerceAtLeast(1)
    var sample = 1
    var longest = max(outWidth, outHeight)
    while (longest / 2 >= safeTarget) {
        sample *= 2
        longest /= 2
    }
    return sample
}

private fun decodeSampledFile(filePath: String, targetPx: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(filePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetPx)
    }
    BitmapFactory.decodeFile(filePath, options)?.asImageBitmap()
}.getOrNull()

private fun decodeSampledBytes(bytes: ByteArray, targetPx: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetPx)
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}.getOrNull()

// ══════════════════════════════════════════════════════════
//  待发送区（输入栏上方）
// ══════════════════════════════════════════════════════════

/** 待发送附件。图片是缩略图，文本文件是一条小卡片。 */
@Composable
private fun PendingAttachment(spec: Attachment, number: Int?, onRemove: () -> Unit, onOpen: () -> Unit) {
    Box {
        AttachmentSurface {
            when (spec.kind) {
                Attachment.Kind.IMAGE -> ChatImageThumb(spec, Modifier.size(ThumbSize), number, onClick = onOpen)
                Attachment.Kind.TEXT, Attachment.Kind.ORIGINAL -> FileChip(spec, onClick = onOpen)
            }
        }
        RemoveBadge(onRemove, number, Modifier.align(Alignment.TopEnd))
    }
}

/** 输入栏上方那一排：横向可滚，附件多了也不会把输入栏撑高。 */
@Composable
fun PendingAttachmentsRow(
    attachments: List<Attachment>,
    onRemove: (Int) -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return
    val slots = remember(attachments) { ChatAttachmentSlots(attachments) }
    val list = rememberLazyListState()
    var expanded by remember(slots.remaining > 0) { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = list,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(if (expanded) slots.images.size else slots.visible) { index ->
                val (position, image) = slots.images[index]
                PendingAttachment(
                    image, if (slots.images.size > 1) index + 1 else null,
                    onRemove = { onRemove(position) }, onOpen = { onOpen(position) },
                )
            }
            if (!expanded && slots.remaining > 0) item {
                ChatImageThumb(
                    slots.images[slots.visible].value, Modifier.size(ThumbSize),
                    number = null, remaining = slots.remaining,
                ) {
                    expanded = true
                    list.requestScrollToItem(slots.visible)
                }
            }
            items(slots.files.size) { index ->
                val (position, file) = slots.files[index]
                PendingAttachment(file, null, onRemove = { onRemove(position) }, onOpen = { onOpen(position) })
            }
        }
        if (expanded) {
            IconButton(onClick = {
                expanded = false
                list.requestScrollToItem(0)
            }) {
                Icon(AppIcons.ChevronLeft, stringResource(R.string.chat_images_collapse))
            }
        }
    }
}

/** 右上角的小 ✕。深色圆底 + 白叉，压在任何底图上都看得清。 */
@Composable
private fun RemoveBadge(onRemove: () -> Unit, number: Int?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(2.dp)
            .size(18.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.66f))
            .clickable(onClick = onRemove),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = if (number == null) stringResource(R.string.attach_remove)
                else stringResource(R.string.chat_image_remove, number),
            tint = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.size(11.dp),
        )
    }
}

@Composable
private fun FileChip(spec: Attachment, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val surface = LocalAttachmentSurface.current
    Row(
        modifier = Modifier
            .heightIn(min = ThumbSize)
            .widthIn(max = 200.dp)
            .clip(SoftShape)
            .background(surface.background)
            .border(1.dp, surface.border, SoftShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = when {
                spec.isOriginal && spec.mime.startsWith("audio/") -> AppIcons.Volume
                spec.isOriginal && spec.mime.startsWith("video/") -> AppIcons.Play
                else -> AppIcons.FileText
            },
            contentDescription = null,
            tint = colors.processText,
            modifier = Modifier.size(18.dp),
        )
        Column {
            Text(
                text = spec.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (spec.isOriginal) originalFileSummary(spec)
                    else stringResource(R.string.attach_char_count, spec.data.length),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                maxLines = 1,
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  消息里
// ══════════════════════════════════════════════════════════

/**
 * 用户附件独立放在文字上方，助手附件留在原有消息内部。
 *
 * 已发送的用户图片与文档按原顺序共用书架。预览页码按图片计，不含文件。
 */
@Composable
fun MessageAttachments(
    attachments: List<Attachment>,
    onOpenImage: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
    inUserBubble: Boolean = false,
    onOpenImageAt: ((Int) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    if (attachments.isEmpty()) return
    val slots = remember(attachments) { ChatAttachmentSlots(attachments) }
    fun open(index: Int) {
        if (onOpenImageAt != null) onOpenImageAt(index) else onOpenImage(slots.images[index].value)
    }

    Column(
        modifier = if (inUserBubble) modifier else modifier.fillMaxWidth(),
        horizontalAlignment = if (inUserBubble) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (inUserBubble) {
            if (slots.shelf.isNotEmpty()) MessageFileShelf(slots, onOpenImage, ::open, onLongClick)
            return@Column
        }
        if (slots.images.size == 1) {
            AttachmentSurface {
                BubbleImage(slots.images.first().value, onLongClick = onLongClick, onClick = { open(0) })
            }
        } else if (slots.images.isNotEmpty()) {
            ChatImageStrip(slots, onLongClick = onLongClick, onOpen = ::open)
        }
        slots.files.forEach { (_, spec) ->
            MessageFileAttachment(spec, onClick = { onOpenImage(spec) })
        }
    }
}

/** 单张图片和待发送文件共用的底板。用户图片已独立于正文气泡。 */
@Composable
private fun AttachmentSurface(content: @Composable () -> Unit) {
    val colors = LocalChatColors.current
    CompositionLocalProvider(LocalAttachmentSurface provides AttachmentSurfaceColors(colors.fieldBackground, colors.outline)) {
        content()
    }
}

private data class AttachmentSurfaceColors(val background: Color, val border: Color)

private val LocalAttachmentSurface = staticCompositionLocalOf {
    AttachmentSurfaceColors(Color.Unspecified, Color.Unspecified)
}

@Composable
private fun BubbleImage(spec: Attachment, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    val surface = LocalAttachmentSurface.current
    val density = LocalDensity.current
    val target = with(density) { BubbleImageWidth.roundToPx() }

    val ratio = if (spec.width > 0 && spec.height > 0) {
        spec.width.toFloat() / spec.height.toFloat()
    } else {
        1f
    }

    Box(
        modifier = Modifier
            .widthIn(max = BubbleImageWidth)
            .heightIn(max = BubbleImageMaxHeight)
            .aspectRatio(ratio)
            .clip(SoftShape)
            .background(surface.background)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ChatImageContent(spec, target, ContentScale.Fit, spec.name)
    }
}

// ══════════════════════════════════════════════════════════
//  附件面板
// ══════════════════════════════════════════════════════════

/**
 * 点 `＋` 展开的更多面板：附件入口与对话设置。
 *
 * ⚠️ 它**不是** `ModalBottomSheet`，而是和思考档位 / 统计 / 对话设置
 * 完全同一个容器（`InputPanel`）：浮在输入栏上方的一块圆角卡片，
 * 左右留 16dp、和输入栏同宽、共用同一层阴影与点击外部关闭。
 *
 * 一开始用了 Material 的 `ModalBottomSheet` —— 它自带满宽、自带蒙版、自带
 * 拖拽把手，摆在应用里像个外来的东西：左右顶到屏幕边、和输入栏对不齐，
 * 与下面那几个面板是两套语言。**同一件事只该有一套容器。**
 */
@Composable
fun AttachmentPanelContent(
    onCapture: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onOpenSettings: () -> Unit,
    onGenerateImage: () -> Unit = {},
    onPickOriginal: () -> Unit = {},
) {
    val colors = LocalChatColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        // 三格等宽：拍照 / 相册 / 文件（生图入口统一收敛至头像三键、底栏画室与消息书签）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AttachmentTile(
                label = stringResource(R.string.attach_camera),
                icon = AppIcons.Camera,
                onClick = onCapture,
                seed = 31,
                modifier = Modifier.weight(1f),
            )
            AttachmentTile(
                label = stringResource(R.string.attach_gallery),
                icon = AppIcons.Image,
                onClick = onPickImage,
                seed = 32,
                modifier = Modifier.weight(1f),
            )
            AttachmentTile(
                label = stringResource(R.string.attach_file),
                icon = AppIcons.FileText,
                onClick = onPickFile,
                seed = 33,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        OriginalFilePickerRow(onPickOriginal)
        // demo `.opts`：虚线隔开的一行设置
        Spacer(Modifier.height(10.dp))
        DashedDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .crayonPressable(
                    shape = SketchShapes.Small,
                    background = Color.Transparent,
                    onClick = onOpenSettings,
                    shadow = false,
                    borderWidth = 0.dp,
                )
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(AppIcons.Sliders, null, tint = colors.processText, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(R.string.input_settings),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.input_system_prompt),
                style = MaterialTheme.typography.labelMedium,
                color = colors.processText,
            )
            Icon(AppIcons.ChevronRight, null, tint = colors.processText, modifier = Modifier.size(16.dp))
        }
    }
}

/** demo `.tile .ic` 的 `border-radius: 16px 19px 15px 18px`。 */
private val TileIconShape = SketchShape(16.dp to 16.dp, 19.dp to 19.dp, 15.dp to 15.dp, 18.dp to 18.dp)

/** 加号面板里的一格（demo `.tile`）：52dp 的描边图标底 + 下面一行小字。整格可点，按下一起往下压。 */
@Composable
private fun AttachmentTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    seed: Int,
    modifier: Modifier = Modifier,
    hot: Boolean = false,
) {
    val colors = LocalChatColors.current
    val tint = if (hot) colors.sayText else MaterialTheme.colorScheme.onBackground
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
                .size(52.dp)
                .background(if (hot) colors.capsuleSelected else colors.fieldBackground, TileIconShape)
                .crayonBorder(
                    shape = TileIconShape,
                    color = if (hot) colors.selectedEdge(MaterialTheme.colorScheme.primary) else colors.outline,
                    width = if (hot) SoftLineWidth else 1.2.dp,
                    seed = seed,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
            color = if (hot) colors.sayText else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

// ══════════════════════════════════════════════════════════
//  全屏查看
// ══════════════════════════════════════════════════════════

@Composable
internal fun TextAttachmentPreview(
    spec: Attachment,
    onDismiss: () -> Unit,
    onAddToDraft: ((Attachment) -> Unit)? = null,
) {
    if (spec.isOriginal) {
        ChatOriginalFilePreview(spec, onDismiss, onAddToDraft)
        return
    }
    val context = LocalContext.current
    val chunks = remember(spec.data) { textChunks(spec.data) }
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            spec.name, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.heightIn(max = 96.dp).verticalScroll(rememberScrollState()),
        )
        Text(stringResource(R.string.attach_char_count, spec.data.length), style = MaterialTheme.typography.labelSmall)
        if (spec.sourceTruncated) {
            Text(stringResource(R.string.attachment_source_truncated), style = MaterialTheme.typography.labelSmall)
        }
        LazyColumn(Modifier.weight(1f, fill = false).padding(vertical = 8.dp)) {
            items(chunks.size) { index -> Text(chunks[index], style = MaterialTheme.typography.bodyMedium) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.weight(1f))
            SheetButton(stringResource(R.string.action_copy), {
                copyToClipboard(context, spec.data)
            }, Modifier.weight(1f), primary = true)
        }
    }
}

/** 图片通屏 Fit 居中显示。支持双指捏合缩放、双击放大、左右滑切页、下拉关闭、长按瞬时看原图及悬浮底栏操作。 */
@Composable
fun AttachmentViewerDialog(
    images: List<Attachment>,
    initial: Attachment,
    onDismiss: () -> Unit,
    onModify: ((Attachment) -> Unit)? = null,
    originalFor: (Attachment) -> Attachment? = { null },
    isFavoriteFor: ((Attachment) -> Boolean)? = null,
    canFavoriteFor: ((Attachment) -> Boolean)? = null,
    onToggleFavorite: ((Attachment) -> Unit)? = null,
    onCircleEdit: ((Attachment) -> Unit)? = null,
    onClipToZine: ((Attachment) -> Unit)? = null,
    onMintSticker: ((Attachment) -> Unit)? = null,
    onSaveToVault: ((Attachment) -> Unit)? = null,
    onSaveImage: ((Attachment) -> Unit)? = null,
    onSaveAs: ((Attachment) -> Unit)? = null,
    onUseAsReference: ((Attachment) -> Unit)? = null,
    onAttachToChat: ((Attachment) -> Unit)? = null,
    initialIndex: Int? = null,
    onAddToDraft: ((Attachment) -> Unit)? = null,
    toastText: String? = null,
    toastError: Boolean = false,
) {
    val context = LocalContext.current
    // 分屏和自由窗口调整大小时，按当前窗口最长边重新选择解码尺寸。
    val windowSize = LocalWindowInfo.current.containerSize
    val target = max(windowSize.width, windowSize.height).coerceIn(1080, 2048)

    val pages = images.ifEmpty { listOf(initial) }
    val startIndex = initialIndex?.takeIf { it in pages.indices } ?: pages.indexOf(initial).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = startIndex) { pages.size }
    val current = pages.getOrNull(pagerState.currentPage) ?: initial
    val currentOriginal = originalFor(current)
    val zoomState = rememberSaveable(pagerState.currentPage) { mutableFloatStateOf(1f) }
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(chromeVisible) {
        if (!chromeVisible) moreMenuOpen = false
    }
    LaunchedEffect(pagerState.currentPage) {
        moreMenuOpen = false
    }

    var fileSizeBytes by remember(current.path, current.data.length) {
        mutableStateOf(if (current.isStored) null else current.sizeBytes)
    }
    if (current.isStored && fileSizeBytes == null) {
        LaunchedEffect(current.path) {
            fileSizeBytes = withContext(Dispatchers.IO) { AttachmentFiles.sizeOf(context, current) }
        }
    }
    val fileSize = fileSizeBytes?.let { Attachments.formatSize(it) }
    val meta = buildString {
        if (current.width > 0 && current.height > 0) append("${current.width}×${current.height}")
        if (fileSize != null) {
            if (isNotEmpty()) append(" · ")
            append(fileSize)
        }
    }

    val menuModify = if (onUseAsReference != null) onModify else null
    val menuAddToDraft = if (onSaveImage != null) onAddToDraft else null
    val showMore = meta.isNotBlank() || onAttachToChat != null || menuModify != null ||
        menuAddToDraft != null || onClipToZine != null || onMintSticker != null || onSaveToVault != null
    val hasBottomBar = onCircleEdit != null || onUseAsReference != null || onModify != null ||
        onSaveImage != null || onAddToDraft != null || showMore

    FloatingImageViewer(
        onDismiss = onDismiss,
        chromeVisible = chromeVisible,
        onToggleChrome = { chromeVisible = !chromeVisible },
        zoomState = zoomState,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to ViewerPaper,
                            0.4f to ViewerPaper,
                            1f to Color.Transparent,
                        ),
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ViewerTopIconButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = ViewerInk,
                        interactive = chromeVisible,
                        onClick = onDismiss,
                    )
                    if (pages.size > 1) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${pages.size}",
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
                            color = ViewerFineInk,
                            maxLines = 1,
                        )
                    }
                    if (onToggleFavorite != null && isFavoriteFor != null && canFavoriteFor?.invoke(current) != false) {
                        val fav = isFavoriteFor(current)
                        key(pagerState.currentPage, current.path, current.data.length) {
                            ViewerTopIconButton(
                                icon = if (fav) AppIcons.StarFilled else AppIcons.Star,
                                contentDescription = stringResource(
                                    if (fav) R.string.studio_remove_favorite else R.string.gallery_favorite,
                                ),
                                tint = if (fav) ViewerStarGold else ViewerInk,
                                interactive = chromeVisible,
                                iconModifier = Modifier.favoritePop(fav),
                                onClick = { onToggleFavorite(current) },
                            )
                        }
                    } else {
                        Spacer(Modifier.size(48.dp))
                    }
                }
            }
        },
        bottomBar = if (hasBottomBar) {
            {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.42f to ViewerPaper,
                                1f to ViewerPaper,
                            ),
                        )
                        .navigationBarsPadding()
                        .padding(start = 12.dp, end = 12.dp, top = 26.dp, bottom = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onCircleEdit != null) {
                            ViewerActionButton(
                                icon = AppIcons.Edit,
                                label = stringResource(R.string.imagegen_action_circle_short),
                                contentDescription = stringResource(R.string.markup_action),
                                interactive = chromeVisible,
                                onClick = { onCircleEdit(current) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (onUseAsReference != null) {
                            ViewerActionButton(
                                icon = AppIcons.Image,
                                label = stringResource(R.string.studio_ref_short),
                                contentDescription = stringResource(R.string.imagegen_as_reference),
                                interactive = chromeVisible,
                                onClick = { onUseAsReference(current) },
                                modifier = Modifier.weight(1f),
                            )
                        } else if (onModify != null) {
                            ViewerActionButton(
                                icon = AppIcons.Palette,
                                label = stringResource(R.string.studio_modify_short),
                                contentDescription = stringResource(R.string.image_chat_modify),
                                interactive = chromeVisible,
                                onClick = { onModify(current) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (onSaveImage != null) {
                            ViewerActionButton(
                                icon = AppIcons.Download,
                                label = stringResource(R.string.studio_save_short),
                                contentDescription = stringResource(R.string.imagegen_save),
                                interactive = chromeVisible,
                                onClick = { onSaveImage(current) },
                                onLongClick = onSaveAs?.let { saveAs -> { saveAs(current) } },
                                onLongClickLabel = if (onSaveAs != null) stringResource(R.string.studio_save_as) else null,
                                modifier = Modifier.weight(1f),
                            )
                        } else if (onAddToDraft != null) {
                            ViewerActionButton(
                                icon = AppIcons.PlusCircle,
                                label = stringResource(R.string.studio_add_to_draft_short),
                                contentDescription = stringResource(R.string.chat_image_add_to_draft),
                                interactive = chromeVisible,
                                onClick = { onAddToDraft(current) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (showMore) {
                            Box(modifier = Modifier.weight(1f)) {
                                ViewerActionButton(
                                    icon = AppIcons.More,
                                    label = stringResource(R.string.studio_more),
                                    contentDescription = stringResource(R.string.studio_more),
                                    highlighted = moreMenuOpen,
                                    interactive = chromeVisible,
                                    onClick = { moreMenuOpen = !moreMenuOpen },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                AppMenu(
                                    expanded = moreMenuOpen,
                                    onDismissRequest = { moreMenuOpen = false },
                                    alignEnd = true,
                                    scrollable = true,
                                ) {
                                    if (meta.isNotBlank()) {
                                        AppMenuHeader(meta)
                                    }
                                    if (onAttachToChat != null) {
                                        AppMenuItem(
                                            label = stringResource(R.string.imagegen_attach),
                                            icon = AppIcons.PlusCircle,
                                            onClick = {
                                                moreMenuOpen = false
                                                onAttachToChat(current)
                                            },
                                        )
                                    }
                                    if (menuModify != null) {
                                        AppMenuItem(
                                            label = stringResource(R.string.image_chat_modify),
                                            icon = AppIcons.Palette,
                                            onClick = {
                                                moreMenuOpen = false
                                                menuModify(current)
                                            },
                                        )
                                    }
                                    if (menuAddToDraft != null) {
                                        AppMenuItem(
                                            label = stringResource(R.string.chat_image_add_to_draft),
                                            icon = AppIcons.PlusCircle,
                                            onClick = {
                                                moreMenuOpen = false
                                                menuAddToDraft(current)
                                            },
                                        )
                                    }
                                    if (onClipToZine != null) {
                                        AppMenuItem(
                                            label = stringResource(R.string.zine_clip_action),
                                            icon = AppIcons.Feather,
                                            onClick = {
                                                moreMenuOpen = false
                                                onClipToZine(current)
                                            },
                                        )
                                    }
                                    if (onMintSticker != null) {
                                        AppMenuItem(
                                            label = stringResource(R.string.sticker_mint_action),
                                            icon = AppIcons.Sticker,
                                            onClick = {
                                                moreMenuOpen = false
                                                onMintSticker(current)
                                            },
                                        )
                                    }
                                    if (onSaveToVault != null) {
                                        AppMenuItem(
                                            label = stringResource(R.string.vault_save_as_char),
                                            icon = AppIcons.Users,
                                            onClick = {
                                                moreMenuOpen = false
                                                onSaveToVault(current)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else null,
        overlay = {
            if (currentOriginal != null) {
                ViewerPeekHint(
                    pageKey = pagerState.currentPage to currentOriginal,
                    visible = chromeVisible && toastText.isNullOrBlank(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 112.dp, start = 24.dp, end = 24.dp),
                )
            }
            ViewerToast(
                text = toastText.takeIf { chromeVisible },
                error = toastError,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 104.dp, start = 24.dp, end = 24.dp),
            )
        },
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = zoomState.floatValue <= 1.02f,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val attachment = pages[page]
            // 每页按需解码。翻页时只保留 Pager 组合的附近图片。
            val pageBitmap = rememberAttachmentImageState(attachment, target)
            val pageOriginal = originalFor(attachment)
            val originalBitmap = pageOriginal?.let { rememberAttachmentImage(it, target) }
            Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
                Picture(pageBitmap, attachment.name, originalBitmap)
            }
        }
    }
}

private val ViewerStarGold = Color(0xFFFFD166)
private val ViewerActionShape = RoundedCornerShape(12.dp)
private val ViewerPeekBg = Color(0xC7211B18)
private val ViewerPeekShape = RoundedCornerShape(14.dp)
private val ViewerToastShape = RoundedCornerShape(15.dp)

@Composable
private fun ViewerTopIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    interactive: Boolean,
    onClick: () -> Unit,
    iconModifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (pressed && interactive) ViewerInk.copy(alpha = 0.10f) else Color.Transparent)
            .then(
                if (interactive) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp).then(iconModifier),
        )
    }
}

@Composable
private fun ViewerActionButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    interactive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = (pressed && interactive) || highlighted
    val contentColor = if (active) ViewerInk else ViewerFineInk
    val clickModifier = when {
        !interactive -> Modifier
        onLongClick != null -> Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onLongClickLabel = onLongClickLabel,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
            onClick = onClick,
        )
        else -> Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    }
    Column(
        modifier = modifier
            .heightIn(min = 58.dp)
            .clip(ViewerActionShape)
            .background(if (active) ViewerInk.copy(alpha = 0.10f) else Color.Transparent)
            .then(clickModifier)
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .then(
                if (interactive) Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun ViewerPeekHint(
    pageKey: Any,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = rememberMotionEnabled()
    var showing by remember(pageKey) { mutableStateOf(true) }
    LaunchedEffect(pageKey) {
        showing = true
        delay(2600L)
        showing = false
    }
    AnimatedVisibility(
        visible = showing && visible,
        enter = if (motion) fadeIn(tween(160)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(if (visible) 800 else 160)) else ExitTransition.None,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .background(ViewerPeekBg, ViewerPeekShape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Text(
                text = stringResource(R.string.viewer_peek_original),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                color = ViewerFineInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ViewerToast(
    text: String?,
    error: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = rememberMotionEnabled()
    val colors = LocalChatColors.current
    var lastText by remember { mutableStateOf("") }
    var lastError by remember { mutableStateOf(false) }
    if (!text.isNullOrBlank()) {
        lastText = text
        lastError = error
    }
    AnimatedVisibility(
        visible = !text.isNullOrBlank(),
        enter = if (motion) fadeIn(tween(160)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(160)) else ExitTransition.None,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .background(
                    color = if (lastError) colors.danger else ViewerInk,
                    shape = ViewerToastShape,
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = lastText,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = if (lastError) Color.White else ViewerPaper,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
