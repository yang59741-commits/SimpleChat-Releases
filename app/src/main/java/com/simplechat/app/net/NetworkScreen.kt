package com.simplechat.app.net

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.LaunchedEffect
import com.simplechat.app.App
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.userMessage
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Request

private const val ModeDirect = "DIRECT"
private const val ModeSystem = "SYSTEM"

internal fun StoredSettings.chatGatewayProbeUrl(): String =
    activeProfile?.effectiveBaseUrl ?: baseUrl.ifBlank {
        ProviderKind.entries.firstOrNull { it.name == providerId }?.defaultBaseUrl.orEmpty()
    }

internal fun chatGatewayProbeRequest(url: String, allowLanHttp: Boolean = false): Request {
    if (url.isBlank()) throw AppTextException(R.string.net_test_gateway_missing_url)
    return Request.Builder().url(chatBaseUrl(url, allowLanHttp)).head().build()
}

/** 一项服务：显示名、当前取值、怎样写回。顺序即页面上的顺序。 */
private class RouteRow(
    val key: String,
    val label: Int,
    val read: (NetworkPreferences) -> String,
    val write: (NetworkPreferences, String) -> NetworkPreferences,
)

private val RouteRows = listOf(
    RouteRow("chat", R.string.network_chat, { it.chat }) { p, m -> p.copy(chat = m) },
    RouteRow("search", R.string.net_search_route, { it.search }) { p, m -> p.copy(search = m) },
    RouteRow("vision", R.string.network_vision, { it.vision }) { p, m -> p.copy(vision = m) },
    RouteRow("embedding", R.string.network_embedding, { it.embedding }) { p, m -> p.copy(embedding = m) },
    RouteRow("image", R.string.network_image, { it.image }) { p, m -> p.copy(image = m) },
    RouteRow("asr", R.string.network_asr, { it.asr }) { p, m -> p.copy(asr = m) },
    RouteRow("tts", R.string.network_tts, { it.tts }) { p, m -> p.copy(tts = m) },
)

/**
 * 网络连接：每项服务单独选「直连」或「跟随系统」。
 *
 * 以前是全屏 Material 弹窗 + 一排 FilterChip + 底部「保存」。现在和「外观」「语言」同一个手势：
 * 行上显示当前方式，点开菜单二选一，**选完即生效**（对之后发起的请求）——
 * 只有两个选项、随时能改回来，多一步保存只会让人忘了点。
 *
 * 写入期间先显示新值（乐观更新）；写失败退回存储里的旧值并提示。
 * 连续快速切换也安全：[NetworkRouting.save] 内部按顺序排队，最后一次选择最后落盘。
 */
