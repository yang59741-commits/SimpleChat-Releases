package com.simplechat.app.ui.theme

import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.common.ProcessMotion

import com.simplechat.app.ui.markdown.ProvideFormulaRendering
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.simplechat.app.R
import com.simplechat.app.data.Res

/** 主题模式，对应设置页的「外观」三项。 */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * 主题色。设置页「个性化 → 主题色」—— 几支蜡笔。
 *
 * 主色用于按钮和图标，同色系的墨色与浅底用于强调文字、荧光笔和选中态。
 * 纸面、正文、蜡笔线条、用户气泡（固定团扇蓝）、功能色（危险 / 警告）都不动 ——
 * 换主题色不该把"有错误"这类语义色也换掉。
 *
 * 取值存的是 `name`，读的时候一律走 [fromId]。V3 之前的旧值（BLUE / GREEN / RED …）
 * 名字刻意一个都不复用，于是全部认不出来、回落到默认的柿子橙 —— 这就是"旧设置迁移到默认"。
 */
enum class AccentColor(@StringRes private val labelRes: Int) {
    PERSIMMON(R.string.theme_color_persimmon),
    SKY(R.string.theme_color_sky),
    MOSS(R.string.theme_color_moss),
    GRAPE(R.string.theme_color_grape),
    ;

    /** 颜色名，随界面语言取（`theme_color_*`）。 */
    val label: String get() = Res.get(labelRes)

    companion object {
        val Default = PERSIMMON

        /** 存储值 → 主题色；空、旧版本的值、被改坏的值都回落到 [Default]。 */
        fun fromId(id: String?): AccentColor = entries.firstOrNull { it.name == id } ?: Default
    }
}

/** 该主题色在指定明暗下的**主色**。 */
fun AccentColor.primary(dark: Boolean): Color = when (this) {
    AccentColor.PERSIMMON -> if (dark) CrayonPersimmonDark else CrayonPersimmonLight
    AccentColor.SKY -> if (dark) CrayonSkyDark else CrayonSkyLight
    AccentColor.MOSS -> if (dark) CrayonMossDark else CrayonMossLight
    AccentColor.GRAPE -> if (dark) CrayonGrapeDark else CrayonGrapeLight
}

/**
 * 由主色**派生**出来的浅色底：选中态填充。
 *
 * 按固定比例把主色掺进纸面底色，整套自动跟着主色走，不逐个手写色值。
 * 掺进的是纸色而不是纯白 —— 掺白会得到一块冷冰冰的粉彩，贴在米色纸上像补丁。
 */
private fun tintOf(primary: Color, dark: Boolean): Color =
    lerp(if (dark) PageBgDark else PageBgLight, primary, if (dark) 0.24f else 0.18f)

/**
 * Material3 ColorScheme 之外的扩展语义色。
 * 这些是 DeepSeek 观感的关键，Material 没有对应槽位。
 */
@Immutable
data class ChatColors(
    val userBubble: Color,
    val onUserBubble: Color,
    /** 用户气泡的描边色。 */
    val userBubbleLine: Color,
    val processText: Color,
    val processBar: Color,
    val placeholder: Color,
    val pageBackground: Color,
    val settingsBackground: Color,
    val card: Color,
    val outline: Color,
    val divider: Color,
    val danger: Color,
    val dangerText: Color,
    /** 上下文接近阈值这类「注意」型状态，不是错误。 */
    val warning: Color,
    val warningText: Color,
    val inactiveTab: Color,
    val capsuleSelected: Color,
    val fieldBackground: Color,
    /** 长按菜单等浮层表面。 */
    val menuBackground: Color,
    /**
     * 抽屉 / 弹层背后的遮罩。
     *
     * 放在这里而不是用 Material 的 `colorScheme.scrim`：那个值在两套主题下
     * 都是同一个黑，**深色模式下盖在近黑底上等于没有**。这里按主题分别取值。
     */
    val scrim: Color,
    /** AI 纸色气泡。 */
    val aiBubble: Color,
    /** 蜡笔描边与蜡笔图标的线条色。 */
    val crayonLine: Color,
    /** 硬投影（偏移、无模糊）。 */
    val hardShadow: Color,
    /** 旁白 / 动作描写。 */
    val actionText: Color,
    /** 强调文字、公式答案和选中标签的墨色。 */
    val sayText: Color,
    /** 短句强调用的半透明荧光笔色。 */
    val emphasisHighlight: Color,
)

