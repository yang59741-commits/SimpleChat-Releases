package com.simplechat.app.ui.adventure

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureBookStatus
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.ui.chat.AdventureController
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdventureBookCoverSheet(
    book: AdventureBlueprint,
    progress: AdventureBookProgress,
    status: AdventureBookStatus,
    adventure: AdventureController,
    adventureStore: AdventureStore,
    companionName: String,
    onDismiss: () -> Unit,
    onStartFresh: () -> Unit,
    onResumeBookmark: () -> Unit,
    onReview: () -> Unit,
    onExport: () -> Unit,
    onDeleteCustom: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val busy = adventure.busy
    var confirmDelete by remember { mutableStateOf(false) }
    var coverVersion by remember(book.id) { mutableIntStateOf(0) }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = decodeScaledCoverBitmap(context, uri, maxSide = 640) ?: return@runCatching false
                    try {
                        val out = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                        adventureStore.saveCoverImage(book.id, out.toByteArray())
                        true
                    } finally {
                        bmp.recycle()
                    }
                }.getOrDefault(false)
            }
            if (saved) coverVersion++
        }
    }

    val baseColor = Color(book.spineColorHex)
    val coverBg = if (dark) lerp(Color(0xFF241C17), baseColor, 0.30f) else lerp(Color(0xFFFFFAF0), baseColor, 0.58f)
    val ink = if (dark) Color(0xFFF7ECD9) else Color(0xFF3A2D24)
    val edge = if (dark) Color(0xFFA08A72) else Color(0xFF4E3B2E)
    val leafShape = RoundedCornerShape(topStart = 6.dp, topEnd = 12.dp, bottomEnd = 12.dp, bottomStart = 8.dp)
    val faceShape = RoundedCornerShape(topStart = 8.dp, topEnd = 15.dp, bottomEnd = 16.dp, bottomStart = 9.dp)
    val isInProgress = status == AdventureBookStatus.IN_PROGRESS && progress.activeConversationId != null
    val hasCleared = status == AdventureBookStatus.COMPLETED || progress.unlockedEndingIds.isNotEmpty()
    val endingsTotal = book.endingNodes().size.coerceAtLeast(1)
    val unlockedCount = progress.unlockedEndingIds.size

    CrayonSheet(onDismiss = onDismiss, dismissEnabled = !busy) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 实体绘本封面：底下垫着微露的书页边缘 + 左侧装订折痕 + 150dp 上色封面插画 + 书签/通关章
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
            ) {
                // 书页叠层（右下微露 6dp）
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .offset(x = 6.dp, y = 6.dp)
                        .background(colors.card, leafShape)
                        .crayonBorder(leafShape, color = colors.softLine, width = 1.4.dp, seed = 13),
                )

                // 封面主体
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(coverBg, faceShape)
                        .clip(faceShape)
                        .crayonBorder(faceShape, color = edge, width = 1.9.dp, seed = Math.floorMod(book.id.hashCode(), 97)),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        AdventureCoverPicture(
                            book = book,
                            coverFile = adventureStore.coverFile(book.id),
                            version = coverVersion,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 13.dp)
                                .height(150.dp)
                                .clip(RoundedCornerShape(topEnd = 14.dp)),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 28.dp, end = 18.dp, top = 12.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = book.title,
                                style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 28.sp),
                                fontWeight = FontWeight.Bold,
                                color = ink,
                            )
                            Text(
                                text = book.hook,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp, lineHeight = 23.sp),
                                color = ink.copy(alpha = 0.88f),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // 左侧装订竖线
                    Canvas(Modifier.matchParentSize()) {
                        val x = 13.dp.toPx()
                        drawLine(
                            color = edge.copy(alpha = 0.55f),
                            start = Offset(x, 2.dp.toPx()),
                            end = Offset(x, size.height - 2.dp.toPx()),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                    }

                    // 已通关印章压在封面右下
                    if (hasCleared) {
                        AdventureSeal(
                            text = stringResource(
                                if (progress.isFullyCollected(book)) R.string.adventure_book_stamp_all
                                else R.string.adventure_book_stamp_clear,
                            ),
                            color = AdventureTicketColors.seal(dark),
                            paper = if (dark) Color(0xFF261E18) else Color(0xFFFFF9EC),
                            size = 86.dp,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 96.dp, end = 14.dp),
                        )
                    }
                }

                // 游玩中从右上探出的小红书签（点击直达上次进度）
                if (isInProgress) {
                    Canvas(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-22).dp, y = (-6).dp)
                            .size(width = 24.dp, height = 62.dp)
                            .clickable(enabled = !busy, role = Role.Button, onClick = onResumeBookmark),
                    ) {
                        drawPath(
                            Path().apply {
                                lineTo(size.width, 0f)
                                lineTo(size.width, size.height)
                                lineTo(size.width / 2f, size.height * 0.78f)
                                lineTo(0f, size.height)
                                close()
                            },
                            Color(0xFFCF4B3C),
                        )
                    }
                }
            }

            // 四栏元数据：题材 / 篇幅 / 结局 / 登场
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BookMetaCell(stringResource(R.string.adventure_book_meta_genre), book.genreLabel)
                BookMetaCell(
                    stringResource(R.string.adventure_book_meta_length),
                    if (book.isYiHui) stringResource(R.string.adventure_free_turns)
                    else stringResource(R.string.adventure_book_meta_turns_short, book.turns),
                )
                if (book.isYiHui) {
                    BookMetaCell(stringResource(R.string.adventure_collection), "${progress.collectionPercent(book)}%")
                } else {
                    BookMetaCell(stringResource(R.string.adventure_book_meta_endings), "$unlockedCount / $endingsTotal")
                }
                BookMetaCell(
                    stringResource(R.string.adventure_book_meta_cast),
                    if (book.isYiHui) "伊、荟" else book.npcs.joinToString("、") { it.name }.ifBlank { "—" },
                    modifier = Modifier.widthIn(max = 120.dp),
                )
            }

            if (busy) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AdventureWaiting(stringResource(R.string.adventure_ui_departing))
                    AdventureTextLink(stringResource(R.string.action_cancel), adventure::cancel)
                }
                return@Column
            }

            adventure.error?.let { err ->
                Text(err, color = colors.dangerText, style = MaterialTheme.typography.bodySmall)
            }

            val blocked = adventure.actionBlocked
            if (blocked) Text(stringResource(R.string.adventure_ui_wait), color = colors.processText)

            // 唯一主按钮 + 下方一行轻量小字链接
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    isInProgress -> AdventureMainButton(
                        text = stringResource(R.string.adventure_book_bookmark),
                        onClick = onResumeBookmark,
                        enabled = true,
                    )
                    hasCleared -> AdventureMainButton(
                        text = stringResource(R.string.adventure_book_replay),
                        onClick = onStartFresh,
                        enabled = !blocked,
                    )
                    else -> AdventureMainButton(
                        text = stringResource(R.string.adventure_book_open_new, companionName),
                        onClick = onStartFresh,
                        enabled = !blocked,
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    if (isInProgress) {
                        AdventureTextLink(
                            text = stringResource(R.string.adventure_book_restart),
                            onClick = onStartFresh,
                            enabled = !blocked,
                        )
                    }
                    if (progress.latestConversationId != null) {
                        AdventureTextLink(
                            text = stringResource(
                                if (adventureStore.endingIdForConversation(progress.latestConversationId) != null)
                                    R.string.adventure_book_view_endings else R.string.adventure_ui_review,
                            ),
                            onClick = onReview,
                        )
                    }
                    AdventureTextLink(
                        text = stringResource(R.string.adventure_book_export),
                        onClick = onExport,
                    )
                    if (!book.builtIn) {
                        AdventureTextLink(
                            text = stringResource(R.string.adventure_book_cover_pick),
                            onClick = {
                                coverPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        )
                        AdventureTextLink(
                            text = stringResource(R.string.adventure_book_delete),
                            onClick = { confirmDelete = true },
                            color = colors.dangerText,
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AppConfirmDialog(
            title = stringResource(R.string.adventure_book_delete),
            message = stringResource(R.string.adventure_book_delete_confirm, book.title),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                onDeleteCustom()
            },
        )
    }
}

@Composable
private fun BookMetaCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.5.sp),
            color = LocalChatColors.current.processText,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 将用户相册封面按比例降采样至 maxSide 以内，自动尊重 EXIF 方向并避免原图 OOM。 */
private fun decodeScaledCoverBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width.coerceAtLeast(1)
            val h = info.size.height.coerceAtLeast(1)
            val longest = maxOf(w, h)
            if (longest > maxSide) {
                val scale = maxSide.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    (w * scale).toInt().coerceAtLeast(1),
                    (h * scale).toInt().coerceAtLeast(1),
                )
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val rawW = bounds.outWidth
    val rawH = bounds.outHeight
    if (rawW <= 0 || rawH <= 0) return null
    var sample = 1
    while (maxOf(rawW / sample, rawH / sample) > maxSide * 2) {
        sample *= 2
    }
    val decoded = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val longest = maxOf(decoded.width, decoded.height)
    if (longest <= maxSide) return decoded
    val scale = maxSide.toFloat() / longest.toFloat()
    val scaled = Bitmap.createScaledBitmap(
        decoded,
        (decoded.width * scale).toInt().coerceAtLeast(1),
        (decoded.height * scale).toInt().coerceAtLeast(1),
        true,
    )
    if (scaled !== decoded) decoded.recycle()
    return scaled
}
