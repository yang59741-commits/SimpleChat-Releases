package com.simplechat.app.ui.settings

import androidx.compose.runtime.saveable.Saver
import com.simplechat.app.R
import com.simplechat.app.ui.chat.Preset

/**
 * 设置页内的一级 / 二级页面。
 *
 * [depth] 只用来判断转场方向：二级页从右侧进来，返回时原路退回。
 */
internal enum class SettingsPage(val depth: Int) {
    ROOT(0),
    CONTEXT(1),
    DATA(1),
    API(1),
    API_KEYS(2),
    API_MODELS(2),
    BALANCE(1),
    /** 模型与密钥：主聊天 + 图像 / 语音 / 识图各项服务的统一配置。 */
    SERVICES(1),
    /** 网络连接：每项服务走直连还是跟随系统。 */
    NETWORK(1),
    /** Remote MCP（Streamable HTTP）工具服务。 */
    MCP(1),
    PRESETS(1),
    /** Bundle compatibility for restored state. The root tab owns this page. */
    MEMORY(1),
    FONT(1),
    BIRTHDAY(1),
    CHARACTER_STUDIO(1),
    /** 朗读音色（系统 TTS）。 */
    VOICE(1),
    ABOUT(1),
}

internal val SettingsPageSaver = Saver<SettingsPage, Any>(
    save = { it.name },
    restore = { saved ->
        val name = if (saved is SettingsPage) saved.name else saved
        SettingsPage.entries.firstOrNull { it.name == name && it != SettingsPage.MEMORY }
            ?: SettingsPage.ROOT
    },
)

internal sealed interface SettingsDialog {
    data object Provider : SettingsDialog
    data object BaseUrl : SettingsDialog
    data object Model : SettingsDialog
    data object ApiKey : SettingsDialog
    sealed interface Transfer : SettingsDialog
    data object DeleteAll : Transfer
    data object ImportFailures : Transfer
    data object ImportMode : Transfer
    data class CheckImport(val mode: com.simplechat.app.data.ImportMode) : Transfer
    data object ArchiveOptions : Transfer
    data object ArchivePassword : Transfer
    /** 协议通道（自动 / OpenAI 兼容 / Anthropic 兼容）。 */
    data object ApiStyle : SettingsDialog
    /** 地区（时间地点提醒里的地点那一项）。 */
    data object Location : SettingsDialog
    data object DefaultPreferences : SettingsDialog
    data object UserDescription : SettingsDialog
    /** 编辑预设；[preset] 为 null 表示新建。 */
    data class PresetEditor(val preset: Preset?) : SettingsDialog
    data class DeletePreset(val preset: Preset) : SettingsDialog
}

/**
 * 协议通道的**可选档位**（持久化的是枚举名）。
 *
 * 与 `net.ApiStyle` 刻意分开：那个是"实际走哪条"，只有两档；
 * 这里的 `AUTO` 是用户意图（"你看着办"），落库后由 `ApiStyle.resolve` 按端点解析。
 * 把 `AUTO` 塞进 `ApiStyle` 会让"实际通道"变成可选值，到处都是 null 判断。
 */
internal enum class ApiStylePreference(val labelRes: Int) {
    AUTO(R.string.api_style_auto),
    OPENAI(R.string.api_style_openai),
    ANTHROPIC(R.string.api_style_anthropic),
    ;

    companion object {
        fun fromId(id: String?): ApiStylePreference =
            entries.firstOrNull { it.name == id } ?: AUTO
    }
}