private val LightChatColors = ChatColors(
    userBubble = UserBubbleLight,
    onUserBubble = OnUserBubbleLight,
    userBubbleLine = UserBubbleLineLight,
    processText = ProcessTextLight,
    processBar = ProcessBarLight,
    placeholder = PlaceholderLight,
    pageBackground = PageBgLight,
    settingsBackground = SettingsBgLight,
    card = CardLight,
    outline = OutlineLight,
    divider = DividerLight,
    danger = DangerRed,
    dangerText = DangerTextLight,
    warning = WarningAmber,
    warningText = WarningTextLight,
    inactiveTab = InactiveTabLight,
    capsuleSelected = FieldBgLight,
    fieldBackground = FieldBgLight,
    menuBackground = MenuBgLight,
    scrim = Color(0xFF3A2E2A).copy(alpha = 0.42f),
    aiBubble = AiBubbleLight,
    crayonLine = CrayonLineLight,
    hardShadow = HardShadowLight,
    actionText = ActionTextLight,
    sayText = SayTextLight,
    emphasisHighlight = Color(0x5DFFDA65),
)

private val DarkChatColors = ChatColors(
    userBubble = UserBubbleDark,
    onUserBubble = OnUserBubbleDark,
    userBubbleLine = UserBubbleLineDark,
    processText = ProcessTextDark,
    processBar = ProcessBarDark,
    placeholder = PlaceholderDark,
    pageBackground = PageBgDark,
    settingsBackground = SettingsBgDark,
    card = CardDark,
    outline = OutlineDark,
    divider = DividerDark,
    danger = DangerRedDark,
    dangerText = DangerTextDark,
    warning = WarningAmberDark,
    warningText = WarningAmberDark,
    inactiveTab = InactiveTabDark,
    capsuleSelected = FieldBgDark,
    fieldBackground = FieldBgDark,
    menuBackground = MenuBgDark,
    scrim = Color.Black.copy(alpha = 0.6f),
    aiBubble = AiBubbleDark,
    crayonLine = CrayonLineDark,
    hardShadow = HardShadowDark,
    actionText = ActionTextDark,
    sayText = SayTextDark,
    emphasisHighlight = Color(0x32ECA543),
)

val LocalChatColors = staticCompositionLocalOf { chatColors(dark = false, accent = AccentColor.Default) }

/** 小字在选中底色上也要看得清，日间墨色加深，夜间提亮。柿子橙沿用原来的暖黄荧光笔。 */
internal fun chatColors(dark: Boolean, accent: AccentColor): ChatColors {
    val base = if (dark) DarkChatColors else LightChatColors
    val primary = accent.primary(dark)
    return base.copy(
        capsuleSelected = tintOf(primary, dark),
        sayText = when (accent) {
            AccentColor.PERSIMMON -> base.sayText
            AccentColor.SKY -> if (dark) Color(0xFF91C2E7) else Color(0xFF2D638D)
            AccentColor.MOSS -> if (dark) Color(0xFFA9D38A) else Color(0xFF41672B)
            AccentColor.GRAPE -> if (dark) Color(0xFFC5A5EF) else Color(0xFF6C4B94)
        },
        emphasisHighlight = if (accent == AccentColor.PERSIMMON) base.emphasisHighlight
            else primary.copy(alpha = if (dark) 0.22f else 0.20f),
    )
}

/**
 * 当前是不是深色。
 *
 * 存在的理由只有一个：**系统栏（状态栏图标 / 导航栏「小白条」）要跟 App 的主题走，
 * 而不是跟系统的**。设置页可以强制浅色或深色，系统的深浅完全可能是另一个值 ——
 * 不看着这个值，就会出现「深色 App 顶着一排看不见的状态栏图标 / 底下一条小白条」。
 *
 * 见 [ApplySystemBarAppearance]。
 */
val LocalIsDarkTheme = staticCompositionLocalOf { false }

/**
 * 品牌色色板。
 *
 * **刻意不做动态取色（Monet / 莫奈取色）。**
 *
 * 动态取色会把背景、表面、描边全部染上壁纸的颜色 —— 阅读类应用里
 * 正文底色的色偏直接影响长时间阅读的舒适度，而"跟随壁纸"并不带来
 * 任何功能价值，只是让界面看起来像别人的应用。
 *
 * 这里要的是**稳定的中性底 + 一个**（由用户在设置里选定的）**品牌色**：
 * 正文区永远是同一张纸（白天米白 / 夜间暖褐），品牌色永远可辨认 —— 换的只是**色相**，
 * 而不是"跟着壁纸跑"。见 [AccentColor]。
 *
 * ### 为什么每个槽位都要填
 *
 * Material3 组件取色不只看 `primary`：选中的 Chip / 分段按钮取 `secondaryContainer`，
 * 线性进度条的轨道取 `secondaryContainer`，对话框 / 菜单 / 卡片取 `surfaceContainer*`
 * 一族，Snackbar 取 `inverseSurface`…… 漏填的槽位会落回 M3 的**基线紫**，
 * 于是某个角落冒出一块淡紫 —— 跟用户选的主题色毫无关系。
 *
 * 这里把它们全部收回两族，不新造颜色：
 * - **品牌族**（secondary / tertiary 及其 container）：与主色同色相，浅底用 [tintOf]；
 * - **中性族**（surfaceContainer 阶梯、inverse、dim / bright）：复用页面、卡片、
 *   输入框、菜单这几档已有的中性灰。阶梯方向与 M3 一致 —— 浅色越高越灰，深色越高越亮。
 */
