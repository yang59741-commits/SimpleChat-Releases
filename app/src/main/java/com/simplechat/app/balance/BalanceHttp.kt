package com.simplechat.app.balance

import com.simplechat.app.net.NetworkRouting
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal suspend fun <T> fetchBalance(
    client: OkHttpClient,
    endpoint: String,
    token: String,
    parse: (String) -> T,
): T {
    val request = Request.Builder()
        .url(endpoint)
        .get()
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/json")
        .build()
    val call = try {
        NetworkRouting.client(client, "chat").newBuilder()
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            // Never forward a balance credential to a redirect destination.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
            .newCall(request)
    } catch (_: IOException) {
        throw BalanceRequestException(BalanceError.NETWORK)
    }
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(BalanceRequestException(BalanceError.NETWORK)))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        when {
                            it.code == 401 || it.code == 403 -> throw BalanceRequestException(BalanceError.AUTH)
                            it.code == 429 -> throw BalanceRequestException(BalanceError.RATE_LIMIT)
                            !it.isSuccessful -> throw BalanceRequestException(BalanceError.SERVICE)
                        }
                        Result.success(parse(it.body.string()))
                    }
                } catch (e: BalanceRequestException) {
                    Result.failure(e)
                } catch (_: IOException) {
                    Result.failure(BalanceRequestException(BalanceError.NETWORK))
                }
                continuation.resumeWith(result)
            }
        })
    }
}
