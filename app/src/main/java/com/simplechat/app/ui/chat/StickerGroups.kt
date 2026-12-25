package com.simplechat.app.ui.chat

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.settings.ChoiceDialog
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun groupLabel(group: String?): String = when (group) {
    null -> stringResource(R.string.sticker_group_all)
    "" -> stringResource(R.string.sticker_group_default)
    else -> group
}

@Composable
internal fun StickerGroupBar(store: CustomStickerStore, selected: String?, onChange: (String?) -> Unit) {
    val groups by store.groups.collectAsState()
    var choosing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    val colors = LocalChatColors.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp)
                .crayonPressable(SketchShapes.Chip, colors.capsuleSelected, { choosing = true },
                    shadow = false, borderWidth = 1.dp, onClickLabel = stringResource(R.string.sticker_group_choose))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(groupLabel(selected), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = colors.sayText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(AppIcons.ChevronDown, null, Modifier.size(16.dp), tint = colors.sayText)
        }
        val create = stringResource(R.string.sticker_group_create)
        if (LocalDensity.current.fontScale > 1.3f) {
            IconCircleButton(AppIcons.PlusCircle, create, { creating = true }, size = 44.dp, iconSize = 22.dp)
        } else {
            CapsuleButton(create, onClick = { creating = true },
                modifier = Modifier.heightIn(min = 44.dp), leadingIcon = AppIcons.Add)
        }
    }
    if (choosing) {
        ChoiceDialog<String?>(
            title = stringResource(R.string.sticker_group_choose),
            options = listOf(null to groupLabel(null), "" to groupLabel("")) + groups.map { it to it },
            selected = selected,
            onDismiss = { choosing = false },
            onSelect = { choosing = false; onChange(it) },
        )
    }
    if (creating) {
        StickerGroupDialog(store, sticker = null, onDismiss = { creating = false }, onDone = {
            creating = false
            onChange(it)
        })
    }
}

@Composable
internal fun StickerGroupDialog(
    store: CustomStickerStore,
    sticker: CustomStickerRecord?,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val groups by store.groups.collectAsState()
    val ungrouped = groupLabel("")
    val all = groupLabel(null)
    var creating by remember { mutableStateOf(sticker == null) }
    var saving by remember { mutableStateOf(false) }

    fun apply(group: String) {
        if (saving) return
        val create = creating
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (create) store.createGroup(group, sticker?.id)
                    else store.moveToGroup(requireNotNull(sticker).id, group)
                }
                onDone(group)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, R.string.sticker_group_failed, Toast.LENGTH_SHORT).show()
            } finally {
                saving = false
            }
        }
    }

    if (creating) {
        val nameHint = stringResource(R.string.sticker_group_name, StickerGroupNameLimit)
        val duplicate = stringResource(R.string.sticker_group_duplicate)
        TextInputDialog(
            title = stringResource(if (sticker == null) R.string.sticker_group_create else R.string.sticker_group_create_move),
            initial = "",
            placeholder = nameHint,
            saving = saving,
            validate = { raw ->
                val name = raw.trim()
                when {
                    !validStickerGroup(name) -> nameHint
                    name == ungrouped || name == all || name in groups -> duplicate
                    else -> null
                }
            },
            onDismiss = { if (sticker == null) onDismiss() else creating = false },
            onConfirm = { apply(it.trim()) },
        )
    } else {
        ChoiceDialog<String?>(
            title = stringResource(R.string.sticker_group_move),
            options = listOf(null to stringResource(R.string.sticker_group_create_move), "" to ungrouped) + groups.map { it to it },
            selected = sticker?.group,
            onDismiss = { if (!saving) onDismiss() },
            onSelect = { target ->
                if (!saving) when (target) {
                    null -> creating = true
                    sticker?.group -> onDismiss()
                    else -> apply(target)
                }
            },
        )
    }
}
