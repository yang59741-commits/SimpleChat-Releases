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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.ui.chat.ConversationActivity
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.assignConversationAvatarIndices
import com.simplechat.app.ui.common.pickConversationAvatar
import com.simplechat.app.ui.common.rememberConversationAvatars
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberPressPosition
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * 抽屉内**所有全宽元素**共用的左右内边距（demo `.drawer` 的 `padding: 0 16px`）。
 *
 * 搜索框、按钮、分组标题、会话行高亮都从它取值，左右才对得齐。
 */
private val DrawerInset = Space.Screen

/** demo `.search` 的手绘圆角：四个角各差一两 dp。 */
private val SearchShape = SketchShape(16.dp to 16.dp, 18.dp to 18.dp, 15.dp to 15.dp, 19.dp to 19.dp)

/** demo `.conv` 的选中块：14dp 圆角。 */
private val ConvShape = RoundedCornerShape(14.dp)

/** 生图会话封面缩略图圆角。 */
private val ImageCoverShape = RoundedCornerShape(10.dp)

/** 普通聊天 / 生图聊天分段开关的稳定选项列表，避免每次重组重新分配。 */
private val DrawerTabOptions = listOf(false, true)

/**
 * 侧拉会话列表（demo `.drawer`）。
 *
 * ```
 * 历史对话                    ✕
 * [ 🔍 搜索对话 ]              ← 点击进入全屏搜索页
 * [ ✎ 新建对话 ]              ← 浮起的卡片按钮
 * [ 普通聊天 | 生图聊天 ]
 * 置顶
 *   (头像) 会话 A
 * 今天
 *   (头像) 会话 B …
 * - - - - - - - - - - - - - -
 * (我) 我的                ⚙  ← 总设置入口固定在底部
 * ```
 */
