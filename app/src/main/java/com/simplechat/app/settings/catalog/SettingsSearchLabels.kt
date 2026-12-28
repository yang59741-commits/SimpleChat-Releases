package com.simplechat.app.settings.catalog

import com.simplechat.app.R
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.Res

/** Only localize display values. Keep descriptor keys and the raw values used for writes unchanged. */
internal class SettingsSearchLabels(
    private val english: Boolean,
    private val string: (Int) -> String = { Res.get(it) },
) {
    fun bool(value: Boolean): String = string(if (value) R.string.setting_value_on else R.string.value_off)

    fun contextCap(cap: Int): String = when (cap) {
        ContextBudget.AUTO_CAP -> string(R.string.context_cap_auto)
        ContextBudget.MODEL_MAX_CAP -> string(R.string.context_cap_model_max)
        else -> SettingsCatalogLogic.formatContextCap(cap)
    }

    fun maxTokens(value: Int): String =
        if (value <= 0) string(R.string.input_param_max_tokens_auto) else SettingsCatalogLogic.formatMaxTokens(value)

    fun option(spec: SettingValueSpec, raw: String): String {
        if (!english) return SettingsCatalogLogic.formatOptionLabel(spec, raw)
        return when (spec) {
            SettingValueSpec.Bool -> SettingsCatalogLogic.parseBoolean(raw)?.let(::bool) ?: raw
            is SettingValueSpec.EnumChoice -> spec.options.firstOrNull {
                it.value.equals(raw.trim(), ignoreCase = true)
            }?.labelEn ?: raw
            is SettingValueSpec.IntSteps -> {
                val value = raw.trim().toIntOrNull()
                spec.values.firstOrNull { it.value == value }?.labelEn ?: raw
            }
            else -> SettingsCatalogLogic.formatOptionLabel(spec, raw)
        }
    }
}
