package com.simplechat.app.ui.common

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import java.io.IOException
import kotlinx.coroutines.launch

private enum class CardDestination { Close, EditProfile, Studio }

/**
 * 角色名片（demo 点头像弹出的 `.card`）：大头像、名字、几个标签、一列「键 · 值」。
 *
 * @param rows 名片下半截的信息行（模型、思考档位……），由调用方按当前对话给。
 */
@Composable
fun AssistantCardSheet(
    profile: AssistantProfile,
    tags: List<String>,
    rows: List<Pair<String, String>>,
    onEditProfile: () -> Unit,
    onDismiss: () -> Unit,
    immersiveRoleplay: Boolean,
    immersiveTargetKey: Any,
    switching: Boolean,
    onEnableImmersiveRoleplay: (Any) -> Unit,
    onOpenCharacterStudio: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)
    val openStudio = onOpenCharacterStudio ?: LocalOpenCharacterStudio.current
    var editedPrompt by rememberSaveable { mutableStateOf<String?>(null) }
    val prompt = editedPrompt ?: stored?.globalSystemPrompt.orEmpty()
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val promptLabel = stringResource(R.string.assistant_global_prompt)
    var promptFocused by remember { mutableStateOf(false) }
    var pendingDestination by rememberSaveable { mutableStateOf<CardDestination?>(null) }
    val dirty = editedPrompt != null && prompt != stored?.globalSystemPrompt
    fun leave(destination: CardDestination) {
        when (destination) {
            CardDestination.Close -> onDismiss()
            CardDestination.EditProfile -> onEditProfile()
            CardDestination.Studio -> {
                onDismiss()
                openStudio?.invoke()
            }
        }
    }
    fun requestExit(destination: CardDestination) {
        if (saving) return
        if (dirty) pendingDestination = destination else leave(destination)
    }
    fun save(destination: CardDestination) {
        if (saving || stored == null) return
        saving = true
        scope.launch {
            try {
                store.setGlobalSystemPrompt(prompt)
                Toast.makeText(context, R.string.assistant_global_prompt_saved, Toast.LENGTH_SHORT).show()
                leave(destination)
            } catch (_: IOException) {
                Toast.makeText(context, R.string.assistant_global_prompt_save_failed, Toast.LENGTH_SHORT).show()
            } finally {
                saving = false
            }
        }
    }
    CrayonSheet(onDismiss = { requestExit(CardDestination.Close) }, dismissEnabled = !saving, confirmDismiss = dirty) {
        PageGuide(TourChapter.CARD, ready = stored != null && !saving && pendingDestination == null) { link ->
            if (link == TourLink.IDENTITY) requestExit(CardDestination.EditProfile)
        }
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AssistantAvatar(avatar = profile.avatar, size = 86.dp, contentDescription = profile.name)
            Spacer(Modifier.height(10.dp))
            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tags.forEach { tag ->
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                            color = colors.processText,
                            modifier = Modifier
                                .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                                .padding(horizontal = 9.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            rows.forEach { (key, value) ->
                DashedDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = colors.placeholder,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            DashedDivider()
            ImmersiveRoleplayPreference(
                locked = immersiveRoleplay,
                targetKey = immersiveTargetKey,
                switching = switching,
                onEnable = onEnableImmersiveRoleplay,
            )
            DashedDivider()
            Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(promptLabel, style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.assistant_global_prompt_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier.padding(top = 3.dp, bottom = 8.dp),
                )
                BasicTextField(
                    value = prompt,
                    onValueChange = { editedPrompt = it },
                    enabled = stored != null && !saving,
                    minLines = 3,
                    maxLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.GlobalPrompt).semantics { contentDescription = promptLabel }
                        .onFocusChanged { promptFocused = it.isFocused }
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, color = if (promptFocused) colors.softLine else colors.outline, width = 1.2.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    decorationBox = { inner ->
                        Box {
                            if (prompt.isEmpty()) {
                                Text(stringResource(R.string.assistant_global_prompt_placeholder),
                                    style = MaterialTheme.typography.bodyLarge, color = colors.placeholder)
                            }
                            inner()
                        }
                    },
                )
            }
            if (openStudio != null) {
                Spacer(Modifier.height(6.dp))
                DashedDivider()
                CharacterStudioNavRow(
                    enabled = !saving,
                    onClick = { requestExit(CardDestination.Studio) },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.assistant_edit_profile), onClick = { requestExit(CardDestination.EditProfile) },
                modifier = Modifier.weight(1f).guideAnchor(GuideTarget.EditCard), enabled = !saving)
            SheetButton(stringResource(R.string.action_close), onClick = { requestExit(CardDestination.Close) },
                modifier = Modifier.weight(1f), enabled = !saving)
            SheetButton(
                text = stringResource(R.string.action_save),
                primary = true,
                modifier = Modifier.weight(1f),
                enabled = dirty && stored != null && !saving,
                onClick = { save(CardDestination.Close) },
            )
        }
    }
    pendingDestination?.let { destination ->
        JournalDialog(onDismissRequest = { pendingDestination = null }) {
            Text(stringResource(R.string.assistant_unsaved_prompt), style = MaterialTheme.typography.titleMedium)
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = { pendingDestination = null })
                JournalDialogAction(stringResource(R.string.services_discard_confirm), destructive = true, onClick = {
                    pendingDestination = null
                    leave(destination)
                })
                JournalDialogAction(stringResource(R.string.action_save), primary = true, onClick = {
                    pendingDestination = null
                    save(destination)
                })
            }
        }
    }
}

