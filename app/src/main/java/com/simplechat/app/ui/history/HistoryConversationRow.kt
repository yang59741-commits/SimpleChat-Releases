package com.simplechat.app.ui.history

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.ui.chat.ConversationActivity
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalPin
import com.simplechat.app.ui.common.rememberPressPosition
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 生图会话封面缩略图圆角。 */
private val ImageCoverShape = RoundedCornerShape(10.dp)

private val conversationImageThumbCache = object : LruCache<String, ImageBitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

internal fun clearConversationImageThumbCache() {
    conversationImageThumbCache.evictAll()
}

private fun decodeSquareThumb(bytes: ByteArray, targetPx: Int): ImageBitmap? = runCatching {
    val edge = targetPx.coerceAtLeast(32)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val shortSide = min(bounds.outWidth, bounds.outHeight)
    if (shortSide <= 0) return null
    var sample = 1
    while (shortSide / (sample * 2) >= edge) sample *= 2
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
    }) ?: return null
    val crop = min(raw.width, raw.height)
    val square = Bitmap.createBitmap(raw, (raw.width - crop) / 2, (raw.height - crop) / 2, crop, crop)
    if (square !== raw) raw.recycle()
    val scaled = if (square.width == edge) {
        square
    } else {
        Bitmap.createScaledBitmap(square, edge, edge, true).also {
            if (it !== square) square.recycle()
        }
    }
    scaled.asImageBitmap()
}.getOrNull()

@Composable
private fun rememberConversationImageThumbnail(
    attachment: Attachment?,
    size: Dp = 34.dp,
): ImageBitmap? {
    if (attachment == null || !attachment.isImage) return null
    val context = LocalContext.current
    val targetPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
    val key = remember(attachment.path, attachment.name, attachment.data.length, targetPx) {
        if (attachment.isStored) "path:${attachment.path}:$targetPx"
        else "inline:${attachment.name}:${attachment.data.length}:${attachment.data.hashCode()}:$targetPx"
    }
    val cached = conversationImageThumbCache.get(key)
    val loaded by produceState<ImageBitmap?>(initialValue = cached, key1 = key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                val bytes = if (attachment.isStored) {
                    AttachmentFiles.read(context, attachment.path)
                } else {
                    runCatching { Base64.decode(attachment.data, Base64.NO_WRAP) }.getOrNull()
                }
                bytes?.let { decodeSquareThumb(it, targetPx) }?.also {
                    conversationImageThumbCache.put(key, it)
                }
            }
        }
    }
    return cached ?: loaded
}

