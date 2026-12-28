package com.simplechat.app.ui.chat

import com.simplechat.app.ui.common.favoritePop
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Attachments
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuHeader
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.FloatingImageViewer
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.ViewerFineInk
import com.simplechat.app.ui.common.ViewerInk
import com.simplechat.app.ui.common.ViewerPaper
import com.simplechat.app.ui.theme.TabularNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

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
