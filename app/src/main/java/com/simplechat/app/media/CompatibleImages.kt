package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

internal enum class ImageProtocol { SEEDREAM, SILICONFLOW, QWEN, OPENAI }

internal val MediaConfig.imageProtocol: ImageProtocol
    get() {
        val host = imageBaseUrl.toHttpUrlOrNull()?.host
        val model = imageModel.lowercase()
        return when {
            host == "api.siliconflow.cn" -> ImageProtocol.SILICONFLOW
            host == "ark.cn-beijing.volces.com" || "seedream" in model || model.startsWith("ep-") -> ImageProtocol.SEEDREAM
            host == "dashscope.aliyuncs.com" || host?.endsWith(".maas.aliyuncs.com") == true ||
                "qwen-image" in model -> ImageProtocol.QWEN
            else -> ImageProtocol.OPENAI
        }
    }

private fun ImageOptions.compatibleSize(): String = when {
    placeholderAspectRatio < 0.95f -> "1024x1536"
    placeholderAspectRatio > 1.05f -> "1536x1024"
    else -> "1024x1024"
}

private fun ImageOptions.siliconFlowSize(model: String): String {
    val qwen = model.contains("qwen-image", ignoreCase = true)
    return when {
        placeholderAspectRatio < 0.65f -> if (qwen) "928x1664" else "720x1280"
        placeholderAspectRatio < 0.95f -> if (qwen) "1140x1472" else "960x1280"
        placeholderAspectRatio > 1.55f -> if (qwen) "1664x928" else "1280x720"
        placeholderAspectRatio > 1.05f -> if (qwen) "1472x1140" else "1280x960"
        else -> if (qwen) "1328x1328" else "1024x1024"
    }
}

internal fun imageGenerationBody(
    protocol: ImageProtocol,
    model: String,
    prompt: String,
    uris: List<String>,
    options: ImageOptions,
): JsonObject = buildJsonObject {
    put("model", model)
    put("prompt", prompt)
    when (protocol) {
        ImageProtocol.SILICONFLOW -> {
            mediaRequire(!options.transparent, R.string.media_err_transparent_model)
            if (!model.contains("Qwen-Image-Edit", ignoreCase = true)) put("image_size", options.siliconFlowSize(model))
            if (uris.isNotEmpty()) putJsonArray("images") {
                uris.forEach { uri -> addJsonObject { put("url", uri) } }
            }
        }
        ImageProtocol.QWEN -> {
            mediaRequire(!options.transparent, R.string.media_err_transparent_model)
            put("size", if (options.effectiveSize == "2K") "auto" else options.effectiveSize)
            if (uris.isNotEmpty()) putJsonArray("image") { uris.forEach { add(it) } }
        }
        ImageProtocol.OPENAI -> {
            // 有参考图时由 compatibleImageEdit 发送文件，不能退化成不带参考图的付费文生图。
            require(uris.isEmpty())
            put("size", options.compatibleSize())
            if (options.transparent) put("background", "transparent")
        }
        ImageProtocol.SEEDREAM -> {
            put("size", options.effectiveSize)
            put("response_format", "url")
            put("output_format", "png")
            put("watermark", options.watermark)
            if (options.transparent) put("background", "transparent")
            when (uris.size) {
                0 -> Unit
                1 -> put("image", uris.single())
                else -> putJsonArray("image") { uris.forEach { add(it) } }
            }
        }
    }
}

internal fun compatibleImageEdit(
    model: String,
    prompt: String,
    references: List<Attachment>,
    options: ImageOptions,
): MultipartBody {
    mediaRequire(references.size in 1..MediaApi.MAX_REFERENCES, R.string.media_err_too_many_references)
    val form = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("model", model)
        .addFormDataPart("prompt", prompt)
        .addFormDataPart("size", options.compatibleSize())
    if (options.transparent) form.addFormDataPart("background", "transparent")
    val field = if (references.size == 1) "image" else "image[]"
    var total = 0
    references.forEachIndexed { index, ref ->
        mediaRequire(ref.isImage && !ref.isStored && ref.data.isNotBlank(), R.string.media_err_image_unloaded)
        val ext = when (ref.mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> mediaError(R.string.media_err_image_format)
        }
        val bytes = MediaApi.decodeAudioOrImage(ref.data, MediaApi.MAX_IMAGE)
        total += bytes.size
        mediaRequire(total <= MediaApi.MAX_TOTAL_REFERENCE_BYTES, R.string.media_err_payload_too_big)
        form.addFormDataPart(field, "ref-$index.$ext", bytes.toRequestBody(ref.mime.toMediaType()))
    }
    return form.build()
}
