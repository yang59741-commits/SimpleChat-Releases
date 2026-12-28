package com.simplechat.app.data

abstract class ProviderProfileFixtures {
    protected val first = ProviderProfile("one", "First", "CUSTOM", "https://first/v1", "shared-model", "first-key")
    protected val second = ProviderProfile("two", "Second", "CUSTOM", "https://second", "shared-model", "second-key", "ANTHROPIC")
}
