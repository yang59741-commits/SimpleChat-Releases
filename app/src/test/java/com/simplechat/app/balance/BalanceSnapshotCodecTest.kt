package com.simplechat.app.balance

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class BalanceSnapshotCodecTest {
    @Test fun `samples survive an encode decode round trip`() {
        val samples = listOf(
            BalanceSample(Instant.ofEpochSecond(1_700_000_000), 12.34),
            BalanceSample(Instant.ofEpochSecond(1_700_000_600), 0.0),
            BalanceSample(Instant.ofEpochSecond(1_700_001_200), 1.0E-5),
        )
        assertEquals(samples, decodeSamples(encodeSamples(samples)))
    }

    @Test fun `empty and missing input decode to nothing`() {
        assertTrue(decodeSamples(null).isEmpty())
        assertTrue(decodeSamples("").isEmpty())
        assertEquals("", encodeSamples(emptyList()))
    }

    @Test fun `corrupt entries are skipped without losing the rest`() {
        val decoded = decodeSamples("1700000000:5.5;garbage;1700000100:NaN;x:3;1700000200:4.5;1:2:3")
        assertEquals(
            listOf(
                BalanceSample(Instant.ofEpochSecond(1_700_000_000), 5.5),
                BalanceSample(Instant.ofEpochSecond(1_700_000_200), 4.5),
            ),
            decoded,
        )
    }

    @Test fun `decoded samples come back in time order`() {
        val decoded = decodeSamples("200:1.0;100:2.0")
        assertEquals(listOf(100L, 200L), decoded.map { it.at.epochSecond })
    }

    @Test fun `deepseek accounts are separated by connection and currency`() {
        assertNotEquals(BalanceAccounts.deepSeek("a", "CNY"), BalanceAccounts.deepSeek("a", "USD"))
        assertNotEquals(BalanceAccounts.deepSeek("a", "CNY"), BalanceAccounts.deepSeek("b", "CNY"))
    }
}
