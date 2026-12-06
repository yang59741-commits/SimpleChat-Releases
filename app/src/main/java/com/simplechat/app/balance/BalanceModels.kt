package com.simplechat.app.balance

import androidx.compose.runtime.Immutable
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant

@Immutable
data class MonetwlBalance(
    val credits: BigDecimal,
    val yuan: BigDecimal,
    val updatedAt: Instant,
)

enum class BalanceError {
    INVALID_TOKEN, AUTH, RATE_LIMIT, NETWORK, SERVICE, INVALID_RESPONSE, STORAGE,
}

@Immutable
data class BalanceUiState<T>(
    val configured: Boolean = false,
    val autoRefresh: Boolean = true,
    val refreshing: Boolean = false,
    val balance: T? = null,
    val checkedAt: Instant? = null,
    val error: BalanceError? = null,
    val saving: Boolean = false,
    val sourceName: String? = null,
    /** 当前查询所用连接的 id；额度快照按它分账，换连接不会混进同一条历史。 */
    val sourceId: String? = null,
)

class BalanceRequestException(val reason: BalanceError) : IOException(reason.name)

internal fun normalizeBalanceToken(value: String): String? =
    value.trim().takeIf { it.matches(Regex("mqb_[A-Za-z0-9_-]+")) }
