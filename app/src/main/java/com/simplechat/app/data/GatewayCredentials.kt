package com.simplechat.app.data

import kotlinx.serialization.Serializable

@Serializable
enum class GatewayKeyStrategy {
    PRIORITY_FAILOVER,
    STICKY_FAILOVER,
    ROUND_ROBIN,
}

@Serializable
data class GatewayKeyEntry(
    val id: String,
    val label: String = "",
    val key: String,
    val enabled: Boolean = true,
    val addedAt: Long = 0L,
)

data class GatewayCredentials(
    val profileId: String,
    val keys: List<GatewayKeyEntry>,
    val strategy: GatewayKeyStrategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
    val retryFirstKeyOnly: Boolean = false,
) {
    val activeKeys: List<GatewayKeyEntry>
        get() = keys.filter { it.enabled && it.key.isNotBlank() }

    val primaryKey: String
        get() = activeKeys.firstOrNull()?.key
            ?: keys.firstOrNull { it.key.isNotBlank() }?.key.orEmpty()

    companion object {
        fun single(apiKey: String, profileId: String = "", baseUrl: String = ""): GatewayCredentials {
            val trimmed = apiKey.trim()
            return GatewayCredentials(
                profileId = profileId,
                keys = if (trimmed.isEmpty()) {
                    emptyList()
                } else {
                    listOf(GatewayKeyEntry(id = ProviderProfile.LEGACY_KEY_ID, key = trimmed))
                },
                strategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
                retryFirstKeyOnly = isMaomaoChatConnection("", baseUrl),
            )
        }
    }
}

// 聊天重试和等待动画共用此判断。中转地址不改变模型思考默认值或封面服务的连接选择。
internal fun isMaomaoChatConnection(name: String, baseUrl: String): Boolean =
    ProviderProfile.isMaomaoProfile(name, baseUrl)
