package com.simplechat.app.data

import android.content.Context
import java.util.UUID

/**
 * 安装级持久化的 OpenCode Go 会话标识（`x-opencode-session`）。
 *
 * 首次调用生成 UUID 并落盘到独立轻量 SharedPreferences，后续冷启动复用同一 ID，
 * 避免每次重开 App 路由漂移。纯逻辑抽取为 [resolveOrCreate] 以便 JVM 单测。
 */
internal class SessionIdStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    @Volatile
    private var cached: String? = null

    fun getOrCreate(): String {
        cached?.let { return it }
        return synchronized(this) {
            cached?.let { return@synchronized it }
            resolveOrCreate(
                read = { prefs.getString(KEY_OPENCODE_SESSION, null) },
                write = { value -> prefs.edit().putString(KEY_OPENCODE_SESSION, value).apply() },
            ).also { cached = it }
        }
    }

    companion object {
        private const val PREFS_NAME = "simplechat_session"
        private const val KEY_OPENCODE_SESSION = "opencode_session_id"

        internal fun resolveOrCreate(
            read: () -> String?,
            write: (String) -> Unit,
            generate: () -> String = { UUID.randomUUID().toString() },
        ): String {
            val existing = read()?.trim().orEmpty()
            if (existing.isNotEmpty()) return existing
            val created = generate().trim()
            write(created)
            return created
        }
    }
}
