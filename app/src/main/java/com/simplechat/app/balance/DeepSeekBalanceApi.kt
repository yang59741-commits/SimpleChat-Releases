package com.simplechat.app.balance

import androidx.compose.runtime.Immutable
import com.simplechat.app.net.ChatApi
import java.math.BigDecimal
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient

@Immutable
data class DeepSeekBalance(val available: Boolean, val balances: List<DeepSeekCurrencyBalance>)

@Immutable
data class DeepSeekCurrencyBalance(
    val currency: String,
    val total: BigDecimal,
    val granted: BigDecimal,
    val toppedUp: BigDecimal,
)

class DeepSeekBalanceApi(private val client: OkHttpClient = ChatApi.defaultClient()) {
    suspend fun fetch(token: String): DeepSeekBalance {
        val normalized = token.trim()
        if (normalized.isEmpty() || normalized.any { it !in '!'..'~' }) {
            throw BalanceRequestException(BalanceError.INVALID_TOKEN)
        }
        return fetchBalance(client, "https://api.deepseek.com/user/balance", normalized, ::parse)
    }

    private fun parse(body: String): DeepSeekBalance {
        fun invalid(): Nothing = throw BalanceRequestException(BalanceError.INVALID_RESPONSE)
        val root = try {
            Json.parseToJsonElement(body) as? JsonObject ?: invalid()
        } catch (_: SerializationException) {
            invalid()
        }
        val available = when (root["is_available"]) {
            JsonPrimitive(true) -> true
            JsonPrimitive(false) -> false
            else -> invalid()
        }
        val balances = root["balance_infos"] as? JsonArray ?: invalid()
        return DeepSeekBalance(available, balances.map { entry ->
            val balance = entry as? JsonObject ?: invalid()
            val currency = balance["currency"] as? JsonPrimitive ?: invalid()
            if (!currency.isString || (currency.content != "CNY" && currency.content != "USD")) invalid()

            fun amount(name: String): BigDecimal {
                val value = balance[name] as? JsonPrimitive ?: invalid()
                if (!value.isString && !jsonNumber.matches(value.content)) invalid()
                return value.content.toBigDecimalOrNull() ?: invalid()
            }
            DeepSeekCurrencyBalance(
                currency = currency.content,
                total = amount("total_balance"),
                granted = amount("granted_balance"),
                toppedUp = amount("topped_up_balance"),
            )
        })
    }

    private companion object {
        val jsonNumber = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
    }
}
