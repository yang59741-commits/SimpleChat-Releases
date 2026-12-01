package com.simplechat.app.balance

import java.util.Locale

/**
 * DeepSeek 余额的展示币种偏好。
 *
 * 官方接口的 `balance_infos` 可能同时带 CNY 与 USD 两条，把两条都摊在界面上既重复又容易看错；
 * 这里让用户只看其中一种。App 不做汇率折算，所以两种币种永远不会被相加。
 */
enum class DeepSeekCurrencyMode {
    /** 跟随界面语言：中文显示人民币，其余语言显示美元。 */
    AUTO,
    CNY,
    USD,
    ;

    /** 想展示的币种代码。[uiLanguage] 是界面当前生效的语言（如 `zh`、`en`），只在 [AUTO] 时用到。 */
    fun preferredCode(uiLanguage: String): String = when (this) {
        CNY -> "CNY"
        USD -> "USD"
        AUTO -> if (uiLanguage.equals("zh", ignoreCase = true)) "CNY" else "USD"
    }

    companion object {
        /** 认不出来的值（回滚旧版本后被改坏之类）回落 [AUTO]。 */
        fun fromId(id: String?): DeepSeekCurrencyMode = entries.firstOrNull { it.name == id } ?: AUTO
    }
}

/** 实际要展示的那一条币种；[fellBack] 为 true 表示账户里没有想要的币种，退而展示了另一条。 */
internal data class DeepSeekShownCurrency(val entry: DeepSeekCurrencyBalance, val fellBack: Boolean)

/**
 * 从返回的多个币种里挑出**唯一**要展示的一条。
 *
 * 优先取 [preferred]；账户里没有时退而取第一条，免得用户明明有余额却什么都看不到——
 * 金额前总会带着真实的币种代码，不会被误认成偏好里的那种。
 */
internal fun DeepSeekBalance.shownCurrency(preferred: String): DeepSeekShownCurrency? {
    val match = balances.firstOrNull { it.currency.equals(preferred, ignoreCase = true) }
    if (match != null) return DeepSeekShownCurrency(match, fellBack = false)
    return balances.firstOrNull()?.let { DeepSeekShownCurrency(it, fellBack = true) }
}

internal fun isCny(code: String): Boolean = code.equals("CNY", ignoreCase = true)

/** 币种符号；认不出的币种退回「代码 + 空格」。人民币符号走资源（[yuan]），以便各语言自行决定写法。 */
internal fun currencySymbol(code: String, yuan: String): String = when (code.uppercase(Locale.ROOT)) {
    "CNY" -> yuan
    "USD" -> "$"
    else -> "$code "
}
