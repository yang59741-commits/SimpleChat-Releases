package com.simplechat.app.ui.common

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 相册打开时 Activity 可能被系统回收，仅保存目标标识，避免丢失选图结果。
internal sealed class StudioUploadTarget(val key: String) {
    data object Reference : StudioUploadTarget("reference")
    data class Slot(val slot: CharacterAssetSlot) : StudioUploadTarget("slot:" + slot.id)
    data class Sticker(val preset: CharacterStickerPreset) : StudioUploadTarget("sticker:" + preset.id)

    companion object {
        fun restore(key: String): StudioUploadTarget? = when (key.substringBefore(':')) {
            "reference" -> Reference
            "slot" -> CharacterAssetSlot.entries.firstOrNull { it.id == key.substringAfter(':') }?.let { Slot(it) }
            "sticker" -> CharacterKitPrompts.StickerPresets.firstOrNull { it.id == key.substringAfter(':') }?.let { Sticker(it) }
            else -> null
        }
    }
}

@Composable
internal fun rememberStudioPicker(
    kitStore: CharacterKitStore,
    scope: CoroutineScope,
    english: Boolean,
    canPick: () -> Boolean,
    onSaving: (Boolean) -> Unit,
): (StudioUploadTarget) -> Unit {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = (context.applicationContext as App).container
    var pendingUploadKey by rememberSaveable { mutableStateOf<String?>(null) }

    suspend fun handlePickedImage(target: StudioUploadTarget, uri: Uri) {
        when (target) {
            StudioUploadTarget.Reference -> {
                val ok = kitStore.saveReference(uri)
                Toast.makeText(context, resources.getString(if (ok) R.string.fu_studio_ref_saved else R.string.fu_studio_ref_failed), Toast.LENGTH_SHORT).show()
            }
            is StudioUploadTarget.Slot -> {
                val ok = kitStore.saveSlotFromUri(target.slot, uri)
                val label = resources.getString(target.slot.labelRes)
                val msg = if (ok) resources.getString(R.string.fu_studio_slot_applied, label) else resources.getString(R.string.fu_studio_ref_failed)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
            is StudioUploadTarget.Sticker -> {
                val bitmap = kitStore.decodeUriBitmap(uri, maxEdge = 1024)
                if (bitmap == null) {
                    Toast.makeText(context, resources.getString(R.string.fu_studio_ref_failed), Toast.LENGTH_SHORT).show()
                } else {
                    val label = target.preset.localizedLabel(english)
                    container.customStickerStore.addBitmapSticker(bitmap, label, target.preset.sceneHint)
                        .onSuccess { Toast.makeText(context, resources.getString(R.string.fu_studio_sticker_added, label), Toast.LENGTH_SHORT).show() }
                        .onFailure { err -> Toast.makeText(context, resources.getString(R.string.fu_studio_draw_failed, label, err.userMessage()), Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = pendingUploadKey?.let { StudioUploadTarget.restore(it) }
        pendingUploadKey = null
        if (uri != null && target != null) {
            onSaving(true)
            scope.launch {
                try { handlePickedImage(target, uri) } finally { onSaving(false) }
            }
        }
    }

    fun launchPicker(target: StudioUploadTarget) {
        if (pendingUploadKey != null || !canPick()) return
        pendingUploadKey = target.key
        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    return ::launchPicker
}
