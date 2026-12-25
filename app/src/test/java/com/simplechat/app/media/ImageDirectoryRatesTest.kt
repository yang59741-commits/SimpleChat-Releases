package com.simplechat.app.media

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageDirectoryRatesTest {
    private val base = "https://relay.example/team/v1"
    private val config = MediaConfig(
        imageBaseUrl = "$base/images/generations", imageModel = "studio/img",
        imageApiKey = "account-1", imageApiKey2 = "account-2",
    )
    private val price = ServiceRate(BigDecimal("0.125"), "CNY", "image")

    @Test fun quotesBelongToTheSelectedAccountEndpointAndExactModel() {
        val rates = ImageDirectoryRates()
        rates.update(base, "account-1", listOf(ServiceModel(config.imageModel, rate = price)))
        assertEquals(price, rates.rateFor(config))
        assertEquals(price, rates.rateFor(config.copy(imageBaseUrl = "$base/")))
        assertNull(rates.rateFor(config.copy(imageBaseUrl = "https://relay.example/other/v1")))
        assertNull(rates.rateFor(config.copy(imageActiveKeySlot = 1)))
        assertNull(rates.rateFor(config.copy(imageModel = "studio/img-mini")))
    }

    @Test fun onlyPerImagePricesApplyAndTheLatestDirectoryReplacesOldQuotes() {
        val rates = ImageDirectoryRates()
        val local = price.copy(unit = "每张")
        rates.update(base, "account-1", listOf(
            ServiceModel(config.imageModel, rate = local),
            ServiceModel("tokens", rate = price.copy(unit = "per token")),
            ServiceModel("time", rate = price.copy(unit = "second")),
        ))
        assertEquals(local, rates.rateFor(config))
        assertNull(rates.rateFor(config.copy(imageModel = "tokens")))
        assertNull(rates.rateFor(config.copy(imageModel = "time")))
        rates.update(base, "account-1", listOf(ServiceModel(config.imageModel, rate = price.copy(unit = "request"))))
        assertNull(rates.rateFor(config))
    }
}