@Composable
fun NetworkPage() {
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val stored by NetworkRouting.flow.collectAsState(initial = null)

    var pending by remember { mutableStateOf<NetworkPreferences?>(null) }
    var failed by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    val current = pending ?: stored
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = (context.applicationContext as App).container
    var status by remember { mutableStateOf("") }
    val gateway by remember(container) {
        container.settingsStore.flow.map { it.chatGatewayProbeUrl() }
    }.collectAsState(initial = null)
    // 路由或地址切换后，旧请求即使晚到也只能写入旧状态。
    var testResult by remember(current?.chat, gateway) { mutableStateOf<String?>(null) }
    var testing by remember(current?.chat, gateway) { mutableStateOf(false) }
    fun updateStatus() {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val active = manager.getNetworkCapabilities(manager.activeNetwork)
        val physical = manager.allNetworks.any { network ->
            manager.getNetworkCapabilities(network)?.let { c -> c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN) } == true
        }
        val flags = listOf(physical, active?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true,
            active?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
        val words = flags.map { resources.getString(if (it) R.string.net_yes else R.string.net_no) }
        status = resources.getString(R.string.net_diagnostics_detail, words[0], words[1], words[2])
    }
    LaunchedEffect(current) { updateStatus() }

    fun choose(next: NetworkPreferences) {
        if (next == current) return
        pending = next
        failed = false
        scope.launch {
            try {
                NetworkRouting.save(next)
                if (pending === next) failed = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (pending === next) failed = true
            } finally {
                // 只有「最后一次选择」结束时才撤掉乐观值；之后显示的就是存储里的真值
                if (pending === next) pending = null
            }
        }
    }

    val directLabel = stringResource(R.string.network_direct)
    val systemLabel = stringResource(R.string.network_system)

    SettingsSectionLabel(text = stringResource(R.string.net_diagnostics))
    SettingsCard {
        if (status.isNotBlank()) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
            RowDivider(inset = 16.dp)
        }
        SettingsActionRow(
            label = stringResource(if (testing) R.string.net_gateway_testing else R.string.net_test_route),
            hint = testResult.takeUnless { testing },
            collapseLongHint = false,
            enabled = !testing && pending == null && stored != null && gateway != null,
            onClick = {
                val target = gateway ?: return@SettingsActionRow
                if (testing || pending != null || stored == null) return@SettingsActionRow
                testing = true
                scope.launch {
                    try {
                        updateStatus()
                        val code = withContext(Dispatchers.IO) {
                            val request = chatGatewayProbeRequest(target, current?.allowLanHttp == true)
                            NetworkRouting.chatClient(container.httpClient, request).newBuilder()
                                .followRedirects(false)
                                .callTimeout(15, TimeUnit.SECONDS)
                                .build()
                                .newCall(request).execute().use { it.code }
                        }
                        testResult = resources.getString(R.string.net_test_gateway_response, code)
                    } catch (e: CancellationException) { throw e }
                    catch (e: IOException) { testResult = e.networkText() }
                    catch (e: Exception) { testResult = e.userMessage() }
                    finally { testing = false }
                }
            },
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.net_all_direct),
            hint = null,
            onClick = { current?.let { choose(RouteRows.fold(it) { prefs, row -> row.write(prefs, ModeDirect) }) } },
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.net_all_system),
            hint = null,
            onClick = { current?.let { choose(RouteRows.fold(it) { prefs, row -> row.write(prefs, ModeSystem) }) } },
        )
    }
    SettingsSectionLabel(
        modifier = Modifier.guideAnchor(GuideTarget.NetworkRoutes),
        text = stringResource(R.string.network_group_services),
        help = stringResource(R.string.network_intro),
    )

    SettingsCard {
        RouteRows.forEachIndexed { index, row ->
            if (index > 0) RowDivider(inset = 16.dp)
            val mode = current?.let(row.read)
            Box {
                SettingsNavRow(
                    icon = null,
                    label = stringResource(row.label),
                    value = when (mode) {
                        ModeDirect -> directLabel
                        ModeSystem -> systemLabel
                        else -> null
                    },
                    onClick = { if (current != null) menuFor = row.key },
                )
                AppMenu(
                    expanded = menuFor == row.key,
                    onDismissRequest = { menuFor = null },
                ) {
                    listOf(ModeDirect to directLabel, ModeSystem to systemLabel).forEach { (option, label) ->
                        AppMenuItem(
                            label = label,
                            selected = option == mode,
                            onClick = {
                                menuFor = null
                                current?.let { choose(row.write(it, option)) }
                            },
                        )
                    }
                }
            }
        }
    }

    if (failed) {
        SettingsFootnote(
            text = stringResource(R.string.network_save_failed),
            color = colors.dangerText,
        )
    }

    // ── 两种方式各是什么意思：图例，不可点 ──
    SettingsSectionLabel(
        text = stringResource(R.string.network_group_modes),
        help = stringResource(R.string.network_footer),
    )

    SettingsCard {
        ModeLegend(title = directLabel, body = stringResource(R.string.network_direct_desc))
        RowDivider(inset = 16.dp)
        ModeLegend(title = systemLabel, body = stringResource(R.string.network_system_desc))
    }
}

@Composable
private fun ModeLegend(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