@Composable
fun HistoryDrawerContent(
    conversations: List<ConversationEntity>,
    imageChats: Boolean,
    searchHint: String,
    onImageChatsChange: (Boolean) -> Unit,
    currentConversationId: String?,
    selectionMode: Boolean,
    selectedIds: List<String>,
    onSearchClick: () -> Unit,
    onClick: (ConversationEntity) -> Unit,
    onEnterSelection: (ConversationEntity) -> Unit,
    onToggleSelection: (String) -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onTogglePin: (ConversationEntity) -> Unit,
    onDelete: (ConversationEntity) -> Unit,
    onExitSelection: () -> Unit,
    onPinSelected: (Boolean) -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenSettings: () -> Unit,
    onNewConversation: () -> Unit = {},
    onClose: () -> Unit = {},
    imageChatCovers: Map<String, Attachment> = emptyMap(),
    statusFor: (String) -> ConversationActivity = { ConversationActivity.IDLE },
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val profile = rememberAssistantProfile()
    val drawerAvatars = rememberConversationAvatars()
    // 抽屉级复用常用蜡笔图标的 VectorPainter，避免首屏 15 行会话重复光栅化同一组路径
    val sharedMorePainter = rememberVectorPainter(AppIcons.More)
    val sharedPinPainter = rememberVectorPainter(AppIcons.Pin)
    val sharedImagePainter = rememberVectorPainter(AppIcons.Image)
    val sharedCirclePainter = rememberVectorPainter(AppIcons.Circle)
    val sharedCircleCheckPainter = rememberVectorPainter(AppIcons.CircleCheck)

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper(),
    ) {
        Spacer(Modifier.statusBarsPadding())

        // ── 标题行：历史对话 ✕ ─────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = DrawerInset + 2.dp, end = DrawerInset - 6.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.topbar_history),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.drawer_close),
                onClick = onClose,
                size = 36.dp,
                iconSize = 20.dp,
            )
        }

        // ── 搜索框：点击进入全屏搜索页 ────────────────────
        SearchBox(hint = searchHint, onClick = onSearchClick)

        // ── 新建对话 ─────────────────────────────────────
        NewChatButton(onClick = onNewConversation)

        // 分段控件的 label 不是 @Composable：文案先在外面取好
        val chatsLabel = stringResource(R.string.hist_tab_chats)
        val imageChatsLabel = stringResource(R.string.hist_tab_image_chats)
        SegmentedSwitch(
            options = DrawerTabOptions,
            selected = imageChats,
            onSelect = { images -> if (imageChats != images) onImageChatsChange(images) },
            label = { images -> if (images) imageChatsLabel else chatsLabel },
            modifier = Modifier.padding(horizontal = DrawerInset).padding(top = 4.dp),
            height = 36.dp,
        )

        if (selectionMode) {
            SelectionHeader(count = selectedIds.size)
        }

        // ── 列表 ─────────────────────────────────────────
        val grouped = remember(conversations) { groupConversations(conversations) }
        val selectedIdSet = remember(selectedIds) {
            if (selectedIds.isEmpty()) emptySet() else selectedIds.toHashSet()
        }
        val flatIds = remember(grouped) { grouped.flatMap { (_, list) -> list.map { it.id } } }
        val avatarIndices = remember(flatIds, drawerAvatars.size) {
            assignConversationAvatarIndices(
                conversationIds = flatIds,
                count = drawerAvatars.size,
            )
        }
        val placeholderIndices = remember(flatIds) {
            assignConversationAvatarIndices(
                conversationIds = flatIds,
                count = DrawerPlaceholderLightBg.size,
            )
        }

        if (conversations.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (imageChats) R.string.hist_empty_image_chats else R.string.hist_empty),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.processText,
                )
            }
        } else {
            LazyColumn(
                state = key(imageChats) { rememberLazyListState() },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(top = 2.dp, bottom = 8.dp),
            ) {
                grouped.forEach { (group, items) ->
                    item(key = "header-${group.name}", contentType = "header") {
                        GroupHeader(label = group.label)
                    }
                    items(items = items, key = { it.id }, contentType = { "conversation" }) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            activity = statusFor(conversation.id),
                            current = conversation.id == currentConversationId,
                            selectionMode = selectionMode,
                            selected = conversation.id in selectedIdSet,
                            onClick = {
                                if (selectionMode) {
                                    onToggleSelection(conversation.id)
                                } else {
                                    onClick(conversation)
                                }
                            },
                            onEnterSelection = { onEnterSelection(conversation) },
                            onRename = { onRename(conversation) },
                            onTogglePin = { onTogglePin(conversation) },
                            onDelete = { onDelete(conversation) },
                            morePainter = sharedMorePainter,
                            pinPainter = sharedPinPainter,
                            circlePainter = sharedCirclePainter,
                            circleCheckPainter = sharedCircleCheckPainter,
                            leading = {
                                val drawerAvatar = if (drawerAvatars.isNotEmpty()) {
                                    val idx = avatarIndices[conversation.id]
                                    if (idx != null) {
                                        drawerAvatars.getOrNull(idx)
                                    } else {
                                        pickConversationAvatar(drawerAvatars, conversation.id)
                                    }
                                } else {
                                    null
                                }
                                ConversationBadge(
                                    imageChat = conversation.imageChat == true,
                                    imageCover = imageChatCovers[conversation.id],
                                    // 优先轮换用户在工坊配置的侧边栏头像集；否则若有主头像则用主头像；均未配置时画柔和手账色块圆章
                                    avatar = drawerAvatar ?: profile.avatar,
                                    preClippedAvatar = drawerAvatar != null,
                                    darkMuted = drawerAvatar != null,
                                    placeholderTitle = conversation.title,
                                    placeholderToneIndex = placeholderIndices[conversation.id] ?: 0,
                                    imagePainter = sharedImagePainter,
                                )
                            },
                        )
                    }
                }
            }
        }

        // ── 底部：多选操作栏 / 「我的」 ────────────────────
        DashedDivider(Modifier.padding(horizontal = DrawerInset))

        if (selectionMode) {
            SelectionActionBar(
                count = selectedIds.size,
                onPin = { onPinSelected(true) },
                onDelete = onDeleteSelected,
                onCancel = onExitSelection,
            )
        } else {
            DrawerFoot(onClick = onOpenSettings)
        }

        // 手势条（"小白条"）不遮挡底部入口 —— 抽屉自己铺满整屏，底部必须自己让位
        Spacer(Modifier.navigationBarsPadding())
        Spacer(Modifier.height(6.dp))
    }
}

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

