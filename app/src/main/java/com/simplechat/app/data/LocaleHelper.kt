package com.simplechat.app.data

import android.content.Context
import android.content.res.Configuration
import android.app.Activity
import android.view.ContextThemeWrapper
import java.util.Locale

/**
 * 语言档位。持久化的是枚举名（`languageId`），认不出来（回滚旧版本后被改坏之类）
 * 回落 [SYSTEM]。
 */
enum class AppLanguage {
    /** 跟随系统：中文系统跟中文，其余一律英文（只做中英两档，没档位可回落时用英文）。 */
    SYSTEM,

    /** 简体中文。 */
    ZH,

    /** English。 */
    EN,
    ;

    companion object {
        fun fromId(id: String?): AppLanguage =
            entries.firstOrNull { it.name == id } ?: SYSTEM
    }
}

/** 启动时同步读一次语言档。后续切换只替换 Compose 和后台取词的语言上下文，
 * Activity 和窗口继续使用系统配置。 */
object LocaleHelper {

    /** attachBaseContext 时实际应用的档位；设置里改语言后由 [onLanguageChanged] 更新。 */
    @Volatile
    private var cached: AppLanguage? = null

    /**
     * App 的 base context —— **未包装**的那份。
     *
     * [localizedContext] 必须从它现算：Application 的 base 在进程启动时包好一层
     * 就不再动，往它上面再包会把"跟随系统"的判定带偏（读到的是启动时的 locale）。
     */
    @Volatile
    private var rawAppBase: Context? = null

    /** [localizedContext] 的缓存，按语言档失效 —— 换语言后自然重建。 */
    @Volatile
    private var localizedCache: Pair<Locale?, Context>? = null

    private const val MIRROR_PREFS = "simplechat_locale_mirror"
    private const val MIRROR_KEY = "language_id"

    /**
     * 读取单键镜像 SharedPreferences 中的语言档位；尚未写入镜像时返回 null，由调用方回退 DataStore。
     */
    internal fun readMirroredLanguage(context: Context): AppLanguage? = runCatching {
        context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            .getString(MIRROR_KEY, null)
            ?.let(AppLanguage::fromId)
    }.getOrNull()

    /** 将 `language_id` 镜像写入极小单键 SharedPreferences，避免下次冷启动同步解析整份大 protobuf。 */
    internal fun mirrorLanguage(context: Context, languageId: String) {
        runCatching {
            val normalized = AppLanguage.fromId(languageId).name
            context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(MIRROR_KEY, normalized)
                .apply()
        }
    }

    internal fun clearMirroredLanguage(context: Context) {
        runCatching {
            context.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(MIRROR_KEY)
                .apply()
        }
    }

    /** 当前生效的档位（缓存，未读过则优先读轻量镜像、缺失时回退 DataStore 同步读一次）。 */
    fun currentLanguage(context: Context): AppLanguage =
        cached ?: readStoredLanguageSync(context).also { cached = it }

    /** 与设置流同时更新，让后台提示和当前页面使用同一语言。 */
    fun onLanguageChanged(language: AppLanguage) {
        cached = language
    }

    /** App 的 `attachBaseContext` 用：记下原始 base，再按当前语言包一层返回。 */
    fun wrapAppBase(base: Context): Context {
        rawAppBase = base
        val language = currentLanguage(base)
        return wrapWith(base, resolveLocale(language, base.resources.configuration.locales[0]))
    }

    /** 保留 Activity 作为 base，弹窗、权限请求与图片选择仍能找到同一个窗口。 */
    fun activityContext(activity: Activity, language: AppLanguage): Context {
        val locale = resolveLocale(language, activity.resources.configuration.locales[0]) ?: return activity
        return ContextThemeWrapper(activity, activity.theme).apply {
            applyOverrideConfiguration(Configuration().apply { setLocale(locale) })
        }
    }

    /**
     * 非界面侧取词（[Res]）用的 context，**跟着语言切换走**。
     *
     * ⚠️ 不能直接拿 Application 的 resources —— 那份是**进程启动时**按当时语言
     * 包好的，而设置里换语言会立即替换 UI 的资源上下文。不跟着换的话，
     * 换语言后 [Res] 出来的永远是启动时那个语言（真机踩到：切到 English 后
     * 「新对话」不变成 New chat、AI 起的标题也还是中文 —— 提示词同样是 [Res] 取的）。
     */
    fun localizedContext(fallback: Context): Context {
        val language = currentLanguage(fallback)
        val base = rawAppBase ?: fallback
        val locale = resolveLocale(language, base.resources.configuration.locales[0])
        localizedCache?.let { (cachedLocale, context) -> if (cachedLocale == locale) return context }
        return wrapWith(base, locale).also { localizedCache = locale to it }
    }

    private fun wrapWith(base: Context, locale: Locale?): Context =
        if (locale == null) base else base.createConfigurationContext(Configuration().apply { setLocale(locale) })

    /**
     * 这个 context 的界面语言是不是中文档 —— 排版按它分档（§多语言 4）：
     * 中文、西文均左对齐（中文不用 Justify，见 Type.kt）。
     *
     * 取的是**配置里的 locale**，不是 `Locale.getDefault()`：
     * 前者跟着 [activityContext] 走，后者永远是系统的，设置里选了 English 也不动。
     */
    fun isCjkUi(context: Context): Boolean =
        context.resources.configuration.locales[0].language == "zh"

    /**
     * 档位 → 实际 locale。返回 null 表示"不用动系统的"。
     *
     * [AppLanguage.SYSTEM] 的语义：**中文系统跟中文（默认资源就是中文，原样即可），
     * 其余系统一律英文** —— 只有中英两套文案，与其让法语系统掉进中文，
     * 不如明确落到英文，用户还能在设置里改。
     */
    private fun resolveLocale(language: AppLanguage, system: Locale): Locale? = when (language) {
        AppLanguage.ZH -> Locale.SIMPLIFIED_CHINESE
        AppLanguage.EN -> Locale.ENGLISH
        AppLanguage.SYSTEM -> if (system.language == "zh") null else Locale.ENGLISH
    }
}
