package com.simplechat.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.primary

@Composable
internal fun AboutPage() {
    SettingsSectionLabel(stringResource(R.string.about_version))

    SettingsCard(Modifier.guideAnchor(GuideTarget.AboutVersion)) {
        InfoRow(label = stringResource(R.string.about_version), value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_package), value = BuildConfig.APPLICATION_ID)
    }

    if (BuildConfig.DEBUG) {
        val context = LocalContext.current
        val console = remember(context) {
            Intent().setClassName(context, "com.simplechat.app.dev.DeveloperConsoleActivity")
        }
        remember(console) { console.resolveActivityInfo(context.packageManager, 0) }?.let { info ->
            Spacer(Modifier.size(8.dp))
            SettingsCard {
                SettingsNavRow(
                    icon = AppIcons.Sliders,
                    label = stringResource(info.labelRes),
                    value = null,
                    onClick = { context.startActivity(console) },
                )
            }
        }
    } else {
        Spacer(Modifier.size(8.dp))
        AppUpdateRow()
    }

    /*
     * 项目地址单独一组，不与上面的版本信息混排：
     * 这一行点开上游项目仓库。
     */
    SettingsSectionLabel(stringResource(R.string.about_project), modifier = Modifier.guideAnchor(GuideTarget.AboutProject))

    SettingsCard {
        LinkRow(
            label = stringResource(R.string.about_project_url),
            value = ProjectUrl,
            url = ProjectUrl,
        )
    }

    SettingsSectionLabel(stringResource(R.string.about_licenses), modifier = Modifier.guideAnchor(GuideTarget.AboutLicense))

    SettingsCard {
        InfoRow(label = stringResource(R.string.about_icon), value = "Lucide (ISC)")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_libs_net), value = "OkHttp · kotlinx.serialization")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_libs_storage), value = "Room · DataStore · Jetpack Compose")
        RowDivider(inset = 16.dp)
        InfoRow(label = "Markdown", value = "multiplatform-markdown-renderer (Apache-2.0)")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_libs_parsing), value = "JetBrains markdown · Highlights")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_libs_crypto), value = "Android Keystore (AES-256-GCM)")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_libs_math), value = "latex-renderer (MIT)")
        RowDivider(inset = 16.dp)
        InfoRow(label = stringResource(R.string.about_libs_diagram), value = "Mermaid (MIT)")
        RowDivider(inset = 16.dp)
        InfoRow(label = "DeepSeek Chat Demo", value = "MIT")
        RowDivider(inset = 16.dp)
        InfoRow(label = "Simple-Agent", value = "MIT")
    }

    Spacer(Modifier.size(16.dp))

    Text(
        text = stringResource(R.string.about_ai_disclaimer),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

/**
 * 仓库地址。写成常量而不是资源：它是**代码里的一个事实**，不随界面语言变，
 * 也不该被翻译（翻成别的语言反而点不开）。改仓库时只改这一处。
 */
private const val ProjectUrl = "https://github.com/Pokanshuu/Simple-Chat"

/**
 * 可点击的信息行 —— 样式与 [InfoRow] 一致，只是值用主色、整行可点。
 *
 * 用系统的 `ACTION_VIEW` 交给浏览器：应用内 WebView 打开 GitHub 只会带来
 * 一个返回键更别扭的界面，而"在浏览器里打开"也符合用户对这个动作的预期。
 */
@Composable
private fun LinkRow(label: String, value: String, url: String) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                // 没有浏览器时不要崩：提示一句就够了
                runCatching { context.startActivity(intent) }
            }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 只读信息行。 */
@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(16.dp))
        /*
         * 值这一列**必须撑满剩余宽度**（`weight(1f)` 默认 `fill = true`），
         * 否则它只按自然宽度排版，右边缘随文字长短飘 ——
         * 短值停在半路，看起来就像"有的左对齐有的右对齐"。
         *
         * 撑满之后 `TextAlign.End` 才真的把每个值的右边缘对到卡片同一条线上。
         */
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}
