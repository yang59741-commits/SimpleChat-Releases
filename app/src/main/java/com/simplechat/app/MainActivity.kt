package com.simplechat.app

import android.content.res.Configuration
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import java.util.concurrent.atomic.AtomicBoolean
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.medication.MedicationLaunch
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.memory.MemoryReminderScheduler
import com.simplechat.app.notes.StickyNoteReminderLaunch
import com.simplechat.app.notes.StickyNoteReminderScheduler
import com.simplechat.app.system.ExternalShare
import com.simplechat.app.system.LiveNavigationTarget
import com.simplechat.app.system.LiveUpdates
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.ui.RootScreen
import com.simplechat.app.ui.common.ProvideAssistantProfile
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ApplySystemBarAppearance
import com.simplechat.app.ui.theme.PageBgDark
import com.simplechat.app.ui.theme.PageBgLight
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.zine.ZineScheduler
import kotlinx.coroutines.launch

@Immutable
private data class AppRootConfig(
    val languageId: String,
    val themeModeId: String,
    val coldStartAnimation: Boolean,
    val splashBirthday: SplashBirthday?,
    val accentColorId: String,
    val followSystemFont: Boolean,
    val fontScale: Float,
    val assistantName: String,
    val assistantAvatarVersion: Long,
)

private fun StoredSettings.toAppRootConfig() = AppRootConfig(
    languageId = languageId,
    themeModeId = themeModeId,
    coldStartAnimation = coldStartAnimation,
    splashBirthday = splashBirthday,
    accentColorId = accentColorId,
    followSystemFont = followSystemFont,
    fontScale = fontScale,
    assistantName = assistantName,
    assistantAvatarVersion = assistantAvatarVersion,
)

class MainActivity : ComponentActivity() {

    private companion object {
        val firstActivityInProcess = AtomicBoolean(true)
    }

