package com.simplechat.app.media

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import java.math.BigDecimal
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class MediaService(val route: String) {
    IMAGE("image"), VISION("vision"), EMBEDDING("embedding"), TTS("tts"),
}

internal data class ServiceModel(
    val id: String,
    val name: String = "",
    val services: Set<MediaService>? = null,
    val rate: ServiceRate? = null,
)

internal data class ServiceRate(val amount: BigDecimal, val currency: String, val unit: String)

internal data class ModelChoice(
    val model: ServiceModel,
    val matches: Boolean,
    @StringRes val reason: Int? = null,
    val price: String? = null,
)

private fun JsonElement?.label(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }
    ?.content?.trim()?.takeIf { value ->
        value.length in 1..256 && value.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
    }

internal fun parseServiceModels(entries: JsonArray): List<ServiceModel> = entries.mapNotNull { entry ->
    if (entry !is JsonObject) return@mapNotNull entry.label()?.let { ServiceModel(it) }
    val id = (entry["id"] ?: entry["model"] ?: entry["model_id"] ?: entry["model_name"] ?: entry["modelId"]).label()
        ?: return@mapNotNull null
    val name = (entry["name"] ?: entry["display_name"] ?: entry["displayName"] ?: entry["alias"]).label().orEmpty()
    ServiceModel(id, name, entry.declaredServices(), entry.readRate())
}.distinctBy { it.id }

private fun JsonElement?.modalities(): List<String> = when (this) {
    is JsonArray -> mapNotNull { it.label()?.lowercase() }
    else -> label()?.lowercase()?.split('+').orEmpty()
}

// An explicitly text-only catalog entry must not become a vision model just because of its alias.
private fun JsonObject.declaredServices(): Set<MediaService>? {
    val type = listOf("sub_type", "task", "model_type", "type")
        .firstNotNullOfOrNull { get(it).label() }?.lowercase()?.replace('_', '-')
    when (type) {
        "rerank", "reranker", "asr", "speech-to-text", "transcription", "video" -> return emptySet()
        "embedding", "embeddings", "text-embedding" -> return setOf(MediaService.EMBEDDING)
        "image-generation", "text-to-image", "image-to-image" -> return setOf(MediaService.IMAGE)
        "vision", "image-to-text" -> return setOf(MediaService.VISION)
        "tts", "text-to-speech", "speech-synthesis" -> return setOf(MediaService.TTS)
    }
    val arch = get("architecture") as? JsonObject
    val mode = (arch?.get("modality") ?: get("modality")).label()?.lowercase()?.replace(" ", "")?.split("->")
        ?.takeIf { it.size == 2 }
    val inputs = mode?.first()?.split('+') ?: (arch?.get("input_modalities") ?: get("input_modalities")).modalities()
    val outputs = mode?.last()?.split('+') ?: (arch?.get("output_modalities") ?: get("output_modalities")).modalities()
    // A text input alone doesn't identify the output. Keep ID-based matching for partial entries.
    if (outputs.isEmpty() && "image" !in inputs) return if (type == "image") setOf(MediaService.IMAGE) else null
    return buildSet {
        if ("image" in outputs) add(MediaService.IMAGE)
        if ("image" in inputs && ("text" in outputs || outputs.isEmpty())) add(MediaService.VISION)
        if ("embedding" in outputs || "embeddings" in outputs) add(MediaService.EMBEDDING)
        if (outputs == listOf("audio") && "text" in inputs) add(MediaService.TTS)
    }
}

// Per-token input/output fields without a shared unit price cannot be compared as a single charge.
private fun JsonObject.readRate(): ServiceRate? {
    val pricing = get("pricing") as? JsonObject ?: this
    val currency = pricing["currency"].label()?.uppercase()?.takeIf { it.matches(Regex("[A-Z]{3}")) } ?: return null
    val unit = (pricing["unit"] ?: pricing["billing_unit"]).label()?.takeIf { it.length <= 40 } ?: return null
    val raw = (pricing["price"] ?: pricing["amount"] ?: pricing["unit_price"]) as? JsonPrimitive ?: return null
    val amount = raw.content.takeIf { it.length <= 32 }?.toBigDecimalOrNull()
        ?.takeIf { it.signum() >= 0 && it.scale() in -12..24 } ?: return null
    return ServiceRate(amount, currency, unit)
}

