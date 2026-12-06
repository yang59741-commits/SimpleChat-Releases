package com.simplechat.app.ui.chat

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.unit.Dp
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
import com.simplechat.app.ui.common.ContainerShape
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

    fun keyOf(attachment: Attachment, targetPx: Int): String =
        if (attachment.isStored) {
            "path:${attachment.path}@$targetPx"
        } else {
            val data = attachment.data
            val head = if (data.length <= 24) data.hashCode() else data.substring(0, 24).hashCode()
            val tail = if (data.length <= 24) head else data.substring(data.length - 24).hashCode()
            "inline:${data.length}:${data.hashCode()}:$head:$tail@$targetPx"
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
fun rememberAttachmentImage(attachment: Attachment, targetPx: Int): ImageBitmap? {
    val context = LocalContext.current
    val safeTargetPx = targetPx.coerceAtLeast(1)
    val cacheKey = remember(attachment.path, attachment.data, safeTargetPx) {
        AttachmentImageCache.keyOf(attachment, safeTargetPx)
    }
    val cached = AttachmentImageCache.get(cacheKey)
    var bitmap by remember(cacheKey) { mutableStateOf(cached) }
    val active = cached ?: bitmap
    if (active == null) {
        LaunchedEffect(cacheKey) {
            val decoded = withContext(Dispatchers.IO) {
                AttachmentImageCache.get(cacheKey) ?: run {
                    val fresh = (if (attachment.isStored) {
                        AttachmentFiles.resolveFile(context, attachment)?.let { file ->
                            decodeSampledFile(file.absolutePath, safeTargetPx)
                        }
                    } else null) ?: if (attachment.data.isNotEmpty()) {
                        runCatching { Base64.decode(attachment.data, Base64.NO_WRAP) }.getOrNull()
                            ?.let { decodeSampledBytes(it, safeTargetPx) }
                    } else null
                    fresh?.also { AttachmentImageCache.put(cacheKey, it) }
                }
            }
            bitmap = decoded
        }
    }
    return active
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
fun PendingAttachment(spec: Attachment, onRemove: () -> Unit, onOpen: () -> Unit) {
    Box {
        AttachmentSurface(inUserBubble = false) {
            when (spec.kind) {
                Attachment.Kind.IMAGE -> ImageThumb(spec, ThumbSize, onClick = onOpen)
                Attachment.Kind.TEXT -> FileChip(spec, onClick = onOpen)
            }
        }
        RemoveBadge(onRemove, Modifier.align(Alignment.TopEnd))
    }
}

/** 输入栏上方那一排：横向可滚，附件多了也不会把输入栏撑高。 */
@Composable
fun PendingAttachmentsRow(
    attachments: List<Attachment>,
    onRemove: (Attachment) -> Unit,
    onOpen: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        attachments.forEach { spec ->
            PendingAttachment(
                spec = spec,
                onRemove = { onRemove(spec) },
                onOpen = { onOpen(spec) },
            )
        }
    }
}

/** 右上角的小 ✕。深色圆底 + 白叉，压在任何底图上都看得清。 */
@Composable
private fun RemoveBadge(onRemove: () -> Unit, modifier: Modifier = Modifier) {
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
            contentDescription = stringResource(R.string.attach_remove),
            tint = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.size(11.dp),
        )
    }
}

@Composable
private fun ImageThumb(spec: Attachment, size: Dp, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val surface = LocalAttachmentSurface.current
    val density = LocalDensity.current
    val target = with(density) { size.roundToPx() }
    val bitmap = rememberAttachmentImage(spec, target)

    Box(
        modifier = Modifier
            .size(size)
            .clip(SoftShape)
            .background(surface.background)
            .border(1.dp, surface.border, SoftShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = spec.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = AppIcons.Image,
                contentDescription = null,
                tint = colors.placeholder,
                modifier = Modifier.size(20.dp),
            )
        }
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
            imageVector = AppIcons.FileText,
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
                text = stringResource(R.string.attach_char_count, spec.data.length),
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
 * 一条消息携带的附件（用户气泡里）。
 *
 * 图片按原始比例占位（用存下来的宽高先撑住），**避免解码完成后高度跳一下** ——
 * 聊天流里跳高度会连带把滚动位置顶掉。
 */
@Composable
fun MessageAttachments(
    attachments: List<Attachment>,
    onOpenImage: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
    /** 在用户气泡里时换一套配色 —— 灰底灰框压在蓝气泡上很脏。 */
    inUserBubble: Boolean = false,
) {
    if (attachments.isEmpty()) return
    val images = attachments.filter { it.isImage }
    val files = attachments.filter { !it.isImage }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        images.forEach { spec ->
            AttachmentSurface(inUserBubble = inUserBubble) {
                BubbleImage(spec, onClick = { onOpenImage(spec) })
            }
        }
        files.forEach { spec ->
            AttachmentSurface(inUserBubble = inUserBubble) {
                FileChip(spec, onClick = {})
            }
        }
    }
}