/** 未配置侧边栏或主头像时的柔和手账色板（日/夜各 6 档，相邻会话自动去重）。 */
private val DrawerPlaceholderLightBg = listOf(
    Color(0xFFF6E7C3),
    Color(0xFFD6E9F2),
    Color(0xFFDCEBD5),
    Color(0xFFE7DFEE),
    Color(0xFFF6DCD6),
    Color(0xFFF9E1CF),
)

private val DrawerPlaceholderDarkBg = listOf(
    Color(0xFF473C26),
    Color(0xFF283E4A),
    Color(0xFF2D422C),
    Color(0xFF3C334B),
    Color(0xFF4B302C),
    Color(0xFF4C3526),
)

private val DrawerPlaceholderLightInk = listOf(
    Color(0xFF6B4F1D),
    Color(0xFF27526A),
    Color(0xFF35582C),
    Color(0xFF4E3B6B),
    Color(0xFF77382F),
    Color(0xFF7B4121),
)

private val DrawerPlaceholderDarkInk = listOf(
    Color(0xFFF1D494),
    Color(0xFFA7D3EB),
    Color(0xFFB3D9A3),
    Color(0xFFD0C0EC),
    Color(0xFFF2B6AC),
    Color(0xFFF5C1A0),
)

private fun conversationInitialBadgeText(title: String): String {
    val first = title.trim().firstOrNull { it.isLetterOrDigit() }
    return first?.uppercase() ?: "✦"
}

/** 会话行最前面的小圆：普通聊天优先展示用户侧边栏头像或主头像，未配置时显示柔和手账色块圆章；生图聊天优先展示首张生成图缩略图。 */
@Composable
private fun ConversationBadge(
    imageChat: Boolean,
    imageCover: Attachment?,
    avatar: ImageBitmap?,
    preClippedAvatar: Boolean,
    darkMuted: Boolean,
    placeholderTitle: String,
    placeholderToneIndex: Int,
    imagePainter: Painter? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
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
    } else if (avatar != null) {
        AssistantAvatar(
            avatar = avatar,
            size = 34.dp,
            contentDescription = null,
            borderWidth = 0.dp,
            darkMuted = darkMuted,
            preClipped = preClippedAvatar,
        )
    } else {
        val idx = Math.floorMod(placeholderToneIndex, DrawerPlaceholderLightBg.size)
        val bg = if (dark) DrawerPlaceholderDarkBg[idx] else DrawerPlaceholderLightBg[idx]
        val fg = if (dark) DrawerPlaceholderDarkInk[idx] else DrawerPlaceholderLightInk[idx]
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(bg, CircleShape)
                .border(1.1.dp, fg.copy(alpha = if (dark) 0.28f else 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = conversationInitialBadgeText(placeholderTitle),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = fg,
                maxLines = 1,
            )
        }
    }
}

/** demo `.newbtn`：卡片色、`--r` 手绘圆角、硬投影，粗体字。 */
@Composable
private fun NewChatButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(start = DrawerInset, end = DrawerInset, top = 12.dp, bottom = 8.dp)
            .fillMaxWidth()
            .crayonPressable(
                shape = SketchShapes.CardNeat,
                background = LocalChatColors.current.card,
                onClick = onClick,
                seed = 5,
                wobble = 0.4f,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.MessageSquarePlus,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(R.string.topbar_new_chat),
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** demo `.drawer .foot`：用户色的「我」圆 + 「我的」+ 设置钮。整行都能点。 */
@Composable
private fun DrawerFoot(onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = DrawerInset - 4.dp, end = DrawerInset - 4.dp, top = 8.dp)
            .crayonPressable(
                shape = ConvShape,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                role = Role.Button,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(colors.userBubble, CircleShape)
                .crayonBorder(CircleShape, color = colors.userBubbleLine, width = 1.6.dp, seed = 13),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.drawer_me_initial),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = colors.onUserBubble,
                maxLines = 1,
            )
        }
        Text(
            text = stringResource(R.string.drawer_me),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.Sliders,
            contentDescription = stringResource(R.string.settings_title),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = 6.dp).size(21.dp),
        )
    }
}

