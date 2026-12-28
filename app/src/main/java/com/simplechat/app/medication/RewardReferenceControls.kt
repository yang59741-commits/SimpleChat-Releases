package com.simplechat.app.medication

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 一张参考图的缩略图（3:4）。空的是虚线框加号，有图显示缩略图；点一下弹菜单：
 * 给了 [onCamera] 等就有「拍照 / 相册 / 文件」，给了 [onRemove] 且有图就有「移除」。
 */
@Composable
internal fun ReferenceThumb(
    file: java.io.File?,
    description: String,
    loading: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onCamera: (() -> Unit)? = null,
    onGallery: (() -> Unit)? = null,
    onFile: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    val thumb = rememberPhoto(file, maxSide = 480)
    var menu by remember { mutableStateOf(false) }
    val shape = SketchShapes.Small
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .then(
                    if (file == null) Modifier.dashedBorder(shape, colors.actionText, width = 1.3.dp)
                    else Modifier.hardShadow(shape, offsetX = 2.dp, offsetY = 2.dp)
                        .crayonBorder(shape, colors.softLine, width = SoftLineWidth, seed = 78),
                )
                .clip(shape)
                .paper(colors.fieldBackground)
                .clickable(enabled = enabled, role = Role.Button) { menu = true }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = accent, modifier = Modifier.size(24.dp))
                thumb != null -> Image(
                    bitmap = thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> Icon(AppIcons.Add, contentDescription = null, tint = colors.actionText, modifier = Modifier.size(24.dp))
            }
        }
        AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ImageSourceItems(onCamera, onGallery, onFile) { menu = false }
            if (file != null && onRemove != null) {
                if (onCamera != null) AppMenuDivider()
                AppMenuItem(stringResource(R.string.reward_ref_remove), AppIcons.Trash, destructive = true) {
                    menu = false
                    onRemove()
                }
            }
        }
    }
}

@Composable
internal fun EmptyReferenceSlot(modifier: Modifier) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Small
    val description = stringResource(R.string.v3_med_reference_slot_empty)
    Box(
        modifier = modifier.aspectRatio(3f / 4f)
            .dashedBorder(shape, colors.outline, width = 1.3.dp)
            .clip(shape)
            .paper(colors.fieldBackground.copy(alpha = 0.50f))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.Image, null, tint = colors.actionText, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ImageSourceItems(
    onCamera: (() -> Unit)?,
    onGallery: (() -> Unit)?,
    onFile: (() -> Unit)?,
    close: () -> Unit,
) {
    onCamera?.let { AppMenuItem(stringResource(R.string.attach_camera), AppIcons.Camera) { close(); it() } }
    onGallery?.let { AppMenuItem(stringResource(R.string.attach_gallery), AppIcons.Image) { close(); it() } }
    onFile?.let { AppMenuItem(stringResource(R.string.attach_file), AppIcons.FileText) { close(); it() } }
}

/** 一套画风：左边画风图（可换、可移除），中间编号和描述（点开编辑），右边删除整套。 */
@Composable
internal fun StyleRow(
    number: Int,
    style: RewardStyle,
    file: java.io.File?,
    loading: Boolean,
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    onRemoveImage: () -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReferenceThumb(
            file = file,
            description = stringResource(R.string.reward_style_image, number),
            loading = loading,
            enabled = enabled,
            onCamera = onCamera,
            onGallery = onGallery,
            onFile = onFile,
            onRemove = onRemoveImage,
            modifier = Modifier.width(54.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp)
                .clip(SketchShapes.Small)
                .clickable(role = Role.Button, onClick = onEditNote)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = stringResource(R.string.reward_style_label, number),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(2.dp))
            Text(
                text = style.note.ifBlank { stringResource(R.string.reward_style_note_empty) },
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconCircleButton(
                icon = AppIcons.Trash,
                contentDescription = stringResource(R.string.reward_style_delete),
                onClick = { menu = true },
                size = 48.dp,
                tint = colors.actionText,
            )
            // 删整套会连图一起删：多点一下确认，免得手滑
            AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
                AppMenuItem(stringResource(R.string.reward_style_delete), AppIcons.Trash, destructive = true) {
                    menu = false
                    onDelete()
                }
            }
        }
    }
}

/** 「添加画风」：选一张画风图，或者只写一段描述。 */
@Composable
internal fun AddStyleRow(
    loading: Boolean,
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    onNoteOnly: () -> Unit,
) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Button) { menu = true }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(AppIcons.Add, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.size(12.dp))
            Text(
                text = stringResource(R.string.reward_style_add),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.actionText,
            )
        }
        AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ImageSourceItems(onCamera, onGallery, onFile) { menu = false }
            AppMenuDivider()
            AppMenuItem(stringResource(R.string.reward_style_note_only), AppIcons.Palette) {
                menu = false
                onNoteOnly()
            }
        }
    }
}