/**
 * 附件的底板配色。
 *
 * 两种场合各一套：
 * - 常规（输入栏上方、AI 侧）：浅灰底 + 描边，跟页面其它卡片一致
 * - **用户气泡内**：用正文色的低透明度去压蓝底。灰底灰框在蓝气泡上像贴了张
 *   打了补丁的纸，而低透明度黑既保持了气泡的整体感，又仍然分得出"这是一块内容"。
 */
@Composable
private fun AttachmentSurface(
    inUserBubble: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    val background = if (inUserBubble) colors.onUserBubble.copy(alpha = 0.06f) else colors.fieldBackground
    val border = if (inUserBubble) colors.onUserBubble.copy(alpha = 0.14f) else colors.outline
    CompositionLocalProvider(LocalAttachmentSurface provides AttachmentSurfaceColors(background, border)) {
        content()
    }
}

private data class AttachmentSurfaceColors(val background: Color, val border: Color)

private val LocalAttachmentSurface = staticCompositionLocalOf {
    AttachmentSurfaceColors(Color.Unspecified, Color.Unspecified)
}

@Composable
private fun BubbleImage(spec: Attachment, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val surface = LocalAttachmentSurface.current
    val density = LocalDensity.current
    val target = with(density) { BubbleImageWidth.roundToPx() }
    val bitmap = rememberAttachmentImage(spec, target)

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
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = spec.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = AppIcons.Image,
                contentDescription = null,
                tint = colors.placeholder,
                modifier = Modifier.size(24.dp),
            )
        }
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
) {
    val colors = LocalChatColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        // demo `.grid`：四格等宽，「生成图片」是高亮的那一格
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
            AttachmentTile(
                label = stringResource(R.string.attach_generate_image),
                icon = AppIcons.Wand,
                onClick = onGenerateImage,
                seed = 34,
                hot = true,
                modifier = Modifier.weight(1f),
            )
        }
        // demo `.opts`：虚线隔开的一行设置
        Spacer(Modifier.height(14.dp))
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
                .crayonBorder(TileIconShape, width = 1.8.dp, seed = seed),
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