/** 多选模式下的底部操作栏。 */
@Composable
private fun SelectionActionBar(
    count: Int,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = LocalChatColors.current
    val enabled = count > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarAction(
            label = stringResource(R.string.action_pin),
            icon = AppIcons.Pin,
            enabled = enabled,
            onClick = onPin,
            modifier = Modifier.weight(1f),
        )
        BarAction(
            label = stringResource(R.string.action_delete),
            icon = AppIcons.Trash,
            enabled = enabled,
            tint = colors.danger,
            onClick = onDelete,
            modifier = Modifier.weight(1f),
        )
        BarAction(
            label = stringResource(R.string.action_cancel),
            icon = AppIcons.Close,
            enabled = true,
            onClick = onCancel,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BarAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val colors = LocalChatColors.current
    val color = when {
        !enabled -> colors.placeholder
        tint != null -> tint
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                enabled = enabled,
            )
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}

// ══════════════════════════════════════════════════════════
//  子组件
// ══════════════════════════════════════════════════════════

/** demo `.search.sk`：输入框底色、手绘圆角、蜡笔描边，次要色的占位字。 */
@Composable
private fun SearchBox(hint: String, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .padding(horizontal = DrawerInset)
            .fillMaxWidth()
            .crayonPressable(
                shape = SearchShape,
                background = colors.fieldBackground,
                onClick = onClick,
                shadow = false,
                seed = 9,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.Search,
            contentDescription = null,
            tint = colors.processText,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SelectionHeader(count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DrawerInset + 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.hist_selected_count, count),
            // 勾选时数字一直在变：等宽数字，整串不左右抖
            style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** demo `.grp`：12.5sp 次要色，左右缩进 4dp。 */
@Composable
private fun GroupHeader(label: String) {
    val colors = LocalChatColors.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
        color = colors.processText,
        modifier = Modifier.padding(start = DrawerInset + 4.dp, top = 14.dp, bottom = 6.dp),
    )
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
    pinPainter: Painter? = null,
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
                        selected || current -> colors.capsuleSelected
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
                Box(Modifier.fillMaxWidth()) {
                    Text(
                        text = highlightedTitle(conversation.title, highlightQuery, highlightColor),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selectionMode && activity != null) {
                        ConversationStatusIndicator(activity, Modifier.align(Alignment.CenterEnd).offset(x = 9.dp))
                    }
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
                /*
                 * 置顶标记用灰色：品牌色在列表里只留给「当前会话 / 搜索高亮」，
                 * 每条置顶都亮一个彩点，视线就被拉散了。
                 */
                if (conversation.pinned) {
                    Icon(
                        painter = pinPainter ?: rememberVectorPainter(AppIcons.Pin),
                        contentDescription = stringResource(R.string.a11y_pinned),
                        tint = colors.processText,
                        modifier = Modifier.size(15.dp),
                    )
                }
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
                        size = 32.dp,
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
    if (query.isBlank()) {
        append(title)
        return@buildAnnotatedString
    }
    val start = title.indexOf(query, ignoreCase = true)
    if (start < 0) {
        append(title)
        return@buildAnnotatedString
    }
    val end = start + query.length
    append(title.substring(0, start))
    withStyle(SpanStyle(color = highlightColor)) {
        append(title.substring(start, end))
    }
    append(title.substring(end))
}

/** 按时间分组。置顶恒在最前。 */
fun groupConversations(    conversations: List<ConversationEntity>,
    now: Long = System.currentTimeMillis(),
): List<Pair<HistoryGroup, List<ConversationEntity>>> =
    HistoryGroup.entries
        .map { group -> group to conversations.filter { groupOf(it, now) == group } }
        .filter { it.second.isNotEmpty() }
