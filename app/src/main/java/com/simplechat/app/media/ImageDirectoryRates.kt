package com.simplechat.app.media

/** 仅保留最近一次主动拉取的按张报价。换站、换账号或应用重启后不能套用旧报价。 */
internal class ImageDirectoryRates {
    private class Snapshot(val base: String, val key: String, val rates: Map<String, ServiceRate>)

    @Volatile private var latest: Snapshot? = null

    fun update(base: String, key: String, models: List<ServiceModel>) {
        val rates = models.mapNotNull { model ->
            val rate = model.rate ?: return@mapNotNull null
            if (rate.unit.trim().lowercase() !in perImage) return@mapNotNull null
            model.id to rate
        }.toMap()
        latest = if (rates.isEmpty()) null else Snapshot(base, key, rates)
    }

    fun rateFor(config: MediaConfig): ServiceRate? {
        val snapshot = latest ?: return null
        if (snapshot.base != serviceBase(config.imageBaseUrl, "image") || snapshot.key != config.effectiveImageApiKey) return null
        return snapshot.rates[config.imageModel.trim()]
    }

    private companion object {
        val perImage = setOf("image", "images", "per image", "per_image", "张", "每张", "张图")
    }
}

internal fun MediaApi.imageUnitRate(config: MediaConfig): ServiceRate? = imageRates.rateFor(config)
