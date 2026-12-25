package com.simplechat.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.ServiceRate
import java.math.BigDecimal

internal val CharacterDrawOptions = ImageOptions(size = "2K", watermark = false)

/** Use the same targets for the estimate and the actual batch. Stickers get a fresh ID even on a redraw. */
internal class CharacterDrawBatch(category: CharacterAssetCategory, state: CharacterKitState) {
    val slots = when (category) {
        CharacterAssetCategory.AVATAR -> CharacterAssetSlot.AvatarSlots
        CharacterAssetCategory.SPLASH -> CharacterAssetSlot.SplashSlots
        CharacterAssetCategory.DRAWER -> CharacterAssetSlot.DrawerSlots
        CharacterAssetCategory.STICKER -> emptyList()
    }
    val stickers = if (category == CharacterAssetCategory.STICKER) CharacterKitPrompts.StickerPresets else emptyList()
    val count = slots.size + stickers.size
    val replacements = slots.count(state::hasSlot)
}

internal fun characterDrawRate(config: MediaConfig, directoryRate: ServiceRate?, referenceCount: Int): ServiceRate? {
    if (directoryRate != null) return directoryRate
    val fen = ImageOptions.estimatedCostFen(referenceCount, CharacterDrawOptions, ImageOptions.pricingModel(config))
    return if (fen < 0) null else ServiceRate(BigDecimal.valueOf(fen.toLong(), 2), "CNY", "image")
}

internal fun ServiceRate.characterDrawPrice(count: Int): String {
    val value = amount.multiply(BigDecimal.valueOf(count.toLong())).toPlainString()
    return if (currency == "CNY") "¥$value" else "$currency $value"
}

@Composable
internal fun characterDrawEstimate(rate: ServiceRate?, count: Int, replacements: Int): String {
    val price = when {
        rate == null -> stringResource(R.string.character_draw_unknown)
        count == 1 -> stringResource(R.string.character_draw_single_price, rate.characterDrawPrice(1))
        else -> stringResource(R.string.character_draw_batch_price, rate.characterDrawPrice(1), rate.characterDrawPrice(count))
    }
    return if (replacements == 0) price else price + "\n" + stringResource(R.string.character_draw_replace, replacements)
}