    private var showSplash by mutableStateOf(false)
    private var shareProgress by mutableStateOf<Pair<Int, Int>?>(null)
    private var shareImportJob: kotlinx.coroutines.Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        val launchStartMs = SystemClock.elapsedRealtime()
        val container = (application as App).container
        val settingsStore = container.settingsStore
        val medicationStore = container.medicationStore
        val privacyFlow = medicationStore.flow.map { it.privacyEnabled }.distinctUntilChanged()
        val initialConfig = settingsStore.currentOrNull()?.toAppRootConfig()
        if (initialConfig != null) {
            LocaleHelper.onLanguageChanged(AppLanguage.fromId(initialConfig.languageId))
        }
        val settingsLoaded = AtomicBoolean(initialConfig != null)
        // 等首帧配置（明暗主题 / 语言 / 助手信息）读出后再卸下系统启动幕，避免冷启动首帧主题色跳变；设 250ms 硬上限防卡死。
        splashScreen.setKeepOnScreenCondition {
            !settingsLoaded.get() && (SystemClock.elapsedRealtime() - launchStartMs) < 250L
        }
        super.onCreate(savedInstanceState)
        val launchDark = when (initialConfig?.themeModeId ?: settingsStore.launchThemeModeId()) {
            ThemeMode.LIGHT.name -> false
            ThemeMode.DARK.name -> true
            else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
        val launchPaper = if (launchDark) PageBgDark else PageBgLight
        window.setBackgroundDrawable(ColorDrawable(launchPaper.toArgb()))
        enableEdgeToEdge()

        // 系统重建后保留原有导航，只在首次创建时消费启动 intent。
        val consumedExternal = if (savedInstanceState == null) consumeLaunchIntents(intent) else false
        // 恢复页面或从通知 / 分享 / 划词进入也用掉本进程的首次开屏机会。
        showSplash = firstActivityInProcess.getAndSet(false) &&
            savedInstanceState == null && !consumedExternal &&
            medicationLaunch.value == null && liveNavigation.value == null &&
            incomingShare.value == null && openZineIssueId.value == null &&
            memoryCheckIn.value == null && stickyNoteReminder.value == null

        val rootConfigFlow = settingsStore.flow
            .map { it.toAppRootConfig() }
            .distinctUntilChanged()
            .onEach {
                if (!it.coldStartAnimation) showSplash = false
                settingsLoaded.set(true)
                LocaleHelper.onLanguageChanged(AppLanguage.fromId(it.languageId))
            }

        setContent {
            val storedConfig by rootConfigFlow.collectAsStateWithLifecycle(
                initialValue = initialConfig,
            )
            // 隐私状态尚未读出时保留启动底色，不能先用未保护状态绘制一帧。
            val privateCheckIn = privacyFlow.collectAsStateWithLifecycle(
                initialValue = medicationStore.currentPrivacyOrNull(),
            ).value
            val current = storedConfig

            // 冷启首帧配置尚在 IO 读取（通常数毫秒且在系统启动幕掩护内）：仅画纸底，避免 RootScreen 按默认态白组合一遍。
            if (current == null || privateCheckIn == null) {
                Box(Modifier.fillMaxSize().background(launchPaper))
                return@setContent
            }

            val language = AppLanguage.fromId(current.languageId)
            val deviceConfig = LocalConfiguration.current
            val systemFontScale = deviceConfig.fontScale.coerceAtLeast(0.01f)
            val localized = remember(language, deviceConfig) { LocaleHelper.activityContext(this, language) }
            val configuration = remember(localized, deviceConfig) { Configuration(localized.resources.configuration) }

            val themeMode = runCatching {
                ThemeMode.valueOf(current.themeModeId)
            }.getOrDefault(ThemeMode.SYSTEM)

            // 存的是枚举名；认不出来（V3 之前的旧主题色、被改坏的值）就回落到默认的柿子橙
            val accent = AccentColor.fromId(current.accentColorId)

            // 跟随系统时交给系统（倍率传 1 即"原样"）；不跟随时用用户值**替换**系统倍率，
            // 所以要先除掉系统那一层，否则会和系统设置相乘。
            val fontScale = if (current.followSystemFont) 1f else current.fontScale / systemFontScale

            val profileSettings = remember(current.assistantName, current.assistantAvatarVersion) {
                StoredSettings(
                    assistantName = current.assistantName,
                    assistantAvatarVersion = current.assistantAvatarVersion,
                )
            }

            CompositionLocalProvider(
                LocalContext provides localized,
                LocalMedicationPrivacy provides privateCheckIn,
                LocalConfiguration provides configuration,
                LocalResources provides localized.resources,
            ) {
                SimpleChatTheme(
                    themeMode = themeMode,
                    accent = accent,
                    fontScale = fontScale,
                ) {
                    ApplySystemBarAppearance()
                    ProvideAssistantProfile(profileSettings) {
                        RootScreen(
                            medicationLaunch = medicationLaunch.value,
                            onMedicationLaunchHandled = { medicationLaunch.value = null },
                            liveNavigation = liveNavigation.value,
                            onLiveNavigationHandled = { liveNavigation.value = null },
                            incomingShare = incomingShare.value,
                            onIncomingShareHandled = { incomingShare.value = null },
                            openZineIssueId = openZineIssueId.value,
                            onOpenZineIssueHandled = { openZineIssueId.value = null },
                            memoryCheckIn = memoryCheckIn.value,
                            onMemoryCheckInHandled = { memoryCheckIn.value = null },
                            stickyNoteReminder = stickyNoteReminder.value,
                            onStickyNoteReminderHandled = { stickyNoteReminder.value = null },
                            showSplash = showSplash && current.coldStartAnimation,
                            splashBirthday = current.splashBirthday,
                            onSplashFinished = { showSplash = false },
                        )
                        shareProgress?.let { (currentItem, total) ->
                            androidx.compose.material3.AlertDialog(onDismissRequest = { shareImportJob?.cancel() },
                                text = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.share_item_progress, currentItem, total)) },
                                confirmButton = { androidx.compose.material3.TextButton(onClick = { shareImportJob?.cancel() }) {
                                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.action_cancel))
                                } })
                        }
                    }
                }
            }
        }
    }

    /** 点打卡提醒通知进来 → 直达打卡页（可能还要直接拉起相机）。App 已在前台时走 [onNewIntent]。 */
    private val medicationLaunch = mutableStateOf<MedicationLaunch?>(null)

    /** 点实时更新 / 超级岛 / 语音通话通知进来 → 直达对应会话或通话页。 */
    private val liveNavigation = mutableStateOf<LiveNavigationTarget?>(null)

    /** 从其他应用分享或系统划词菜单传入的已就绪内容。 */
    private val incomingShare = mutableStateOf<PreparedExternalShare?>(null)

    /** 点每周手账周刊通知进来 → 直达对应一期阅读器。 */
    private val openZineIssueId = mutableStateOf<String?>(null)

    /** 点主动记忆轻触达通知进来 → 切到聊天页并展示温情问候入口。 */
    private val memoryCheckIn = mutableStateOf<MemoryCheckInLaunch?>(null)

    /** 点便签截止提醒 / 灵动岛通知进来 → 直接弹出便签截止弹窗。 */
    private val stickyNoteReminder = mutableStateOf<StickyNoteReminderLaunch?>(null)

    override fun onPause() {
        showSplash = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntents(intent, newIntent = true)
    }

    private fun consumeLaunchIntents(intent: Intent?, newIntent: Boolean = false): Boolean {
        var handled = false
        MedicationReminder.consumeLaunch(intent)?.let {
            showSplash = false
            medicationLaunch.value = it
            handled = true
        }
        LiveUpdates.consumeNavigation(intent)?.let {
            showSplash = false
            liveNavigation.value = it
            handled = true
        }
        ZineScheduler.consumeOpenIssueId(intent)?.let {
            showSplash = false
            openZineIssueId.value = it
            handled = true
        }
        MemoryReminderScheduler.consumeLaunch(intent)?.let {
            showSplash = false
            memoryCheckIn.value = it
            handled = true
        }
        StickyNoteReminderScheduler.consumeLaunch(intent)?.let {
            showSplash = false
            stickyNoteReminder.value = it
            handled = true
        }
        val canReadStream = ExternalShare.readGrantFor(this, intent, newIntent)
        ExternalShare.consumeIntent(intent)?.let { request ->
            showSplash = false
            handled = true
            // 趁 Activity 持有的外部 URI 临时读权限仍有效，立即在后台解码图片与文档。
            val previous = shareImportJob
            shareImportJob = lifecycleScope.launch {
                previous?.cancel()
                previous?.join()
                try {
                    val prepared = ExternalShare.prepare(this@MainActivity, request, canReadStream) { index, total ->
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { shareProgress = index to total }
                    }
                    if (!prepared.isEmpty || prepared.notes.isNotEmpty()) incomingShare.value = prepared
                } finally {
                    shareProgress = null
                }
            }
        }
        return handled
    }
}
