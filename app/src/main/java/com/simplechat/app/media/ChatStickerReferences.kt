package com.simplechat.app.media

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.AlieStickers
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val nativeStickers = AlieStickers.builtIn
// 先匹配完整的长名称，例如“圣诞抱抱”优先于“抱抱”。
private val nativeLabels = nativeStickers.flatMap {
    listOf(it.label to it.id, it.englishLabel to it.id)
}.sortedByDescending { it.first.length }

private val moodAliases = mapOf(
    "alie_sad" to Regex("""难过|伤心|哭|泪|sad|cry""", RegexOption.IGNORE_CASE),
    "alie_angry" to Regex("""生气|气鼓鼓|愤怒|angry""", RegexOption.IGNORE_CASE),
    "alie_shy" to Regex("""脸红|害臊|害羞|blush""", RegexOption.IGNORE_CASE),
    "alie_sleepy" to Regex("""困|睡|打哈欠|sleep|yawn""", RegexOption.IGNORE_CASE),
    "alie_shock" to Regex("""惊讶|惊呆|吓一跳|surpris""", RegexOption.IGNORE_CASE),
    "alie_hug" to Regex("""拥抱|抱一抱|抱住"""),
    "alie_eat" to Regex("""吃饭|好饿|饿了|hungry""", RegexOption.IGNORE_CASE),
)

private fun nativeExamples(request: String): List<String> {
    val closest = nativeLabels.firstOrNull { request.contains(it.first, ignoreCase = true) }?.second
        ?: moodAliases.entries.firstOrNull { it.value.containsMatchIn(request) }?.key
    return listOfNotNull(closest, "alie_happy", "alie_thinking").distinct().take(2)
}

/** 只读随应用发布的普通表情。模型和聊天消息都不能指定资源名。 */
internal suspend fun loadChatStickerReference(assets: AssetManager, id: String, asPng: Boolean): Attachment =
    withContext(Dispatchers.IO) {
        require(nativeStickers.any { it.id == id })
        val raw = assets.open("stickers/alie/$id.webp").use { it.readBytes() }
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(raw, 0, raw.size))
        try {
            val data = if (asPng) ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            } else raw
            val format = if (asPng) "png" else "webp"
            Attachment(
                kind = Attachment.Kind.IMAGE, name = "$id.$format", mime = "image/$format",
                data = Base64.getEncoder().encodeToString(data), width = bitmap.width, height = bitmap.height,
            )
        } finally {
            bitmap.recycle()
        }
    }

/** 显式图片和编辑锚点先按原序编号，再补画风图。 */
internal class ChatStickerReferences(
    private val request: String,
    private val loadSticker: suspend (String, Boolean) -> Attachment,
    private val loadCharacter: (suspend () -> Attachment?)? = null,
) {
    // 仅已知支持多参考图透明输出的模型默认抠图。单图模型有原图格式限制。
    val prefersTransparent = !Regex(
        """不透明|不要透明|[白黑纯]底|(?:带|保留|纯色|白色|黑色)背景|\b(?:opaque|solid background)\b""",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(request)

    suspend fun prepare(
        references: List<Attachment>,
        slots: Collection<ChatImageReferenceSlot>,
        selectedCards: List<VaultCard>,
        ranges: Map<String, IntRange>,
        singlePng: Boolean,
    ): StickerSources {
        val max = if (singlePng) 1 else MediaApi.MAX_REFERENCES
        val selectedSubject = references.isNotEmpty() || selectedCards.any { it.kind == VaultCardKind.CHARACTER }
        val appearance = if (selectedSubject) null else loadCharacter?.invoke()
        val native = nativeExamples(request)
            .take((max - references.size - if (appearance != null) 1 else 0).coerceAtLeast(0))
            .map { loadSticker(it, singlePng) }
        val portrait = if (appearance == null && !selectedSubject && references.size + native.size < max) {
            slots.filterIsInstance<ChatImageReferenceSlot.VaultCardSlot>()
                .firstOrNull { it.card.fromReward && it.card.kind == VaultCardKind.CHARACTER && it.card.imageFiles.isNotEmpty() }
                ?.loader?.invoke()?.firstOrNull { it.isImage }
        } else null
        return StickerSources(
            references.toList(), native, appearance, portrait, selectedSubject,
            selectedCards.filter { it.fromReward }.flatMap { ranges.getValue(it.id) }, singlePng,
        )
    }
}
