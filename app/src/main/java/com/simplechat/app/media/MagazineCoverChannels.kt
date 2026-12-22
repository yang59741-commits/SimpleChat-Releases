package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.StoredSettings
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Snapshot only the credentials that this draw may use. */
internal data class MagazineCoverChannels(
    val monetwl: MonetwlCoverConfig?,
    val seedream: MediaConfig? = null,
) {
    override fun toString() = "MagazineCoverChannels(monetwl=${monetwl?.model}, seedream=${seedream?.imageModel})"
}

internal fun MediaConfig.magazineCoverChannels(stored: StoredSettings): MagazineCoverChannels? {
    val ark = if (seedreamCoverEnabled && seedreamCoverAvailable) {
        MediaConfig(
            imageApiKey = imageApiKey,
            imageApiKey2 = imageApiKey2,
            imageActiveKeySlot = imageActiveKeySlot,
            imageModel = Seedream55Model,
        )
    } else null
    val primary = monetwlCover
    val unavailable = when {
        primary == null -> null
        !primary.matches(stored) -> R.string.zine_magazine_route_missing
        !primary.isSupportedModel() -> R.string.zine_cover_model_unsupported
        else -> null
    }
    if (unavailable != null && ark == null) throw AppTextException(unavailable)
    if (primary == null && ark == null) return null
    return MagazineCoverChannels(primary.takeIf { unavailable == null }, ark)
}

internal suspend fun MediaApi.generateMagazineCover(
    channels: MagazineCoverChannels,
    prompt: String,
    artwork: ByteArray,
    mime: String,
    layout: ByteArray?,
    canFallback: suspend () -> Boolean,
    onGenerated: suspend (String, Int, Int) -> Unit,
): Attachment = withContext(Dispatchers.Default) {
    val layoutRef = layout?.takeIf { it.isNotEmpty() }
    val options = ImageOptions(size = "1664x2496", watermark = false)
    var model = channels.monetwl?.model
    var cost = -1

    suspend fun drawWithSeedream(ark: MediaConfig): Attachment {
        fun reference(name: String, bytes: ByteArray, type: String): Attachment =
            Attachment(Attachment.Kind.IMAGE, name, ApiImage.mediaTypeOf(bytes, type), Base64.getEncoder().encodeToString(bytes))

        val references = listOfNotNull(
            reference("cover", artwork, mime),
            layoutRef?.let { reference("layout", it, "image/jpeg") },
        )
        val image = generateImage(ark, prompt, references, options, oneShot = true)
        model = ark.imageModel
        cost = ImageOptions.estimatedCostFen(references.size, options, ImageOptions.pricingModel(ark), image)
        return image
    }

    val image = if (channels.monetwl != null) {
        generateMonetwlMagazineCover(channels.monetwl, prompt, artwork, mime, layoutRef) {
            currentCoroutineContext().ensureActive()
            channels.seedream?.takeIf { canFallback() }?.let { drawWithSeedream(it) }
        }
    } else {
        drawWithSeedream(checkNotNull(channels.seedream))
    }
    onGenerated(checkNotNull(model), if (layoutRef != null) 2 else 1, cost)
    image
}