/** 会话行最前面的小圆（demo `.conv .wolf` / `.conv .dot`）：普通聊天是助手头像，生图聊天优先展示首张生成图缩略图。 */
@Composable
internal fun ConversationBadge(
    imageChat: Boolean,
    imageCover: Attachment?,
    avatar: ImageBitmap?,
    darkMuted: Boolean,
    imagePainter: Painter? = null,
) {
    val colors = LocalChatColors.current
    if (imageChat) {
        val coverBitmap = rememberConversationImageThumbnail(imageCover, size = 34.dp)
        if (coverBitmap != null) {
            Image(
                bitmap = coverBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(34.dp)
                    .clip(ImageCoverShape)
                    .background(colors.fieldBackground, ImageCoverShape)
                    .border(1.1.dp, colors.outline, ImageCoverShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(colors.fieldBackground, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = imagePainter ?: rememberVectorPainter(AppIcons.Image),
                    contentDescription = null,
                    tint = colors.processText,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    } else {
        AssistantAvatar(
            avatar = avatar,
            size = 34.dp,
            contentDescription = null,
            borderWidth = 0.dp,
            darkMuted = darkMuted,
            preClipped = darkMuted,
        )
    }
}

@Composable
private fun ConversationStatusIndicator(activity: ConversationActivity, modifier: Modifier) {
    val label = when (activity) {
        ConversationActivity.IDLE -> return
        ConversationActivity.STREAMING -> stringResource(R.string.conversation_generating)
        ConversationActivity.FINISHED_UNSEEN -> stringResource(R.string.conversation_unseen)
        ConversationActivity.HAS_DRAFT -> stringResource(R.string.conversation_draft)
    }
    Box(
        modifier = modifier.size(10.dp).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        when (activity) {
            ConversationActivity.STREAMING -> CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 1.6.dp,
            )
            ConversationActivity.FINISHED_UNSEEN, ConversationActivity.HAS_DRAFT -> {
                val color = if (activity == ConversationActivity.HAS_DRAFT) LocalChatColors.current.warning
                    else if (LocalIsDarkTheme.current) CrayonMossDark else CrayonMossLight
                Box(Modifier.size(7.dp).background(color, CircleShape))
            }
            ConversationActivity.IDLE -> Unit
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationRow(
    conversation: ConversationEntity,
    today: LocalDate,
    current: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onEnterSelection: () -> Unit,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    activity: ConversationActivity? = null,
    highlightQuery: String = "",
    /** 搜索命中正文时的一行片段；仅标题命中时为 null。 */
    snippet: String? = null,
    /** 搜索页不支持多选，隐藏该项以免点了没反应。 */
    showMultiSelect: Boolean = true,
    /** 行首的小圆（头像 / 生图图标）。搜索页不画。 */
    leading: (@Composable () -> Unit)? = null,
    morePainter: Painter? = null,
    circlePainter: Painter? = null,
    circleCheckPainter: Painter? = null,
) {
    val colors = LocalChatColors.current
    // 高亮跟着主题色（Material 的 primary 就是设置页里选的品牌色）
    val highlightColor = MaterialTheme.colorScheme.primary
    var menuOpen by remember { mutableStateOf(false) }

    // 长按落点：菜单跟手从这里弹出，而不是贴到行边缘
    val (pressPosition, pressListener) = rememberPressPosition()

    // 内边距放在外层 Box 上：菜单的锚点因此也内缩，
    // 弹出的左边界与搜索框、分组标题对齐，而不是贴到屏幕边缘
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(pressListener)
            .padding(horizontal = DrawerInset - 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // demo `.conv.on`：当前会话铺一块淡淡的品牌色纸片
                .background(
                    when {
                        selected || (!selectionMode && current) -> colors.capsuleSelected
                        else -> Color.Transparent
                    },
                    ConvShape,
                )
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                    onLongClick = {
                        // 多选态下长按＝切换勾选；否则弹出上下文菜单
                        if (selectionMode) onClick() else menuOpen = true
                    },
                )
                .padding(horizontal = 8.dp, vertical = if (leading != null) 8.dp else 2.dp)
                // 单行时保持 46dp 的节奏；带片段时（搜索页）让它长高
                .heightIn(min = if (leading != null) 34.dp else 46.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (selectionMode) {
                Icon(
                    painter = if (selected) {
                        circleCheckPainter ?: rememberVectorPainter(AppIcons.CircleCheck)
                    } else {
                        circlePainter ?: rememberVectorPainter(AppIcons.Circle)
                    },
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(19.dp),
                )
            } else {
                leading?.invoke()
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = highlightedTitle(conversation.title, highlightQuery, highlightColor),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selectionMode && activity != null && activity != ConversationActivity.IDLE)
                        ConversationStatusIndicator(activity, Modifier.padding(start = 4.dp))
                }
                val locale = LocalConfiguration.current.locales[0]
                val time = remember(conversation.updatedAt, today, locale) {
                    val updated = Instant.ofEpochMilli(conversation.updatedAt).atZone(ZoneId.systemDefault())
                    val pattern = when {
                        updated.toLocalDate() == today -> "HH:mm"
                        updated.toLocalDate() > today.minusDays(7) -> "EEE"
                        else -> "M/d"
                    }
                    updated.format(DateTimeFormatter.ofPattern(pattern, locale))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (conversation.adventureState) {
                        "active", "ended", "returned" -> {
                            val dark = LocalIsDarkTheme.current
                            Text(
                                stringResource(R.string.adventure_ui_label),
                                modifier = Modifier
                                    .background(if (dark) Color(0xFF58401D) else Color(0xFFFFE8B9), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (dark) Color(0xFFFFDB93) else Color(0xFF6C4015),
                            )
                        }
                    }
                    Text(time, style = MaterialTheme.typography.labelSmall, color = colors.processText)
                }
                if (snippet != null) {
                    Spacer(Modifier.size(2.dp))
                    Text(
                        text = highlightedTitle(snippet, highlightQuery, highlightColor),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.5.sp),
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!selectionMode) {
                if (conversation.pinned) JournalPin(Modifier.size(17.dp))
                /*
                 * 「更多」= 长按菜单的可见入口（不知道能长按的人也找得到）。
                 * 刻意做轻：次要色、32dp —— 它在每一行都出现，抢眼就成了噪音。
                 */
                // 指示点借用「更多」前本来就有的 10dp 行间距，标题不额外让宽。
                Box {
                    IconCircleButton(
                        icon = AppIcons.More,
                        contentDescription = stringResource(R.string.a11y_chat_options),
                        onClick = { menuOpen = true },
                        tint = colors.processText,
                        size = 42.dp,
                        painter = morePainter,
                    )
                    if (activity != null) {
                        ConversationStatusIndicator(activity, Modifier.align(Alignment.CenterStart).offset(x = (-10).dp))
                    }
                }
            }
        }

        // 长按菜单：与对话页**同一个** AppMenu（同宽、同行高、同圆角、同内边距）
        AppMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            touchPoint = pressPosition(),
        ) {
            AppMenuItem(stringResource(R.string.action_rename), AppIcons.Edit) {
                menuOpen = false
                onRename()
            }
            AppMenuItem(
                label = if (conversation.pinned) {
                    stringResource(R.string.action_unpin)
                } else {
                    stringResource(R.string.action_pin)
                },
                icon = if (conversation.pinned) AppIcons.PinOff else AppIcons.Pin,
            ) {
                menuOpen = false
                onTogglePin()
            }
            if (showMultiSelect) {
                AppMenuItem(stringResource(R.string.hist_multi_select), AppIcons.ListChecks) {
                    menuOpen = false
                    onEnterSelection()
                }
            }
            // 分隔线固定接在危险操作之前 —— 结构不随数据变化
            AppMenuDivider()
            AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                menuOpen = false
                onDelete()
            }
        }
    }
}

/** 搜索时高亮匹配片段。高亮色由调用方给 —— **跟着主题色走**，写死品牌蓝会在换主题色后脱节。 */
private fun highlightedTitle(
    title: String,
    query: String,
    highlightColor: Color,
) = buildAnnotatedString {
    append(title)
    for (term in searchTerms(query)) {
        var start = title.indexOf(term, ignoreCase = true)
        while (start >= 0) {
            val end = start + term.length
            addStyle(SpanStyle(color = highlightColor), start, end)
            start = title.indexOf(term, end, ignoreCase = true)
        }
    }
}
