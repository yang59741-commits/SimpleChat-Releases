package com.simplechat.app.net

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.data.Res
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 网络异常 / HTTP 状态码 → **用户能懂、也知道下一步做什么**的一句话。
 *
 * ### 为什么不让异常原文直接上屏
 *
 * 之前这里是把 `e.message` 原样透给界面的。OkHttp 的流被服务端掐断时，
 * 消息长这样（v1.1.3 之前的用户截图）：
 *
 * ```text
 * stream was reset: INTERNAL_ERROR
 * ```
 *
 * 用户看到的是：一条英文、没有主语、也没有下一步的句子。而它其实只是
 * "这次连接断了，重试一下就好"。同理 `HTTP 500` / `HTTP 429`。
 *
 * ### 原则
 *
 * 1. 已知的失败类型 → 一句**说清怎么办**的中文（[networkFailureRes] / [httpStatusRes]）；
 * 2. 服务端自己给了具体原因（如 `invalid api key`）→ 保留原文，那才是诊断信息；
 * 3. 都没有 → 带状态码的兜底句，至少让人知道是哪一层出的问题；
 * 4. 原始异常文本一律进日志，不丢弃 —— 排查时还要靠它。
 *
 * 这两个函数是纯函数（只回资源 ID），能单测；落成文字才需要 Android 资源。
 */
@StringRes
internal fun networkFailureRes(error: Throwable): Int = when (error) {
    is UnknownHostException -> R.string.error_network_offline
    is SocketTimeoutException -> R.string.error_network_timeout
    // OkHttp 对"读超时 / 连接被对端关掉"统一抛 InterruptedIOException
    is InterruptedIOException -> R.string.error_network_timeout
    is SSLException -> R.string.error_network_insecure
    // 包括 `stream was reset: INTERNAL_ERROR`：HTTP/2 流被服务端/中间层重置
    is IOException -> R.string.error_network_interrupted
    else -> R.string.error_network
}

/** 常见的 HTTP 状态码给一句人话；没覆盖到返回 null（交给服务端文案 / 兜底句）。 */
@StringRes
internal fun httpStatusRes(code: Int): Int? = when (code) {
    401 -> R.string.error_http_unauthorized
    402 -> R.string.error_http_payment_required
    403 -> R.string.error_http_forbidden
    404 -> R.string.error_http_not_found
    413 -> R.string.error_http_too_large
    429 -> R.string.error_http_rate_limited
    in 500..599 -> R.string.error_server_busy
    else -> null
}

/**
 * HTTP 失败最终给用户的那句话。
 *
 * 顺序：已知状态码 → 服务端具体文案 → 带状态码的兜底。
 */
internal fun httpErrorText(code: Int, serverMessage: String?): String {
    val message = serverMessage.orEmpty().lowercase()
    val detail = when {
        code == 429 && GatewayKeyPool.classifyHttpFailure(code, message) == GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA -> R.string.error_http_payment_required
        code == 400 && listOf("context length", "context_length", "maximum context", "too many tokens", "上下文").any { it in message } -> R.string.net_context_limit
        code == 400 && listOf("image", "vision", "multimodal", "图片").any { it in message } -> R.string.net_image_limit
        else -> httpStatusRes(code)
    }
    return detail?.let { resId ->
        runCatching { Res.get(resId) }.getOrNull()
    }
        ?: serverMessage?.trim()?.takeIf { it.isNotEmpty() }
        ?: runCatching { Res.get(R.string.error_http_status, code) }.getOrElse { "HTTP $code" }
}

internal fun streamError(obj: kotlinx.serialization.json.JsonObject, message: String): StreamEvent.Error {
    val err = obj["error"] as? kotlinx.serialization.json.JsonObject ?: obj
    val kind = listOf("type", "code", "status").mapNotNull { (err[it] as? kotlinx.serialization.json.JsonPrimitive)?.content }.joinToString(" ").lowercase()
    val code = Regex("""\b[45][0-9]{2}\b""").find(kind)?.value?.toIntOrNull() ?: when {
        "quota" in kind || "balance" in kind || "billing" in kind || "credit" in kind -> 402
        "rate_limit" in kind || "rate-limit" in kind -> 429
        "authentication" in kind || "api_key" in kind -> 401
        "permission" in kind -> 403
        "overloaded" in kind -> 529
        "server_error" in kind || "api_error" in kind -> 500
        "invalid_request" in kind -> 400
        else -> null
    }
    return StreamEvent.Error(message, code, code == 429 || (code ?: 0) >= 500)
}

/** Keep the countdown numeric so it remains readable for either application locale. */
internal fun formatGatewayCooldownMessage(remainingMs: Long): String {
    val seconds = (remainingMs.coerceAtLeast(1_000L) + 999) / 1_000
    val duration = "%d:%02d:%02d".format(java.util.Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
    return runCatching { Res.get(R.string.net_cooldown_duration, duration) }.getOrElse { "HTTP 429 ($duration)" }
}

/** 网络异常落成文字（供流式客户端在 `catch (IOException)` 里用）。 */
internal fun Throwable.networkText(): String = when (this) {
    is com.simplechat.app.data.AppTextIOException -> text.resolve()
    else -> Res.get(networkFailureRes(this))
}
