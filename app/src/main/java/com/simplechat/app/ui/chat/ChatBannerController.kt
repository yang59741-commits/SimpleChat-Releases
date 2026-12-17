package com.simplechat.app.ui.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class ChatBannerDismissMode {
    PERSISTENT,
    TRANSIENT,
}

internal data class ChatBannerPayload(
    val message: String,
    val mode: ChatBannerDismissMode,
)

internal fun memorySuggestionBannerPayload(
    savedMessage: String?,
    firstError: String?,
): ChatBannerPayload? = when {
    firstError != null -> ChatBannerPayload(
        message = listOfNotNull(savedMessage, firstError).joinToString(" · "),
        mode = ChatBannerDismissMode.PERSISTENT,
    )
    savedMessage != null -> ChatBannerPayload(
        message = savedMessage,
        mode = ChatBannerDismissMode.TRANSIENT,
    )
    else -> null
}

/**
 * 聊天页输入栏上方提示条的状态控制器。
 *
 * 错误与拦截提示保持常驻，由用户点 ✕ 或下一次操作清掉；
 * 纯成功类瞬态反馈（如「已存入 N 条记忆」「已撤销该条记忆变动」）展示一段时间后自动收起。
 * 每次写入都会递增 token 并取消前一个定时任务，避免：
 * 1) 连续两次出现相同文案时无法重新计时；
 * 2) 旧的定时任务误清后续新弹出的错误提示。
 */
internal class ChatBannerController(
    private val scope: CoroutineScope,
    private val onChanged: (String?) -> Unit,
    var autoDismissMs: Long = DEFAULT_AUTO_DISMISS_MS,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val onModeChanged: (ChatBannerDismissMode) -> Unit = {},
) {
    private var current: String? = null
    private var currentMode: ChatBannerDismissMode = ChatBannerDismissMode.PERSISTENT
    private var token = 0L
    private var dismissJob: Job? = null

    val message: String? get() = current
    val dismissMode: ChatBannerDismissMode get() = currentMode

    private fun applyBanner(value: String?, mode: ChatBannerDismissMode) {
        token++
        dismissJob?.cancel()
        dismissJob = null
        current = value
        currentMode = if (value == null) ChatBannerDismissMode.PERSISTENT else mode
        onModeChanged(currentMode)
        onChanged(value)
    }

    fun setPersistent(value: String?) {
        applyBanner(value, ChatBannerDismissMode.PERSISTENT)
    }

    fun showTransient(value: String, durationMs: Long = autoDismissMs) {
        applyBanner(value, ChatBannerDismissMode.TRANSIENT)
        val expectedToken = token
        val job = scope.launch {
            pause(durationMs)
            if (token == expectedToken) {
                token++
                dismissJob = null
                current = null
                currentMode = ChatBannerDismissMode.PERSISTENT
                onModeChanged(currentMode)
                onChanged(null)
            }
        }
        if (token == expectedToken) {
            dismissJob = job
        }
    }

    fun show(payload: ChatBannerPayload?) {
        when (payload?.mode) {
            ChatBannerDismissMode.TRANSIENT -> showTransient(payload.message)
            ChatBannerDismissMode.PERSISTENT -> setPersistent(payload.message)
            null -> setPersistent(null)
        }
    }

    companion object {
        const val DEFAULT_AUTO_DISMISS_MS = 5_000L
    }
}
