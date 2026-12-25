package com.simplechat.app.dev

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import com.simplechat.app.BuildConfig
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.settings.*
import com.simplechat.app.ui.theme.ApplySystemBarAppearance
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

private enum class Scene(val zh: String, val en: String, val icon: ImageVector, val hint: String, val englishHint: String) {
    DAY("每日目标与奖励", "Daily goals", AppIcons.ListChecks, "模拟打卡、超时和凌晨换日", "Check in, expire a goal or cross 03:00"),
    STICKER("聊天表情与手账", "Stickers & journal", AppIcons.Sticker, "调整姿势、切换方案，查看右侧贴图", "Try a pose, template or journal entry"),
    LIBRARY("自制表情管理", "Sticker library", AppIcons.StackedImages, "添加样图，长按保存或移入分组", "Add a sample, long-press to save or move"),
    CHARACTER("角色试画与替换", "Character preview", AppIcons.Brush, "试画、报价、中断与续画", "Preview, estimate, interrupt and resume"),
    MODELS("站点与模型推荐", "Sites & models", AppIcons.Sliders, "生图、朗读、向量和周刊封面", "Images, speech, embeddings and covers"),
}

@Composable
internal fun wording(zh: String, en: String) = if (LocalConfiguration.current.locales[0].language == "zh") zh else en

@Composable
internal fun DemoCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun DemoHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Actions(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
internal fun Action(label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    CapsuleButton(label, onClick, Modifier.heightIn(min = 44.dp), selected = selected, enabled = enabled)
}

class DeveloperConsoleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var dark by rememberSaveable { mutableStateOf(false) }
            var large by rememberSaveable { mutableStateOf(false) }
            var english by rememberSaveable { mutableStateOf(false) }
            var page by rememberSaveable { mutableStateOf<Scene?>(null) }
            val context = remember(english, LocalConfiguration.current) {
                LocaleHelper.activityContext(this, if (english) AppLanguage.EN else AppLanguage.ZH)
            }
            BackHandler(page != null) { page = null }
            CompositionLocalProvider(
                LocalContext provides context,
                LocalConfiguration provides context.resources.configuration,
                LocalResources provides context.resources,
            ) {
                SimpleChatTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, fontScale = if (large) 1.3f else 1f) {
                    ApplySystemBarAppearance()
                    val scene = page
                    Column(Modifier.fillMaxSize().paper().navigationBarsPadding().imePadding(),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val title = scene?.let { wording(it.zh, it.en) } ?: wording("开发者控制台", "Dev console")
                        SettingsTopBar(title, onBack = { if (scene == null) finish() else page = null })
                        key(scene) {
                            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 30.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (scene == null) {
                                    DemoCard {
                                        Text("Fu chat · " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.titleSmall)
                                        DemoHint(wording("离线演示，不会调用模型或修改打卡记录。表情库与方案保存在本测试包内。",
                                            "Offline demos. No model calls or real check-ins. Sticker library and templates persist in this test app."))
                                        Actions {
                                            Action(wording("夜间", "Dark"), dark) { dark = !dark }
                                            Action(wording("大字", "Large text"), large) { large = !large }
                                            Action(if (english) "中文" else "English") { english = !english }
                                        }
                                    }
                                    SettingsCard {
                                        Scene.entries.forEachIndexed { index, item ->
                                            if (index > 0) RowDivider()
                                            SettingsNavRow(item.icon, wording(item.zh, item.en), null,
                                                onClick = { page = item }, hint = wording(item.hint, item.englishHint))
                                        }
                                    }
                                } else when (scene) {
                                    Scene.DAY -> CheckInDemo()
                                    Scene.STICKER -> StickerDemo()
                                    Scene.LIBRARY -> LibraryDemo()
                                    Scene.CHARACTER -> CharacterDemo()
                                    Scene.MODELS -> ModelDemo()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
