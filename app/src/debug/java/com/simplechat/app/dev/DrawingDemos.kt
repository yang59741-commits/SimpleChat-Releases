package com.simplechat.app.dev

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.media.*
import com.simplechat.app.ui.chat.*
import com.simplechat.app.ui.common.*
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.zine.JournalStickerText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import java.math.BigDecimal

@Composable
private fun sampleImage(): State<android.graphics.Bitmap?> {
    val assets = LocalContext.current.assets
    return produceState<android.graphics.Bitmap?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            assets.open("stickers/alie/alie_happy.webp").use { BitmapFactory.decodeStream(it) }
        }
    }
}

@Composable
internal fun CharacterDemo() {
    val bitmap by sampleImage()
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf(false) }
    var known by remember { mutableStateOf(true) }
    var uniform by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val completed = remember { mutableStateMapOf<CharacterAssetSlot, String>() }
    val applied = remember { mutableStateMapOf<CharacterAssetSlot, String>() }
    val total = remainingCharacterSlots.size + 1
    val remaining = remainingCharacterSlots.size - completed.size
    val samples = remember { remainingCharacterSlots.zip(AlieStickers.builtIn.filterNot { it.id == "alie_happy" }).toMap() }
    val rate = if (known) ServiceRate(BigDecimal("0.30"), "CNY", "image") else null
    DemoCard {
        DemoHint(wording("使用内置图片模拟生成。报价和替换结果仅供预览，退出本页即清空。",
            "Built-in artwork simulates generation. Example prices and changes last only on this page."))
        Actions {
            Action(wording("样例报价", "Sample price"), known, job == null) { known = !known }
            Action(wording("统一形象", "Shared portrait"), uniform, job == null) { uniform = !uniform }
        }
    }
    if (job == null) {
        CharacterTrialEntry(bitmap != null, characterDrawEstimate(rate, 1, 0)) {
            completed.clear()
            preview = true
        }
    } else {
        DemoCard {
            Text(wording("正在模拟绘制  ", "Simulating  ") + "${total - remaining} / $total")
            LinearProgressIndicator(progress = { (total - remaining).toFloat() / total }, modifier = Modifier.fillMaxWidth())
            Action(wording("中断并查看剩余费用", "Pause and review cost")) { job?.cancel() }
        }
    }
    if (applied.isNotEmpty()) DemoCard {
        Text(stringResource(R.string.character_trial_saved, applied.size))
        Actions {
            for (id in applied.values) StickerArt(AlieStickers.byId.getValue(id), Modifier.size(50.dp), 50.dp)
        }
    }
    fun use(wholeSet: Boolean) {
        preview = false
        job = scope.launch {
            try {
                applyCharacterTrial("alie_happy", wholeSet, completed, draw = { slot, _ ->
                    delay(380)
                    samples.getValue(slot).id
                }, save = { slot, id -> applied[slot] = id })
                uniform = false
            } catch (cancel: CancellationException) {
                preview = true
                throw cancel
            } finally {
                job = null
            }
        }
    }
    if (preview) CharacterTrialDialog(
        image = requireNotNull(bitmap).asImageBitmap(), remaining = remaining, total = total,
        totalPrice = rate?.characterDrawPrice(total),
        estimate = if (rate == null) stringResource(R.string.character_draw_unknown)
            else stringResource(R.string.character_trial_extra, rate.characterDrawPrice(1), rate.characterDrawPrice(remaining)),
        replacements = applied.size, uniformActive = uniform, onDismiss = { preview = false; completed.clear() },
        onApply = { use(false) }, onApplyAll = { use(true) },
    )
}

@Composable
internal fun StickerDemo() {
    val app = LocalContext.current.applicationContext as App
    val templates by remember(app) { app.container.stickerTemplates.flow.catch { emit(StickerTemplates()) } }
        .collectAsState(initial = StickerTemplates())
    val custom by AlieStickers.customFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var seed by remember { mutableLongStateOf(1L) }
    var offer by remember { mutableStateOf<PendingImageProposal?>(null) }
    var drawn by remember { mutableStateOf<PendingImageProposal?>(null) }
    var preparing by remember { mutableStateOf(false) }
    val label = wording("挥手", "Wave")
    val action = wording("笑着挥手，和朋友打招呼", "Smile and wave to a friend")
    SettingsCard { StickerTemplateSettingsRow(templates, enabled = offer == null) }
    DemoCard {
        JournalStickerText(wording("傍晚的风很舒服。", "A breeze at dusk.") + "[[sticker:alie_happy]]", seed = seed)
        JournalStickerText(wording("读完了一本书，今天也有好好休息！", "I finished my book and had time to rest.") +
            "[[sticker:alie_cheer]][[sticker:alie_hug]]", seed = seed + 1)
        custom.lastOrNull()?.let { JournalStickerText(wording("自制表情", "Custom sticker") + it.token, seed = seed) }
        Actions {
            Action(wording("换个摆法", "Rearrange")) { seed++ }
            Action(wording("触发聊天提议", "Offer a sticker"), true, !preparing && offer == null) {
                preparing = true
                scope.launch {
                    try {
                        drawn = null
                        offer = prepareSuggestedSticker(label, action, Triple("demo", "question", "reply"),
                            Seedream55Model, { id, png -> loadChatStickerReference(app.assets, id, png) }, null, null)
                    } finally { preparing = false }
                }
            }
        }
    }
    DemoHint(wording("「画一张」仅展示待发送的提示词和参考图数量，图片留在本机。",
        "Draw one shows the prompt and reference count locally. No images are sent."))
    offer?.let { current ->
        StickerConfirmationBar(current, false,
            onAdjust = { offer = current.adjustSticker(it) },
            onConfirm = { drawn = it; offer = null },
            onDismiss = { offer = null },
        )
    }
    drawn?.let {
        DemoCard {
            Text(wording("参考图数量  ", "Reference count  ") + it.references.size, style = MaterialTheme.typography.titleSmall)
            Text(it.prompt, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun LibraryDemo() {
    val store = (LocalContext.current.applicationContext as App).container.customStickerStore
    val sample by sampleImage()
    val scope = rememberCoroutineScope()
    val records by store.flow.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    val label = wording("测试贴纸", "Sample")
    fun add() {
        val image = sample ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = store.addBitmapSticker(image, "$label ${records.size + 1}")
                failed = result.isFailure
                preview = result.getOrNull()?.id
            } finally { busy = false }
        }
    }
    DemoCard {
        DemoHint(wording("样图会加入测试版的自制表情库。在「自制」长按图片可以保存、移组或删除。",
            "Samples are saved to the test app. Long-press under Custom to save, move or delete."))
        Action(wording("添加一张样图", "Add a sample"), true, sample != null && !busy, ::add)
        if (failed) Text(stringResource(R.string.error_write_failed), color = MaterialTheme.colorScheme.error)
        StickerPicker(records.takeLast(8).map { it.id }, ::add, true, false) { preview = it.id }
    }
    preview?.let { id ->
        AlieStickers.byId[id]?.let { StickerPreview(it, onDismiss = { preview = null }) }
    }
}