/** 图片按 Fit 缩放居中。支持真双指捏合缩放、双击放大、长按瞬时看原图及底栏快捷操作。 */
@Composable
fun AttachmentViewerDialog(
    images: List<Attachment>,
    initial: Attachment,
    onDismiss: () -> Unit,
    onModify: ((Attachment) -> Unit)? = null,
    originalFor: (Attachment) -> Attachment? = { null },
    isFavoriteFor: ((Attachment) -> Boolean)? = null,
    onToggleFavorite: ((Attachment) -> Unit)? = null,
    onCircleEdit: ((Attachment) -> Unit)? = null,
    onClipToZine: ((Attachment) -> Unit)? = null,
    onMintSticker: ((Attachment) -> Unit)? = null,
    onSaveToVault: ((Attachment) -> Unit)? = null,
    onSaveImage: ((Attachment) -> Unit)? = null,
    onUseAsReference: ((Attachment) -> Unit)? = null,
) {
    val context = LocalContext.current
    // 全屏尺寸解码：屏幕最长边的真实像素数（上限 2048px），清晰又不把超大原图整张解进内存
    val target = remember(context) {
        val metrics = context.resources.displayMetrics
        max(metrics.widthPixels, metrics.heightPixels).coerceIn(1080, 2048)
    }

    val pages = images.ifEmpty { listOf(initial) }
    val startIndex = pages.indexOf(initial).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = startIndex) { pages.size }
    val current = pages.getOrNull(pagerState.currentPage) ?: initial
    val currentOriginal = originalFor(current)
    val pagerScope = rememberCoroutineScope()
    val zoomState = rememberSaveable(pagerState.currentPage) { mutableFloatStateOf(1f) }

    JournalImageViewer(
        title = stringResource(R.string.v3_viewer_chat_attachment),
        zoomState = zoomState,
        subtitle = current.name,
        count = if (pages.size > 1) "${pagerState.currentPage + 1}/${pages.size}" else null,
        onDismiss = onDismiss,
        footer = {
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
                if (current.width > 0) append("${current.width}×${current.height}")
                if (fileSize != null) {
                    if (isNotEmpty()) append(" · ")
                    append(fileSize)
                }
                if (currentOriginal != null) {
                    if (isNotEmpty()) append(" · ")
                    append(stringResource(R.string.viewer_peek_original))
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
            )
            val hasActions = onCircleEdit != null || onModify != null || onClipToZine != null ||
                onMintSticker != null || onSaveToVault != null || onSaveImage != null ||
                onUseAsReference != null || onToggleFavorite != null
            if (hasActions) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onCircleEdit != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.markup_action),
                            emphasized = true,
                            onClick = { onCircleEdit(current) },
                        )
                    }
                    if (onModify != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.image_chat_modify),
                            emphasized = onCircleEdit == null,
                            onClick = { onModify(current) },
                        )
                    }
                    if (onUseAsReference != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.imagegen_as_reference),
                            onClick = { onUseAsReference(current) },
                        )
                    }
                    if (onClipToZine != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.zine_clip_action),
                            onClick = { onClipToZine(current) },
                        )
                    }
                    if (onMintSticker != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.sticker_mint_action),
                            onClick = { onMintSticker(current) },
                        )
                    }
                    if (onSaveToVault != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.imagegen_opt_vault),
                            onClick = { onSaveToVault(current) },
                        )
                    }
                    if (onToggleFavorite != null && isFavoriteFor != null) {
                        val fav = isFavoriteFor(current)
                        ViewerFooterChip(
                            text = if (fav) "★ " + stringResource(R.string.gallery_unfavorite) else "☆ " + stringResource(R.string.gallery_favorite),
                            emphasized = fav,
                            onClick = { onToggleFavorite(current) },
                        )
                    }
                    if (onSaveImage != null) {
                        ViewerFooterChip(
                            text = stringResource(R.string.imagegen_save),
                            onClick = { onSaveImage(current) },
                        )
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                val attachment = pages[page]
                // 每页按需解码。翻页时只保留 Pager 组合的附近图片。
                val pageBitmap = rememberAttachmentImage(attachment, target)
                val pageOriginal = originalFor(attachment)
                val originalBitmap = pageOriginal?.let { rememberAttachmentImage(it, target) }
                Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
                    if (pageBitmap != null) {
                        com.simplechat.app.ui.common.ZoomableViewerSurface(
                            bitmap = pageBitmap,
                            contentDescription = attachment.name,
                            zoomState = zoomState,
                            originalBitmap = originalBitmap,
                            onSingleTap = onDismiss,
                        )
                    } else {
                        Icon(
                            imageVector = AppIcons.Image,
                            contentDescription = null,
                            tint = LocalContentColor.current.copy(alpha = 0.68f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
            if (pages.size > 1) {
                val ink = LocalContentColor.current
                val canGoBack = pagerState.currentPage > 0
                val canGoForward = pagerState.currentPage < pages.lastIndex
                val buttonBackground = Color.Black.copy(alpha = 0.72f)
                IconCircleButton(
                    icon = AppIcons.ChevronLeft,
                    contentDescription = stringResource(R.string.v3_viewer_previous),
                    onClick = { pagerScope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
                    size = 48.dp,
                    enabled = canGoBack,
                    background = buttonBackground,
                    tint = if (canGoBack) ink else ink.copy(alpha = 0.45f),
                )
                IconCircleButton(
                    icon = AppIcons.ChevronRight,
                    contentDescription = stringResource(R.string.v3_viewer_next),
                    onClick = { pagerScope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                    size = 48.dp,
                    enabled = canGoForward,
                    background = buttonBackground,
                    tint = if (canGoForward) ink else ink.copy(alpha = 0.45f),
                )
            }
        }
    }
}

@Composable
private fun ViewerFooterChip(
    text: String,
    onClick: () -> Unit,
    emphasized: Boolean = false,
) {
    val ink = LocalContentColor.current
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = ink.copy(alpha = if (emphasized) 0.22f else 0.10f),
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = ink.copy(alpha = if (emphasized) 0.78f else 0.48f),
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
        )
    }
}
