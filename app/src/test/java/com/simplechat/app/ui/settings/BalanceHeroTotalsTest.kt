package com.simplechat.app.ui.settings

import com.simplechat.app.balance.BalanceUiState
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyBalance
import com.simplechat.app.balance.MonetwlBalance
import java.math.BigDecimal
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BalanceHeroTotalsTest {
    private fun monetwl(yuan: String, configured: Boolean = true) = BalanceUiState(
        configured = configured,
        balance = MonetwlBalance(BigDecimal("100"), BigDecimal(yuan), Instant.EPOCH),
    )

    private fun deepSeek(vararg entries: Pair<String, String>, configured: Boolean = true) = BalanceUiState(
        configured = configured,
        balance = DeepSeekBalance(
            true,
            entries.map { (cur, total) ->
                DeepSeekCurrencyBalance(cur, BigDecimal(total), BigDecimal.ZERO, BigDecimal(total))
            },
        ),
    )

    @Test fun `sums monetwl yuan and deepseek cny`() {
        val totals = balanceHeroTotals(monetwl("128.4560"), deepSeek("CNY" to "56.80"), "CNY")
        assertEquals(BigDecimal("185.2560"), totals.total)
        assertEquals(0.6934f, totals.monetwlShare!!, 0.0001f)
        assertEquals(emptyList<String>(), totals.excluded)
    }

    @Test fun `deepseek usd is shown but never added to the total`() {
        val totals = balanceHeroTotals(monetwl("10.00"), deepSeek("USD" to "5.00"), "USD")
        assertEquals(BigDecimal("10.00"), totals.total)
        assertNull(totals.deepSeekCny)
        assertEquals("USD", totals.deepSeekOther?.currency)
        assertEquals(listOf("USD"), totals.excluded)
        assertNull(totals.monetwlShare)
    }

    @Test fun `cny preference shows only cny when deepseek returns both currencies`() {
        val totals = balanceHeroTotals(monetwl("1.00"), deepSeek("USD" to "9.00", "cny" to "2.00"), "CNY")
        assertEquals(BigDecimal("3.00"), totals.total)
        assertNull(totals.deepSeekOther)
        assertEquals(emptyList<String>(), totals.excluded)
    }

    @Test fun `usd preference shows only usd and keeps the cny balance out of the total`() {
        val totals = balanceHeroTotals(monetwl("1.00"), deepSeek("USD" to "9.00", "CNY" to "2.00"), "USD")
        assertEquals(BigDecimal("1.00"), totals.total)
        assertNull(totals.deepSeekCny)
        assertEquals(BigDecimal("9.00"), totals.deepSeekOther?.total)
        assertEquals(listOf("USD"), totals.excluded)
    }

    @Test fun `a missing preferred currency falls back to the one the account has`() {
        val totals = balanceHeroTotals(monetwl("1.00"), deepSeek("CNY" to "2.00"), "USD")
        assertEquals(BigDecimal("3.00"), totals.total)
        assertNull(totals.deepSeekOther)
    }

    @Test fun `unconfigured sources are ignored even when stale data is retained`() {
        val totals = balanceHeroTotals(
            monetwl("50.00", configured = false), deepSeek("CNY" to "7.00", configured = false), "CNY",
        )
        assertNull(totals.total)
        assertNull(totals.monetwl)
        assertNull(totals.deepSeekCny)
    }

    @Test fun `a single source still produces a total without a share bar`() {
        val totals = balanceHeroTotals(monetwl("20.00"), BalanceUiState(), "CNY")
        assertNotNull(totals.total)
        assertEquals(BigDecimal("20.00"), totals.total)
        assertNull(totals.monetwlShare)
    }

    @Test fun `zero total has no share`() {
        val totals = balanceHeroTotals(monetwl("0"), deepSeek("CNY" to "0"), "CNY")
        assertNull(totals.monetwlShare)
    }
}
