package com.simplechat.app.media

import com.simplechat.app.R
import kotlinx.serialization.Serializable

/** Separate credentials stay bound to this destination even while the general service is selected. */
@Serializable
data class DrawingService(
    val enabled: Boolean = false,
    val baseUrl: String = ArkImageBaseUrl,
    val apiKey: String = "",
    val apiKey2: String = "",
    val preferred: Int = 0,
    val model: String = Seedream55Model,
) {
    override fun toString() = "DrawingService(enabled=$enabled, model=$model)"
}

internal enum class DrawingUse { GENERAL, STICKER, REWARD }

/** A proposal must never hold a key or silently send its references to a different provider. */
data class DrawingTarget(val baseUrl: String, val model: String)

internal val MediaConfig.drawingTarget get() = DrawingTarget(serviceBase(imageBaseUrl, "image"), imageModel)

internal fun MediaConfig.confirmStickerDrawing(target: DrawingTarget): MediaConfig = forStickerDrawing().also {
    mediaRequire(it.drawingTarget == target, R.string.chat_sticker_service_changed)
}

internal fun MediaConfig.forStickerDrawing(): MediaConfig = using(stickerDrawing)

internal fun MediaConfig.forRewardDrawing(): MediaConfig = using(rewardDrawing)

private fun MediaConfig.using(service: DrawingService): MediaConfig =
    if (!service.enabled) this else copy(
        imageBaseUrl = service.baseUrl,
        imageApiKey = service.apiKey,
        imageApiKey2 = service.apiKey2,
        imageActiveKeySlot = service.preferred,
        imageModel = service.model,
    )

internal fun MediaConfig.drawingService(use: DrawingUse): DrawingService = when (use) {
    DrawingUse.GENERAL -> DrawingService(true, imageBaseUrl, imageApiKey, imageApiKey2, imageActiveKeySlot, imageModel)
    DrawingUse.STICKER -> stickerDrawing
    DrawingUse.REWARD -> rewardDrawing
}

internal fun MediaConfig.withDrawingService(use: DrawingUse, service: DrawingService): MediaConfig = when (use) {
    DrawingUse.GENERAL -> using(service)
    DrawingUse.STICKER -> copy(stickerDrawing = service)
    DrawingUse.REWARD -> copy(rewardDrawing = service)
}

internal fun DrawingService.changeSite(address: String): DrawingService {
    val url = serviceBase(address, "image")
    return if (url == serviceBase(baseUrl, "image")) copy(baseUrl = url)
    else DrawingService(enabled = enabled, baseUrl = url, model = if (url == ArkImageBaseUrl) Seedream55Model else "")
}