/**
 * 改助手的名字和头像。点「保存」才落盘；中途关掉什么都不变。
 */
@Composable
fun AssistantProfileSheet(
    onDismiss: () -> Unit,
    onOpenCharacterStudio: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val store = remember { (context.applicationContext as App).container.settingsStore }
    val kitStore = remember(context) { CharacterKitStore.get(context) }
    val kitState by kitStore.state.collectAsStateWithLifecycle()
    val openStudio = onOpenCharacterStudio ?: LocalOpenCharacterStudio.current
    val defaultName = stringResource(R.string.assistant_default_name)
    val bundled = rememberBundledAssistantAvatar()
    val stored by store.flow.collectAsStateWithLifecycle(initialValue = null)

    // 名字框里放用户自己起的名字；没起过就留空、灰字提示默认名
    var name by remember(stored == null) { mutableStateOf(stored?.assistantName.orEmpty()) }
    var nameFocused by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Bitmap?>(null) }
    var resetToDefault by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val failedText = stringResource(R.string.assistant_avatar_failed)

    var decoding by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            decoding = true
            scope.launch {
                val bitmap = decodeAvatar(context, uri)
                if (bitmap != null) {
                    picked = bitmap
                    resetToDefault = false
                } else {
                    Toast.makeText(context, failedText, Toast.LENGTH_SHORT).show()
                }
                decoding = false
            }
        }
    }

    val dayVersion = maxOf(stored?.assistantAvatarVersion ?: 0L, kitState.slotVersion(CharacterAssetSlot.AVATAR_DAY))
    val dayAvatar by produceState<ImageBitmap?>(null, dayVersion) {
        value = if (dayVersion > 0L) kitStore.loadSlotBitmap(CharacterAssetSlot.AVATAR_DAY, AvatarPx) else null
    }
    val preview = picked?.asImageBitmap() ?: if (resetToDefault) bundled else dayAvatar ?: bundled
    val hasCustom = picked != null || (!resetToDefault && dayVersion > 0L)

    fun saveProfile() {
        if (saving || decoding || stored == null) return
        saving = true
        scope.launch {
            try {
                val bitmap = picked
                when {
                    bitmap != null -> {
                        if (!kitStore.saveSlotBitmap(CharacterAssetSlot.AVATAR_DAY, bitmap)) throw IOException("Avatar write failed")
                    }
                    resetToDefault -> {
                        if (!kitStore.clearSlot(CharacterAssetSlot.AVATAR_DAY)) throw IOException("Avatar reset failed")
                    }
                }
                store.setAssistantName(name)
                onDismiss()
            } catch (_: IOException) {
                Toast.makeText(context, R.string.assistant_profile_save_failed, Toast.LENGTH_SHORT).show()
            } finally {
                saving = false
            }
        }
    }

    CrayonSheet(onDismiss = onDismiss, dismissEnabled = !saving) {
        PageGuide(TourChapter.IDENTITY, ready = stored != null && !saving && !decoding)
        Text(
            text = stringResource(R.string.assistant_profile),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AssistantAvatar(
                avatar = preview,
                modifier = Modifier.guideAnchor(GuideTarget.ProfilePhoto),
                size = 76.dp,
                contentDescription = stringResource(R.string.assistant_avatar_change),
                onClick = if (saving || decoding) null else ({
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }),
            )
            Spacer(Modifier.size(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                SheetButton(
                    text = stringResource(R.string.assistant_avatar_change),
                    enabled = !saving && !decoding,
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasCustom) {
                    SheetButton(
                        text = stringResource(R.string.assistant_avatar_reset),
                        enabled = !saving && !decoding,
                        onClick = {
                            picked = null
                            resetToDefault = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.assistant_name),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.placeholder,
            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, color = if (nameFocused) colors.softLine else colors.outline, width = 1.2.dp)
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            BasicTextField(
                value = name,
                enabled = stored != null && !saving,
                onValueChange = { name = it.take(24) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { saveProfile() }),
                modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.ProfileName)
                    .onFocusChanged { nameFocused = it.isFocused },
                decorationBox = { inner ->
                    Box {
                        if (name.isEmpty()) {
                            Text(
                                text = stringResource(R.string.assistant_name_hint, defaultName),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.placeholder,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        if (kitState.overrideVersion > 0L) {
            Text(
                stringResource(R.string.character_switch_edit_day),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (openStudio != null) {
            Spacer(Modifier.height(10.dp))
            DashedDivider()
            CharacterStudioNavRow(
                enabled = !saving && !decoding,
                onClick = {
                    onDismiss()
                    openStudio()
                },
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetButton(stringResource(R.string.action_cancel), onClick = { if (!saving) onDismiss() },
                modifier = Modifier.weight(1f), enabled = !saving)
            SheetButton(
                text = stringResource(R.string.action_save),
                primary = true,
                modifier = Modifier.weight(1f).guideAnchor(GuideTarget.ProfileSave),
                enabled = stored != null && !saving && !decoding,
                onClick = { saveProfile() },
            )
        }
    }
}

@Composable
private fun ImmersiveRoleplayPreference(
    locked: Boolean,
    targetKey: Any,
    switching: Boolean,
    onEnable: (Any) -> Unit,
) {
    val colors = LocalChatColors.current
    val canEnable = !locked && !switching
    var pendingTarget by remember(targetKey, canEnable) { mutableStateOf<Any?>(null) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = locked, enabled = canEnable, role = Role.Switch) { checked ->
                if (checked && canEnable) pendingTarget = targetKey
            }
            .padding(horizontal = 3.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = stringResource(R.string.assistant_immersive_roleplay),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    if (locked) R.string.assistant_immersive_roleplay_locked
                    else R.string.assistant_immersive_roleplay_hint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
            )
        }
        AppSwitch(checked = locked, enabled = canEnable, onCheckedChange = null)
    }
    pendingTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.assistant_immersive_roleplay_confirm_title),
            message = stringResource(R.string.assistant_immersive_roleplay_confirm_message),
            confirmText = stringResource(R.string.assistant_immersive_roleplay_confirm_action),
            icon = AppIcons.Lock,
            onDismiss = { pendingTarget = null },
            onConfirm = {
                if (pendingTarget == target) {
                    pendingTarget = null
                    onEnable(target)
                }
            },
        )
    }
}

@Composable
private fun CharacterStudioNavRow(enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = AppIcons.Palette,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.fu_studio_section),
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}
