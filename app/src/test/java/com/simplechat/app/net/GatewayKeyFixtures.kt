package com.simplechat.app.net

import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.GatewayKeyStrategy

internal object GatewayKeyFixtures {
    class Fixture(initialTime: Long = 1_000_000L) {
        var time: Long = initialTime
        val waits = mutableListOf<Long>()
        val pool = GatewayKeyPool(
            now = { time },
            wallClock = { time },
            pause = { ms -> waits += ms; time += ms },
        )
    }

    fun creds(
        strategy: GatewayKeyStrategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
        profileId: String = "gw-1",
        vararg keys: Pair<String, String>,
    ): GatewayCredentials = GatewayCredentials(
        profileId = profileId,
        keys = keys.map { (id, secret) -> GatewayKeyEntry(id = id, key = secret, enabled = true) },
        strategy = strategy,
    )
}