private fun marker(pattern: String) = Regex("""(?:^|[^a-z0-9])(?:$pattern)(?:$|[^a-z0-9])""")
private val unrelated = marker("rerank(?:er|ing)?|asr|whisper|stt|transcribe|speech-to-text|重排|语音识别")
private val embedding = marker("embeddings?|embed|bge|gte|e5|m3e|向量|嵌入")
private val speech = marker("""tts|ttsd|text-to-speech|cosyvoice\d*|fish-speech|speech-\d+|语音合成""")
private val image = marker(
    """seedream|seededit|(?:chat)?gpt-image|dall-?e|imagen\d*|flux|stable-diffusion|sdxl|nano-banana|cogview|""" +
        """qwen-image|hunyuan-?image|z-image|kolors|moss-image|glm-image|wanx[\d.]*|t2i|text-to-image|image-generation|生图|文生图|图像生成""",
)
private val vision = marker(
    """vision|vl|vlm|internvl[\d.]*|glm-\d+(?:\.\d+)?v|qwen3\.[567]-(?:flash|plus)|doubao-seed-1-[68]|视觉|识图""",
)
private val compact = marker("""flash|lite|mini|nano(?!-banana)|small|turbo|schnell|haiku|0\.[56]b|轻量|极速""")

private val ServiceModel.labelText: String get() = "${id.substringAfterLast('/')} $name".lowercase()

private fun ServiceModel.matches(service: MediaService): Boolean {
    val text = labelText
    if (unrelated.containsMatchIn(text)) return false
    services?.let { return service in it }
    val inferred = when {
        embedding.containsMatchIn(text) -> MediaService.EMBEDDING
        speech.containsMatchIn(text) -> MediaService.TTS
        image.containsMatchIn(text) || ("gemini" in text && "-image" in text) -> MediaService.IMAGE
        vision.containsMatchIn(text) -> MediaService.VISION
        service == MediaService.VISION -> return ModelCatalog.find(ProviderKind.CUSTOM, id).supportsVision ||
            (name.isNotBlank() && ModelCatalog.find(ProviderKind.CUSTOM, name).supportsVision)
        else -> null
    }
    return inferred == service
}

internal fun rankServiceModels(service: MediaService, models: List<ServiceModel>, baseUrl: String = ""): List<ModelChoice> {
    val (candidates, other) = models.partition { it.matches(service) }
    // 只有官方方舟可以复用画室的 2K 文生图估价。中转的同名模型不能套用官方价格。
    val estimate = service == MediaService.IMAGE && serviceBase(baseUrl, service.route) == ArkImageBaseUrl && candidates.none { it.rate != null }
    val matched = if (!estimate) candidates else candidates.map { model ->
        val fen = ImageOptions.estimatedCostFen(referenceCount = 0, model = model.id)
        if (fen < 0) model else model.copy(rate = ServiceRate(BigDecimal.valueOf(fen.toLong(), 2), "CNY", "2K"))
    }
    val rates = matched.mapNotNull { it.rate }
    val comparable = rates.size >= 2 && rates.all { it.currency == rates.first().currency && it.unit == rates.first().unit }
    val lowest = if (comparable) rates.minOf { it.amount }.takeIf { low -> rates.any { it.amount > low } } else null
    val lightweight = matched.filter { compact.containsMatchIn(it.labelText) }.mapTo(hashSetOf()) { it.id }
    val sorted = matched.sortedWith(
        compareBy<ServiceModel> { comparable && it.rate == null }
            .thenBy { if (comparable) it.rate?.amount else null }
            .thenByDescending { it.id in lightweight },
    )
    return sorted.mapIndexed { index, model ->
        val rate = model.rate.takeIf { comparable }
        val reason = when {
            index >= 3 -> null
            lowest != null -> if (rate?.amount?.compareTo(lowest) != 0) null
                else if (estimate) R.string.service_model_reason_estimate else R.string.service_model_reason_rate
            model.id in lightweight -> R.string.service_model_reason_light
            else -> null
        }
        val price = rate?.let { (if (estimate) "≈ " else "") + "${it.amount.toPlainString()} ${it.currency} / ${it.unit}" }
        ModelChoice(model, true, reason, price)
    } + other.map { ModelChoice(it, false) }
}
