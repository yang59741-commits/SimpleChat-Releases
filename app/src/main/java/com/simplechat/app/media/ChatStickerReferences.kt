package com.simplechat.app.media

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.simplechat.app.data.Attachment
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

private const val stickerColor = """(?:深|浅|淡|纯|天|湖|米|粉|藏)?[白黑灰棕红橙黄绿青蓝紫粉金银咖]色?"""
private const val englishColor = """(?:light |dark )?(?:white|black|gray|grey|brown|red|orange|yellow|green|blue|purple|pink|gold|silver)"""
private val keepStickerBackground = Regex(
    """((?:不要|不用|无需|去掉|移除|别|不)(?:再|用|加|做成|画成)?|\b(?:no|without|remove|don't keep|do not keep) (?:a |the )?)?""" +
        """(?:不透明|(?:不要|不用|别|无需|禁止)(?:自动)?(?:透明|抠图|去背|去掉背景|移除背景)|""" +
        """(?:带|保留(?:原图|原有|原)?的?|纯色|$stickerColor)(?:背景|底色|底)|纯底|""" +
        """(?:背景|底色)(?:用|是|为|改成|换成|设为|[：:])\s*$stickerColor|""" +
        """\b(?:opaque|(?:solid|$englishColor) background|keep (?:the )?(?:original )?background|(?:don't|do not) remove (?:the )?background)\b)""",
    RegexOption.IGNORE_CASE,
)

// 连同否定词一起匹配，不能把「不要深蓝底」里的「蓝底」重新当作要求。
internal fun stickerBackground(request: String): String? =
    keepStickerBackground.findAll(request).lastOrNull { it.groups[1] == null }?.value

internal fun prefersTransparentSticker(request: String) = stickerBackground(request) == null

/** 兼容站点的定价 ID 可能为空，参考图容量须看实际的模型名。 */
internal fun stickerReferenceLimit(model: String): Int {
    val name = model.substringAfterLast('/').lowercase().replace('_', '-')
    return when {
        name.startsWith("qwen-image-3.0") -> 3
        name.startsWith("nano-banana-3") -> 8
        name.startsWith("wan2.7-image") -> 9
        name == "dall-e-2" || name == "dalle-2" -> 1
        name in setOf("dall-e-3", "dalle-3", "qwen-image", "qwen-image-plus", "qwen-image-max") -> 0
        else -> MediaApi.MAX_REFERENCES
    }
}

/** 显式图片和编辑锚点先按原序编号，再补画风、动作和角色。 */
internal class ChatStickerReferences(
    private val request: String,
    private val loadSticker: suspend (String, Boolean) -> Attachment,
    private val loadCharacter: (suspend () -> Attachment?)? = null,
    imageModel: String = "",
) {
    private val background = stickerBackground(request)
    val prefersTransparent = background == null
    val limit = stickerReferenceLimit(imageModel)
    val supportsAlpha = imageModel.startsWith("gpt-image-1") ||
        (imageModel.startsWith("doubao-seedream") && MediaApi.supportsTransparentOutput(imageModel))

    suspend fun prepare(
        references: List<Attachment>,
        slots: Collection<ChatImageReferenceSlot>,
        selectedCards: List<VaultCard>,
        ranges: Map<String, IntRange>,
        singlePng: Boolean,
        action: String = "",
        extraPortrait: Attachment? = null,
    ): StickerSources {
        val max = if (singlePng) 1 else limit
        // 给微调保留最后一格。已指定的原图和编辑锚点不受此预留影响。
        val room = (max - references.size - if (max > 1) 1 else 0).coerceAtLeast(0)
        val selectedSubject = references.isNotEmpty() || selectedCards.any { it.kind == VaultCardKind.CHARACTER }
        val appearance = if (selectedSubject || room == 0) null else loadCharacter?.invoke()
        val portraits = when {
            extraPortrait != null && room >= 5 -> listOf(extraPortrait)
            selectedSubject || appearance != null || room < 2 -> emptyList()
            else -> slots.filterIsInstance<ChatImageReferenceSlot.VaultCardSlot>()
                .firstOrNull { it.card.fromReward && it.card.kind == VaultCardKind.CHARACTER && it.card.imageFiles.isNotEmpty() }
                ?.loader?.invoke().orEmpty().filter { it.isImage }.distinctBy { it.path ?: it.data }
                .take(if (room >= 6) 2 else 1)
        }
        val examples = stickerExampleIds("$request $action", room - portraits.size - if (appearance == null) 0 else 1)
        val (style, mood) = examples.partition { it in stickerStyleIds }
        return StickerSources(
            explicit = references.toList(), native = (style + mood).map { loadSticker(it, singlePng) },
            styleCount = style.size, appearance = appearance, rewardPortraits = portraits,
            selectedSubject = selectedSubject, selectedStyle = selectedCards.any { !it.fromReward && it.kind == VaultCardKind.STYLE },
            selectedFaces = selectedCards.filter { it.fromReward }.flatMap { ranges.getValue(it.id) },
            originals = (1..references.size).filterNot { index -> ranges.values.any { index in it } },
            singlePng = singlePng, limit = max, background = background,
        )
    }
}
