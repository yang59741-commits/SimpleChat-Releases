package com.simplechat.app.balance

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekCurrencyTest {
    private fun balance(vararg codes: String) = DeepSeekBalance(
        available = true,
        balances = codes.map { DeepSeekCurrencyBalance(it, BigDecimal("1.00"), BigDecimal.ZERO, BigDecimal("1.00")) },
    )

    @Test fun `auto follows the ui language`() {
        assertEquals("CNY", DeepSeekCurrencyMode.AUTO.preferredCode("zh"))
        assertEquals("CNY", DeepSeekCurrencyMode.AUTO.preferredCode("ZH"))
        assertEquals("USD", DeepSeekCurrencyMode.AUTO.preferredCode("en"))
        assertEquals("USD", DeepSeekCurrencyMode.AUTO.preferredCode("fr"))
    }

    @Test fun `an explicit choice ignores the ui language`() {
        assertEquals("USD", DeepSeekCurrencyMode.USD.preferredCode("zh"))
        assertEquals("CNY", DeepSeekCurrencyMode.CNY.preferredCode("en"))
    }

    @Test fun `unknown stored ids fall back to auto`() {
        assertEquals(DeepSeekCurrencyMode.AUTO, DeepSeekCurrencyMode.fromId(null))
        assertEquals(DeepSeekCurrencyMode.AUTO, DeepSeekCurrencyMode.fromId("EUR"))
        assertEquals(DeepSeekCurrencyMode.USD, DeepSeekCurrencyMode.fromId("USD"))
    }

    @Test fun `only the preferred currency is picked when both are returned`() {
        val both = balance("CNY", "USD")
        assertEquals("CNY", both.shownCurrency("CNY")?.entry?.currency)
        assertEquals("USD", both.shownCurrency("USD")?.entry?.currency)
        assertFalse(both.shownCurrency("USD")!!.fellBack)
    }

    @Test fun `matching ignores case`() {
        assertEquals("cny", balance("usd", "cny").shownCurrency("CNY")?.entry?.currency)
    }

    @Test fun `falls back to the available currency and says so`() {
        val shown = balance("CNY").shownCurrency("USD")!!
        assertEquals("CNY", shown.entry.currency)
        assertTrue(shown.fellBack)
    }

    @Test fun `no currencies means nothing to show`() {
        assertNull(balance().shownCurrency("CNY"))
    }

    @Test fun `symbols`() {
        assertEquals("¥", currencySymbol("CNY", "¥"))
        assertEquals("$", currencySymbol("usd", "¥"))
        assertEquals("EUR ", currencySymbol("EUR", "¥"))
    }
}
