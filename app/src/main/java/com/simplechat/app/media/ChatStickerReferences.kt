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
    val closest = nativeStickers.firstOrNull {
        request.contains(it.label) || request.contains(it.englishLabel, ignoreCase = true)
    }?.id ?: moodAliases.entries.firstOrNull { it.value.containsMatchIn(request) }?.key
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

    suspend fun appendTo(
        references: MutableList<Attachment>,
        slots: Collection<ChatImageReferenceSlot>,
        selectedCards: List<VaultCard>,
        ranges: Map<String, IntRange>,
        singlePng: Boolean,
    ): String {
        val max = if (singlePng) 1 else MediaApi.MAX_REFERENCES
        val selectedSubject = references.isNotEmpty() || selectedCards.any { it.kind == VaultCardKind.CHARACTER }
        val appearance = if (selectedSubject) null else loadCharacter?.invoke()
        if (singlePng && appearance != null) references += appearance
        val style = mutableListOf<Int>()
        for (id in nativeExamples(request)) {
            if (references.size >= max) break
            references += loadSticker(id, singlePng)
            style += references.size
        }

        // 奖励画风卡可能是场景插画，不能当成角色定妆照自动拼入。
        val faces = selectedCards.filter { it.fromReward }.flatMap { ranges.getValue(it.id) }.toMutableList()
        if (appearance != null) {
            if (!singlePng) references += appearance
            faces += references.size
        } else if (!selectedSubject && references.size < max) {
            val portrait = slots.filterIsInstance<ChatImageReferenceSlot.VaultCardSlot>()
                .firstOrNull { it.card.fromReward && it.card.kind == VaultCardKind.CHARACTER && it.card.imageFiles.isNotEmpty() }
                ?.loader?.invoke()?.firstOrNull { it.isImage }
            if (portrait != null) {
                references += portrait
                faces += references.size
            }
        }

        fun numbers(indices: List<Int>) = indices.joinToString("、") { "图$it" }
        return buildString {
            if (style.isNotEmpty()) {
                append("${numbers(style)}是原生聊天表情。请为同一套贴纸续画一枚，严格匹配轮廓、头身比、配色、线条和纸张颗粒。")
            }
            if (appearance != null) {
                append("角色以图${references.size}为准，保持该角色的物种与标志性特征，不要照搬原生表情中的角色。")
            } else if (!selectedSubject) {
                append("默认画阿烈：灰褐色狼耳，奶白短眉、口鼻和胸腹，保留眉间和脸颊的疤痕。")
            }
            append("沿用原图的大圆脸、短粗手臂和厚爪，肩腹自然，身体只到腰部。深褐蜡笔勾线、轻柔平涂、脸颊短排线和奶白贴纸描边。")
            if (faces.isNotEmpty()) {
                append("${numbers(faces)}只辅助核对五官和毛色分区，忽略其画风、身材比例、场景和服装。")
            }
            append("指定其他角色或改图时保留指定主体，原生表情只提供画风和比例。")
            append("除非用户另有要求，单个角色居中、耳朵和双爪完整留边，最多两只手，少量情绪符号，无场景、无文字、不拼格。")
            append("重新设计动作，以下是这枚表情的具体要求：\n")
        }
    }
}