private fun staticScheme(dark: Boolean, accent: AccentColor, colors: ChatColors): ColorScheme {
    val primary = accent.primary(dark)
    val tint = colors.capsuleSelected
    return if (dark) {
        darkColorScheme(
            // 夜间纸面上主色已提亮，压在上面的字反过来用夜纸色，对比度才够
            primary = primary,
            onPrimary = PageBgDark,
            primaryContainer = tint,
            onPrimaryContainer = colors.sayText,
            inversePrimary = accent.primary(dark = false),
            secondary = primary,
            onSecondary = PageBgDark,
            secondaryContainer = tint,
            onSecondaryContainer = colors.sayText,
            tertiary = primary,
            onTertiary = PageBgDark,
            tertiaryContainer = tint,
            onTertiaryContainer = colors.sayText,
            background = PageBgDark,
            onBackground = TextPrimaryDark,
            surface = CardDark,
            onSurface = TextPrimaryDark,
            surfaceVariant = FieldBgDark,
            onSurfaceVariant = TextSecondaryDark,
            inverseSurface = TextPrimaryDark,
            inverseOnSurface = PageBgDark,
            error = DangerRedDark,
            onError = PageBgDark,
            errorContainer = lerp(PageBgDark, DangerRedDark, 0.22f),
            onErrorContainer = DangerRedDark,
            outline = OutlineDark,
            outlineVariant = DividerDark,
            surfaceBright = MenuBgDark,
            surfaceDim = PageBgDark,
            surfaceContainerLowest = PageBgDark,
            surfaceContainerLow = SettingsBgDark,
            surfaceContainer = CardDark,
            surfaceContainerHigh = FieldBgDark,
            surfaceContainerHighest = MenuBgDark,
        )
    } else {
        val onAccent = if (accent == AccentColor.GRAPE) CardLight else Color(0xFF100903)
        lightColorScheme(
            primary = primary,
            onPrimary = onAccent,
            primaryContainer = tint,
            onPrimaryContainer = colors.sayText,
            inversePrimary = accent.primary(dark = true),
            secondary = primary,
            onSecondary = onAccent,
            secondaryContainer = tint,
            onSecondaryContainer = colors.sayText,
            tertiary = primary,
            onTertiary = onAccent,
            tertiaryContainer = tint,
            onTertiaryContainer = colors.sayText,
            background = PageBgLight,
            onBackground = TextPrimaryLight,
            surface = CardLight,
            onSurface = TextPrimaryLight,
            surfaceVariant = FieldBgLight,
            onSurfaceVariant = TextSecondaryLight,
            inverseSurface = MenuBgDark,
            inverseOnSurface = TextPrimaryDark,
            error = DangerRed,
            onError = CardLight,
            errorContainer = lerp(PageBgLight, DangerRed, 0.12f),
            onErrorContainer = DangerRed,
            outline = OutlineLight,
            outlineVariant = DividerLight,
            surfaceBright = CardLight,
            surfaceDim = OutlineLight,
            surfaceContainerLowest = CardLight,
            surfaceContainerLow = SettingsBgLight,
            surfaceContainer = SettingsBgLight,
            surfaceContainerHigh = FieldBgLight,
            surfaceContainerHighest = OutlineLight,
        )
    }
}

/**
 * @param accent 主题色（设置页「个性化 → 主题色」）。只影响品牌色那一族，
 *   页面底色与功能色不动 —— 见 [AccentColor]。
 * @param fontScale 全局字号倍率（设置页「字体大小」）。
 *
 * 用 `LocalDensity.fontScale` 实现，而不是逐个改 `TextStyle`：
 * `sp` 换算受影响、`dp` 布局不受影响 —— 正是"只调字号"的语义，
 * 且对 `MarkdownBodyStyle`、`CodeTextStyle` 这些散落的样式一并生效，
 * 不会漏改。
 */
@Composable
fun SimpleChatTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accent: AccentColor = AccentColor.Default,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colors = remember(dark, accent) { chatColors(dark, accent) }
    val scheme = remember(dark, accent) { staticScheme(dark, accent, colors) }

    val baseDensity = LocalDensity.current
    val effectiveDensity = remember(baseDensity, fontScale) {
        Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * fontScale,
        )
    }

    CompositionLocalProvider(
        LocalMotionEnabled providesComputed { ProcessMotion.enabled },
        LocalChatColors provides colors,
        LocalContentColor provides scheme.onSurface,
        LocalIsDarkTheme provides dark,
        LocalDensity provides effectiveDensity,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = SimpleChatTypography,
            content = { ProvideFormulaRendering(content) },
        )
    }
}
