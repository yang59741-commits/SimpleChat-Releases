package com.simplechat.app

import android.content.res.Configuration
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import java.util.concurrent.atomic.AtomicBoolean
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.flow.onEach
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.checkin.CheckInLaunch
import com.simplechat.app.checkin.CheckInReminder
import com.simplechat.app.ui.RootScreen
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ApplySystemBarAppearance
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

class MainActivity : ComponentActivity() {

    private companion object {
        val firstActivityInProcess = AtomicBoolean(true)
    }

    private var showSplash by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        val launchStartMs = SystemClock.elapsedRealtime()
        val settingsLoaded = AtomicBoolean(false)
        // 等首帧配置（明暗主题 / 语言 / 助手信息）读出后再卸下系统启动幕，避免冷启动首帧主题色跳变；设 250ms 硬上限防卡死。
        splashScreen.setKeepOnScreenCondition {
            !settingsLoaded.get() && (SystemClock.elapsedRealtime() - launchStartMs) < 250L
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 系统重建后保留原有导航，只在首次创建时消费启动 intent。
        if (savedInstanceState == null) consumeCheckInIntent(intent)
        // 恢复页面或从通知进入也用掉本进程的首次机会。
        showSplash = firstActivityInProcess.getAndSet(false) &&
            savedInstanceState == null && checkInLaunch.value == null

        val settingsStore = (application as App).container.settingsStore
        val settings = settingsStore.flow.onEach {
            settingsLoaded.set(true)
            LocaleHelper.onLanguageChanged(AppLanguage.fromId(it.languageId))
        }

        setContent {
            val stored by settings.collectAsStateWithLifecycle(
                initialValue = null,
            )

            val current = stored

            val language = current?.let { AppLanguage.fromId(it.languageId) } ?: LocaleHelper.currentLanguage(this)
            val deviceConfig = LocalConfiguration.current
            val systemFontScale = deviceConfig.fontScale.coerceAtLeast(0.01f)
            val localized = remember(language, deviceConfig) { LocaleHelper.activityContext(this, language) }
            val configuration = remember(localized, deviceConfig) { Configuration(localized.resources.configuration) }

            val themeMode = runCatching {
                ThemeMode.valueOf(current?.themeModeId ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM)

            // 存的是枚举名；认不出来（V3 之前的旧主题色、被改坏的值）就回落到默认的柿子橙
            val accent = AccentColor.fromId(current?.accentColorId)

            // 跟随系统时交给系统（倍率传 1 即"原样"）；不跟随时用用户值**替换**系统倍率，
            // 所以要先除掉系统那一层，否则会和系统设置相乘。
            val fontScale = when {
                current == null -> 1f
                current.followSystemFont -> 1f
                else -> current.fontScale / systemFontScale
            }

            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides configuration,
                LocalResources provides localized.resources,
            ) {
                SimpleChatTheme(
                    themeMode = themeMode,
                    accent = accent,
                    fontScale = fontScale,
                ) {
                    ApplySystemBarAppearance()
                    RootScreen(
                        checkInLaunch = checkInLaunch.value,
                        onCheckInLaunchHandled = { checkInLaunch.value = null },
                        showSplash = showSplash,
                        onSplashFinished = { showSplash = false },
                    )
                }
            }
        }
    }

    /** 点打卡提醒通知进来 → 直达打卡页（可能还要直接拉起相机）。App 已在前台时走 [onNewIntent]。 */
    private val checkInLaunch = mutableStateOf<CheckInLaunch?>(null)

    override fun onPause() {
        showSplash = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeCheckInIntent(intent)
    }

    private fun consumeCheckInIntent(intent: Intent?) {
        CheckInReminder.consumeLaunch(intent)?.let {
            showSplash = false
            checkInLaunch.value = it
        }
    }
}
