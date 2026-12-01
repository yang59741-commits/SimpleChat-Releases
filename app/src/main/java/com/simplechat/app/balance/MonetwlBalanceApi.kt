package com.simplechat.app.balance

import com.simplechat.app.net.ChatApi
import java.math.BigDecimal
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient

class MonetwlBalanceApi(private val client: OkHttpClient = ChatApi.defaultClient()) {
    suspend fun fetch(token: String): MonetwlBalance {
        val normalized = normalizeBalanceToken(token)
            ?: throw BalanceRequestException(BalanceError.INVALID_TOKEN)
        return fetchBalance(client, "https://monetwl.com/balance-api/v1/balance", normalized, ::parse)
    }

    private fun parse(body: String): MonetwlBalance {
        fun invalid(): Nothing = throw BalanceRequestException(BalanceError.INVALID_RESPONSE)
        try {
            val root = Json.parseToJsonElement(body) as? JsonObject ?: invalid()
            val kind = root["object"] as? JsonPrimitive ?: invalid()
            if (!kind.isString || kind.content != "balance") invalid()
            fun amount(name: String): BigDecimal {
                val value = root[name] as? JsonPrimitive ?: invalid()
                return value.content.toBigDecimalOrNull() ?: invalid()
            }
            val updated = root["updated_at"] as? JsonPrimitive ?: invalid()
            if (!updated.isString) invalid()
            return MonetwlBalance(amount("credits"), amount("yuan"), Instant.parse(updated.content))
        } catch (_: SerializationException) {
            invalid()
        } catch (_: DateTimeParseException) {
            invalid()
        }
    }
}
