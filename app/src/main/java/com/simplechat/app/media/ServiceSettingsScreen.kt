package com.simplechat.app.media

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ProviderProfiles
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.deepSeekSearchKeys
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.WebSearchApi
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSlider
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.PrimaryPillButton
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.settingHighlight
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.settings.maskKey
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import com.simplechat.app.zine.ZineCoverModelSettings
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SeedreamPro = "doubao-seedream-5-0-pro-260628"

/** 语速：服务端接受的区间，以及滑动时吸附的步长（逐 1 调没有意义，也很难停准）。 */
private val SpeechRateRange = -50f..100f
private const val SpeechRateStep = 5

/** 正在编辑的那一项：弹窗标题、初值、占位、是否密钥，以及怎样写回草稿。 */
private class FieldEdit(
    val title: String,
    val initial: String,
    val placeholder: String,
    val secret: Boolean,
    val presets: List<Pair<String, String>> = emptyList(),
    val apply: (MediaConfig, String) -> MediaConfig,
)

/**
 * 模型与密钥：主聊天 + 图像生成 / 语音识别 / 图像识别 / 朗读的统一配置。
 *
 * 以前是一个全屏 Material 弹窗，十几个描边输入框一字排开。现在和「API 配置」同一套写法：
 * 按服务分组的卡片，每行显示当前值（密钥只露首尾），点开单独编辑。
 *
 * **草稿制**：编辑和导入只改草稿，主聊天字段编辑打开页面时的连接。
 * 所以有未保存的修改时，返回会先确认 —— 左上角返回同样经过这里（见 SettingsScreen 的顶栏）。
 */
@Composable
fun ServicesPage(
    onLeave: () -> Unit,
    onOpenVoice: () -> Unit,
    openImport: Boolean = false,
    onImportOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = LocalChatColors.current
    val store = remember { (context.applicationContext as App).container.mediaConfigStore }
    val settingsStore = remember { (context.applicationContext as App).container.settingsStore }
    val semanticIndexer = remember { (context.applicationContext as App).container.semanticIndexer }
    val cachedVectors by semanticIndexer.cachedCount.collectAsState()
    val indexStatus by semanticIndexer.status.collectAsState()
    var confirmVectorClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    var saved by remember { mutableStateOf(MediaConfig()) }
    var draft by remember { mutableStateOf(MediaConfig()) }
    var loaded by remember { mutableStateOf(false) }
    var recoverUnreadable by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var embeddingSyncBusy by remember { mutableStateOf(false) }
    var embeddingSyncNotice by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<FieldEdit?>(null) }
    var leaveForVoice by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var ttsDetailsExpanded by rememberSaveable { mutableStateOf(false) }
    var callSettingsExpanded by rememberSaveable { mutableStateOf(false) }
    var chatProfileId by remember { mutableStateOf("") }
    var chatProfileName by remember { mutableStateOf("") }
    var storedSettings by remember { mutableStateOf<StoredSettings?>(null) }
    var chatProvider by remember { mutableStateOf(ProviderKind.DEEPSEEK) }
    var chatStyle by remember { mutableStateOf("AUTO") }
    var officialSearchAvailable by remember { mutableStateOf(false) }

    val dirty = loaded && draft != saved
    val failedText = stringResource(R.string.services_failed)
    val failedIoText = stringResource(R.string.services_failed_io)
    val loadFailedText = stringResource(R.string.services_load_failed)
    val importedText = stringResource(R.string.services_imported)
    val savedText = stringResource(R.string.services_saved)

    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // 校验类错误（格式、缺模型）带着可读的原因；其余多半是文件或存储问题
                notice = when (error) {
                    is AppTextException -> error.text.resolve()
                    is IllegalStateException, is IllegalArgumentException -> error.message ?: failedText
                    else -> failedIoText
                }
                noticeError = true
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(store) {
        busy = true
        try {
            val connection = settingsStore.flow.first()
            storedSettings = connection
            chatProfileId = connection.activeProfileId
            chatProfileName = connection.activeProfile?.name.orEmpty()
            val profile = connection.activeProfile ?: ProviderProfiles.legacy(connection).active
            chatProvider = profile.kind
            chatStyle = profile.apiStyleId
            officialSearchAvailable = connection.deepSeekSearchKeys().isNotEmpty()
            val media = try {
                store.flow.first()
            } catch (error: AppTextException) {
                recoverUnreadable = true
                throw error
            }
            val current = media.copy(monetwlCover = null, chatBaseUrl = connection.baseUrl,
                chatApiKey = connection.apiKey, chatModel = connection.modelId)
            saved = current
            draft = current
            semanticIndexer.refreshCachedCount()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 读不出来也让表单可用：用户可以重新导入或手动填写后覆盖保存
            notice = loadFailedText
            noticeError = true
        } finally {
            loaded = true
            busy = false
        }
    }

    val importConfig = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform {
            val text = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        check(output.size() + count <= 256 * 1024) { Res.get(R.string.services_file_too_large) }
                        output.write(buffer, 0, count)
                    }
                    output.toString(Charsets.UTF_8.name())
                } ?: error(Res.get(R.string.services_file_open_failed))
            }
            draft = store.importJson(text, draft)
            notice = importedText
            noticeError = false
        }
    }
    val exportTemplate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) perform {
            withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(store.redactedTemplate()) }
            }
        }
    }
    fun launchImport() {
        importConfig.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
    }
    LaunchedEffect(openImport, loaded, busy) {
        if (openImport && loaded && !busy) {
            onImportOpened()
            launchImport()
        }
    }

    /*
     * 有未保存的修改 → 返回先确认；保存进行中 → 返回直接吞掉。
     * 后者是防止保存写到一半页面被移出组合、协程随之取消，留下半截配置。
     */
    BackHandler(enabled = busy || dirty) {
        if (!busy) confirmLeave = true
    }

    // ── 配置文件 ──
    SettingsSectionLabel(
        text = stringResource(R.string.services_group_file),
        help = stringResource(R.string.services_intro),
    )

    SettingsCard {
        SettingsActionRow(
            settingKey = "media.import_config_json",
            label = stringResource(R.string.services_import),
            hint = stringResource(R.string.services_import_hint),
            enabled = loaded && !busy,
            onClick = { launchImport() },
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.sw_export_template),
            hint = null,
            enabled = loaded && !busy,
            onClick = { exportTemplate.launch("simplechat-services-template.json") },
        )
    }

    // ── 各项服务 ──
    val unset = stringResource(R.string.api_key_unset)
    val keyPlaceholder = stringResource(R.string.services_key_placeholder)
    val modelLabel = stringResource(R.string.label_model)
    val savedSites = remember(storedSettings) { storedSettings?.mediaSites().orEmpty() }
    val urlPresets = remember {
        listOf(
            "OpenAI" to OpenAiBase,
            "DashScope" to DashScopeBase,
            "Ark" to ArkImageBaseUrl,
        )
    }

    fun open(edit: FieldEdit) {
        if (!busy && loaded) editing = edit
    }

    @Composable
    fun UrlRow(value: String, placeholder: String, apply: (MediaConfig, String) -> MediaConfig) {
        val presets = remember(placeholder, urlPresets) {
            buildList {
                if (placeholder.startsWith("https://") && urlPresets.none { it.second == placeholder }) {
                    add("Default" to placeholder)
                }
                addAll(urlPresets)
            }
        }
        SettingsNavRow(
            icon = null,
            label = "Base URL",
            value = value.ifBlank { unset },
            onClick = { open(FieldEdit("Base URL", value, placeholder, secret = false, presets = presets, apply = apply)) },
        )
    }

    @Composable
    fun KeyRow(value: String, label: String = "API Key", apply: (MediaConfig, String) -> MediaConfig) {
        SettingsNavRow(
            icon = null,
            label = label,
            value = if (value.isBlank()) unset else maskKey(value),
            onClick = { open(FieldEdit(label, value, keyPlaceholder, secret = true, apply = apply)) },
        )
    }

    @Composable
    fun TextRow(label: String, value: String, placeholder: String, apply: (MediaConfig, String) -> MediaConfig) {
        SettingsNavRow(
            icon = null,
            label = label,
            value = value.ifBlank { unset },
            onClick = { open(FieldEdit(label, value, placeholder, secret = false, apply = apply)) },
        )
    }

    val highlight = com.simplechat.app.ui.settings.LocalSettingsHighlight.current.orEmpty()
    val services = (context.applicationContext as App).container
    val editable = loaded && !busy
    @Composable
    fun SiteRow(service: MediaService, url: String) {
        ServiceSiteRow(service, url, savedSites, editable) { address ->
            draft = draft.withServiceBaseUrl(service, address)
        }
    }

    @Composable
    fun ChatDirectoryRow(url: String, key: String, model: String) {
        RowDivider(inset = 16.dp)
        ServiceTestRow(
            draft = draft,
            label = stringResource(R.string.sw_test_endpoint),
            enabled = loaded && !busy,
            missing = if (url.isBlank() || (chatProvider.modelListNeedsAuth && key.isBlank())) stringResource(R.string.service_directory_missing) else null,
            perform = ::perform,
        ) {
            val base = MediaApi.secureUrl(url)
            val style = ApiStyle.resolve(chatProvider, chatStyle, base)
            val models = services.chatApi.fetchModelMetadata(base, key, style).getOrThrow().map { it.id }
            context.directoryTestResult(models, model)
        }
    }
    var voicePlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { voicePlayer?.release() } }
    SettingsSectionLabel(stringResource(R.string.services_group_chat), modifier = Modifier.guideAnchor(GuideTarget.ServicesChat))
    SettingsFootnote(chatProfileName)
    SettingsCard {
        UrlRow(draft.chatBaseUrl, "https://…") { c, v -> c.copy(chatBaseUrl = v) }
        RowDivider(inset = 16.dp)
        KeyRow(draft.chatApiKey) { c, v -> c.copy(chatApiKey = v) }
        RowDivider(inset = 16.dp)
        TextRow(modelLabel, draft.chatModel, "") { c, v -> c.copy(chatModel = v) }
        ChatDirectoryRow(draft.chatBaseUrl.ifBlank { chatProvider.defaultBaseUrl },
            draft.allChatApiKeys().firstOrNull().orEmpty(), draft.chatModel)
    }

    SettingsSectionLabel(
        settingKey = highlight.takeIf { it.startsWith("media.search") },
        text = stringResource(R.string.services_group_search),
        help = stringResource(R.string.services_search_hint),
    )
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CapsuleButton(
                text = stringResource(R.string.services_search_provider_tavily),
                selected = draft.searchProvider == WebSearchProvider.TAVILY,
                enabled = loaded && !busy,
                onClick = { draft = draft.withSearchProvider(WebSearchProvider.TAVILY) },
            )
            CapsuleButton(
                text = stringResource(R.string.services_search_provider_bocha),
                selected = draft.searchProvider == WebSearchProvider.BOCHA,
                enabled = loaded && !busy,
                onClick = { draft = draft.withSearchProvider(WebSearchProvider.BOCHA) },
            )
        }
        RowDivider(inset = 16.dp)
        var requestedSlots by rememberSaveable(draft.searchProvider) { mutableIntStateOf(1) }
        val slots = maxOf(requestedSlots, (draft.searchApiKeys.indexOfLast(String::isNotBlank) + 2).coerceAtLeast(1))
        repeat(slots.coerceAtMost(5)) { slot ->
            if (slot > 0) RowDivider(inset = 16.dp)
            val value = if (slot == 0) draft.searchApiKey else draft.searchApiKeys.getOrElse(slot - 1) { "" }
            KeyRow(value, stringResource(R.string.services_search_key_slot, slot + 1)) { c, v -> c.withSearchKey(slot, v) }
        }
        if (slots < 5) {
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = stringResource(R.string.sw_more_keys),
                hint = null,
                enabled = loaded && !busy,
                onClick = { requestedSlots = slots + 1 },
            )
        }
        RowDivider(inset = 16.dp)
        val selected = draft
        if (selected.searchApiKey.isNotBlank() || selected.searchApiKeys.any(String::isNotBlank)) {
            ServiceTestRow(
                draft = selected, label = stringResource(R.string.sw_test_search),
                hint = stringResource(R.string.services_search_test_hint),
                enabled = loaded && !busy, perform = ::perform,
            ) {
                val sources = WebSearchApi().search(selected.webSearchKeys(), "SimpleChat", selected.searchProvider)
                context.searchTestResult(selected.searchProvider, sources.size)
            }
            RowDivider(inset = 16.dp)
        }
        ServiceTestRow(
            draft = selected, label = stringResource(R.string.service_search_route),
            hint = stringResource(R.string.service_search_route_hint),
            missing = if (!selected.hasDedicatedSearchKeys && !officialSearchAvailable) stringResource(R.string.web_err_missing_key) else null,
            enabled = loaded && !busy, perform = ::perform,
        ) {
            val (source, results) = WebSearchApi().searchWithSource(selected, settingsStore.flow.first(), "SimpleChat")
            context.searchTestResult(source, results.size)
        }
    }

    SettingsSectionLabel(
        modifier = Modifier.guideAnchor(GuideTarget.ServicesImage),
        text = stringResource(R.string.services_group_image),
        help = stringResource(R.string.services_image_hint),
    )
    SettingsCard {
        // 从角色工坊进入时，定位到实际填写密钥的位置，避免只露出标题和上方的搜索密钥。
        Column(Modifier.settingHighlight(
            stringResource(R.string.services_group_image),
            highlight.takeIf { it.startsWith("media.image") },
        )) {
            SiteRow(MediaService.IMAGE, draft.imageBaseUrl)
            RowDivider(inset = 16.dp)
            KeyRow(draft.imageApiKey, stringResource(R.string.services_image_key_slot, 1)) { c, v -> c.copy(imageApiKey = v) }
            RowDivider(inset = 16.dp)
            KeyRow(draft.imageApiKey2, stringResource(R.string.services_image_key_slot, 2)) { c, v -> c.copy(imageApiKey2 = v) }
            RowDivider(inset = 16.dp)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.services_image_preferred_account),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.services_image_account_1),
                    selected = draft.imageActiveKeySlot != 1,
                    enabled = loaded && !busy,
                    onClick = { draft = draft.copy(imageActiveKeySlot = 0) },
                )
                CapsuleButton(
                    text = stringResource(R.string.services_image_account_2),
                    selected = draft.imageActiveKeySlot == 1,
                    enabled = loaded && !busy,
                    onClick = { draft = draft.copy(imageActiveKeySlot = 1) },
                )
            }
            val selectedBlankWithFallback = if (draft.imageActiveKeySlot == 1) {
                draft.imageApiKey2.isBlank() && draft.imageApiKey.isNotBlank()
            } else {
                draft.imageApiKey.isBlank() && draft.imageApiKey2.isNotBlank()
            }
            if (selectedBlankWithFallback) {
                Text(
                    text = stringResource(R.string.services_image_slot_fallback_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        RowDivider(inset = 16.dp)
        ServiceModelField(MediaService.IMAGE, services.mediaApi, draft.imageBaseUrl, draft.effectiveImageApiKey,
            draft.imageModel, editable) { draft = draft.copy(imageModel = it) }
        if (serviceBase(draft.imageBaseUrl, "image") == ArkImageBaseUrl) FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CapsuleButton(
                text = stringResource(R.string.services_image_model_latest),
                selected = draft.imageModel == Seedream55Model,
                enabled = loaded && !busy,
                onClick = { draft = draft.copy(imageModel = Seedream55Model) },
            )
            CapsuleButton(
                text = stringResource(R.string.services_image_model_pro),
                selected = draft.imageModel == SeedreamPro,
                enabled = loaded && !busy,
                onClick = { draft = draft.copy(imageModel = SeedreamPro) },
            )
        }
    }

    Spacer(Modifier.size(12.dp))
    SettingsCard {
        Column(Modifier.settingHighlight(stringResource(R.string.zine_cover_service_title),
            highlight.takeIf { it == "zine.cover_model" }).padding(horizontal = 16.dp, vertical = 12.dp)) {
            ZineCoverModelSettings(store, services.mediaApi, storedSettings, manageConnections = true, enabled = editable)
        }
    }

    SettingsSectionLabel(stringResource(R.string.services_group_asr), settingKey = highlight.takeIf { it.startsWith("media.asr") })
    SettingsCard {
        SettingsNavRow(
            icon = null,
            label = stringResource(R.string.asr_voice_settings),
            value = null,
            onClick = {
                if (dirty) {
                    leaveForVoice = true
                    confirmLeave = true
                } else onOpenVoice()
            },
        )
    }

    SettingsSectionLabel(stringResource(R.string.services_group_vision), settingKey = highlight.takeIf { it.startsWith("media.vision") })
    SettingsCard {
        SiteRow(MediaService.VISION, draft.visionBaseUrl)
        RowDivider(inset = 16.dp)
        KeyRow(draft.visionApiKey) { c, v -> c.copy(visionApiKey = v) }
        RowDivider(inset = 16.dp)
        ServiceModelField(MediaService.VISION, services.mediaApi, draft.visionBaseUrl,
            draft.visionApiKey, draft.visionModel, editable) { draft = draft.copy(visionModel = it) }
    }

    SettingsSectionLabel(
        settingKey = highlight.takeIf { it.startsWith("media.embedding") },
        text = stringResource(R.string.services_group_embedding),
        help = stringResource(R.string.services_embedding_hint),
    )
    SettingsCard {
        SettingsSwitchRow(
            label = stringResource(R.string.services_embedding_enable),
            hint = stringResource(R.string.services_embedding_enable_hint),
            checked = draft.embeddingEnabled,
            enabled = loaded && !busy,
            onCheckedChange = { draft = draft.copy(embeddingEnabled = it) },
        )
        RowDivider(inset = 16.dp)
        SiteRow(MediaService.EMBEDDING, draft.embeddingBaseUrl)
        RowDivider(inset = 16.dp)
        KeyRow(draft.embeddingApiKey) { c, v -> c.copy(embeddingApiKey = v) }
        if (draft.visionApiKey.isNotBlank() && draft.visionBaseUrl.isNotBlank()) {
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = stringResource(R.string.memory_index_reuse),
                hint = null,
                enabled = loaded && !busy,
                onClick = {
                    draft = draft.withServiceBaseUrl(MediaService.EMBEDDING, serviceBase(draft.visionBaseUrl, "vision"))
                        .copy(embeddingApiKey = draft.visionApiKey)
                },
            )
        }
        RowDivider(inset = 16.dp)
        ServiceModelField(MediaService.EMBEDDING, services.mediaApi, draft.embeddingBaseUrl,
            draft.embeddingApiKey, draft.embeddingModel, editable) { draft = draft.copy(embeddingModel = it) }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CapsuleButton(
                text = stringResource(R.string.services_embedding_dim_512),
                selected = draft.embeddingDimensions == 512,
                enabled = loaded && !busy,
                onClick = { draft = draft.copy(embeddingDimensions = 512) },
            )
            CapsuleButton(
                text = stringResource(R.string.services_embedding_dim_1024),
                selected = draft.embeddingDimensions == 1024,
                enabled = loaded && !busy,
                onClick = { draft = draft.copy(embeddingDimensions = 1024) },
            )
            CapsuleButton(
                text = stringResource(R.string.memory_index_auto_dims),
                selected = draft.embeddingDimensions == 0,
                enabled = loaded && !busy,
                onClick = { draft = draft.copy(embeddingDimensions = 0) },
            )
        }
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.services_embedding_sync),
            hint = indexStatus.lastError ?: if (indexStatus.syncing || embeddingSyncNotice == null)
                stringResource(R.string.memory_index_status, cachedVectors, indexStatus.desired) else embeddingSyncNotice.orEmpty(),
            enabled = loaded && !busy && !embeddingSyncBusy,
            collapseLongHint = embeddingSyncNotice == null,
            onClick = {
                if (dirty || !saved.hasEmbedding) {
                    embeddingSyncNotice = Res.get(R.string.services_embedding_sync_need_key)
                } else {
                    embeddingSyncBusy = true
                    embeddingSyncNotice = Res.get(R.string.services_embedding_sync_running)
                    scope.launch {
                        try {
                            val report = semanticIndexer.syncNow()
                            embeddingSyncNotice = Res.get(
                                R.string.services_embedding_sync_done,
                                report.totalCached,
                                report.updated,
                            )
                        } catch (c: CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            embeddingSyncNotice = when (e) {
                                is AppTextException -> e.text.resolve()
                                else -> e.localizedMessage ?: failedIoText
                            }
                        } finally {
                            embeddingSyncBusy = false
                        }
                    }
                }
            },
        )
        if (indexStatus.syncing || embeddingSyncBusy) {
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = stringResource(R.string.memory_index_cancel),
                hint = null,
                onClick = { semanticIndexer.cancelSync(); embeddingSyncNotice = null },
            )
        }
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.memory_index_clear),
            hint = null,
            destructive = true,
            enabled = cachedVectors > 0,
            onClick = { confirmVectorClear = true },
        )
    }

    SettingsSectionLabel(
        settingKey = highlight.takeIf { it.startsWith("media.tts") },
        modifier = Modifier.guideAnchor(GuideTarget.ServicesSpeech),
        text = stringResource(R.string.services_group_tts),
        help = stringResource(if (draft.useCompatibleTts) R.string.service_compatible_speech_hint else R.string.sw_tts_hint),
    )
    fun formatSignedRate(value: Int): String = when {
        value > 0 -> "+$value"
        value < 0 -> "−${-value}"
        else -> "0"
    }
    val rate = draft.speechRate
    val rateText = formatSignedRate(rate)
    val loudness = draft.ttsLoudnessRate
    val loudnessText = formatSignedRate(loudness)
    val ttsModelSummary = when (draft.ttsModel) {
        TtsModelStandard -> stringResource(R.string.services_tts_model_standard)
        TtsModelExpressive -> stringResource(R.string.services_tts_model_expressive)
        else -> draft.ttsModel.ifBlank { unset }
    }
    val ttsSummary = if (draft.useCompatibleTts) stringResource(R.string.service_speech_speed, draft.compatibleSpeechSpeed)
        else stringResource(R.string.services_tts_details_summary, ttsModelSummary, rateText, loudnessText)
    val ttsToggleLabel = stringResource(
        if (ttsDetailsExpanded) R.string.services_tts_details_collapse else R.string.services_tts_details_expand,
    )
    SettingsCard {
        SiteRow(MediaService.TTS, draft.ttsBaseUrl)
        RowDivider(inset = 16.dp)
        if (draft.useCompatibleTts) {
            KeyRow(draft.ttsApiKey) { c, v -> c.copy(ttsApiKey = v) }
            RowDivider(inset = 16.dp)
            ServiceModelField(MediaService.TTS, services.mediaApi, draft.ttsBaseUrl,
                draft.ttsApiKey, draft.ttsCompatibleModel, editable) { draft = draft.copy(ttsCompatibleModel = it) }
            RowDivider(inset = 16.dp)
            val voiceExample = when {
                draft.ttsCompatibleModel.contains("CosyVoice2", ignoreCase = true) -> "FunAudioLLM/CosyVoice2-0.5B:alex"
                draft.ttsCompatibleModel.startsWith("gpt-") || draft.ttsCompatibleModel.startsWith("tts-") -> "alloy"
                else -> stringResource(R.string.services_field_speaker)
            }
            TextRow(stringResource(R.string.services_field_speaker), draft.ttsVoice, voiceExample) { c, v -> c.copy(ttsVoice = v) }
        } else {
            KeyRow(draft.speechApiKey) { c, v -> c.copy(speechApiKey = v) }
            RowDivider(inset = 16.dp)
            TextRow(stringResource(R.string.services_field_speaker), draft.speakerId, "") { c, v -> c.copy(speakerId = v) }
        }
        RowDivider(inset = 16.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = ttsToggleLabel) {
                    ttsDetailsExpanded = !ttsDetailsExpanded
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.services_tts_details),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = ttsSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (ttsDetailsExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        AnimatedVisibility(visible = ttsDetailsExpanded) {
            Column {
                RowDivider(inset = 16.dp)
                if (!draft.useCompatibleTts) {
                    TextRow(modelLabel, draft.ttsModel, TtsModelStandard) { c, v -> c.copy(ttsModel = v) }
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CapsuleButton(
                            text = stringResource(R.string.services_tts_model_standard),
                            selected = draft.ttsModel == TtsModelStandard,
                            enabled = loaded && !busy,
                            onClick = { draft = draft.copy(ttsModel = TtsModelStandard) },
                        )
                        CapsuleButton(
                            text = stringResource(R.string.services_tts_model_expressive),
                            selected = draft.ttsModel == TtsModelExpressive,
                            enabled = loaded && !busy,
                            onClick = { draft = draft.copy(ttsModel = TtsModelExpressive) },
                        )
                    }
                    RowDivider(inset = 16.dp)
                }

                if (draft.effectiveTtsTone != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.services_tts_tone),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CapsuleButton(
                                text = stringResource(R.string.services_tts_tone_steady),
                                selected = draft.ttsToneMode == SpeechToneMode.STEADY,
                                enabled = loaded && !busy,
                                onClick = { draft = draft.copy(ttsToneMode = SpeechToneMode.STEADY) },
                            )
                            CapsuleButton(
                                text = stringResource(R.string.services_tts_tone_warm),
                                selected = draft.ttsToneMode == SpeechToneMode.WARM,
                                enabled = loaded && !busy,
                                onClick = { draft = draft.copy(ttsToneMode = SpeechToneMode.WARM) },
                            )
                            CapsuleButton(
                                text = stringResource(R.string.services_tts_tone_off),
                                selected = draft.ttsToneMode == SpeechToneMode.OFF,
                                enabled = loaded && !busy,
                                onClick = { draft = draft.copy(ttsToneMode = SpeechToneMode.OFF) },
                            )
                        }
                    }
                    RowDivider(inset = 16.dp)
                }

                SettingsSwitchRow(
                    label = stringResource(R.string.services_tts_filter_stage),
                    hint = stringResource(R.string.services_tts_filter_stage_hint),
                    checked = draft.ttsFilterStageDirections,
                    enabled = loaded && !busy,
                    onCheckedChange = { draft = draft.copy(ttsFilterStageDirections = it) },
                )
                RowDivider(inset = 16.dp)

                SettingsSwitchRow(
                    label = stringResource(R.string.services_tts_silent_condense),
                    hint = stringResource(R.string.services_tts_silent_condense_hint),
                    checked = draft.ttsSilentCondense,
                    enabled = loaded && !busy,
                    onCheckedChange = { draft = draft.copy(ttsSilentCondense = it) },
                )
                RowDivider(inset = 16.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.services_speech_rate),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = rateText,
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AppSlider(
                        value = rate.toFloat().coerceIn(SpeechRateRange),
                        onValueChange = {
                            val snapped = (it / SpeechRateStep).roundToInt() * SpeechRateStep
                            if (snapped != draft.speechRate) draft = draft.copy(speechRate = snapped)
                        },
                        valueRange = SpeechRateRange,
                        enabled = loaded && !busy,
                        // 读屏念和右上角一样的数，而不是轨道百分比
                        valueLabel = rateText,
                    )
                }
                if (!draft.useCompatibleTts) {
                    RowDivider(inset = 16.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.services_tts_loudness),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = loudnessText,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        AppSlider(
                            value = loudness.toFloat().coerceIn(SpeechRateRange),
                            onValueChange = {
                                val snapped = (it / SpeechRateStep).roundToInt() * SpeechRateStep
                                if (snapped != draft.ttsLoudnessRate) draft = draft.copy(ttsLoudnessRate = snapped)
                            },
                            valueRange = SpeechRateRange,
                            enabled = loaded && !busy,
                            valueLabel = loudnessText,
                        )
                    }
                }
            }
        }
        RowDivider(inset = 16.dp)
        ServiceTestRow(
            draft = draft,
            label = stringResource(R.string.sw_test_speech),
            enabled = loaded && !busy,
            missing = if (draft.hasSpeechOutput) null else stringResource(R.string.service_tts_missing),
            perform = ::perform,
        ) {
            voicePlayer?.release()
            voicePlayer = null
            val bytes = services.mediaApi.synthesize(draft, resources.getString(R.string.tts_voice_preview_text))
            val player = android.media.MediaPlayer()
            try {
                withContext(Dispatchers.IO) {
                    val temp = java.io.File.createTempFile("voice-preview-", ".mp3", context.cacheDir)
                    try {
                        temp.writeBytes(bytes)
                        java.io.FileInputStream(temp).use { player.setDataSource(it.fd) }
                        player.prepare()
                    } finally { temp.delete() }
                }
                player.setOnCompletionListener { it.release(); voicePlayer = null }
                voicePlayer = player
                player.start()
            } catch (error: Exception) {
                player.release()
                voicePlayer = null
                throw error
            }
            resources.getString(R.string.service_tts_test_ok)
        }
    }
    if (draft.useCompatibleTts) {
        SettingsFootnote(stringResource(R.string.service_compatible_speech_hint))
        Spacer(Modifier.size(10.dp))
        SettingsCard {
            SettingsNavRow(
                icon = AppIcons.Phone,
                label = stringResource(R.string.service_call_settings),
                value = stringResource(if (callSettingsExpanded) R.string.process_collapse else R.string.process_expand),
                hint = stringResource(R.string.service_call_hint),
                onClick = { callSettingsExpanded = !callSettingsExpanded },
            )
            if (callSettingsExpanded) {
                RowDivider(inset = 16.dp)
                KeyRow(draft.speechApiKey) { c, v -> c.copy(speechApiKey = v) }
                RowDivider(inset = 16.dp)
                TextRow(stringResource(R.string.services_field_speaker), draft.speakerId, "") { c, v -> c.copy(speakerId = v) }
            }
        }
    }

    // ── 保存 ──
    Spacer(Modifier.size(24.dp))

    PrimaryPillButton(
        modifier = Modifier.guideAnchor(GuideTarget.ServicesSave),
        text = stringResource(R.string.services_save),
        enabled = dirty && !busy,
        onClick = {
            val target = draft
            perform {
                val chatChanged = target.chatBaseUrl != saved.chatBaseUrl ||
                    target.chatApiKey != saved.chatApiKey ||
                    target.chatModel != saved.chatModel ||
                    target.chatApiKeys.isNotEmpty()
                store.save(target, chatProfileId.takeIf { chatChanged && it.isNotBlank() }, recoverUnreadable = recoverUnreadable)
                recoverUnreadable = false
                val synced = if (chatChanged && chatProfileId.isNotBlank() && target.chatApiKeys.isNotEmpty()) {
                    target.copy(chatApiKeys = emptyList())
                } else {
                    target
                }
                draft = synced
                saved = synced
                if (chatChanged) storedSettings = settingsStore.flow.first()
                embeddingSyncNotice = null
                semanticIndexer.refreshCachedCount()
                if (target.hasEmbedding) semanticIndexer.request()
                notice = savedText
                noticeError = false
            }
        },
    )

    val status = notice ?: if (dirty) stringResource(R.string.services_unsaved) else null
    if (status != null) {
        SettingsFootnote(
            text = status,
            color = if (notice != null && noticeError) colors.danger else null,
        )
    }

    // ── 弹窗 ──

    editing?.let { edit ->
        TextInputDialog(
            title = edit.title,
            initial = edit.initial,
            placeholder = edit.placeholder,
            secret = edit.secret,
            // 这里只改草稿，真正生效要点「保存配置」—— 按钮叫「确定」而不是「保存」
            confirmText = stringResource(R.string.action_ok),
            presets = edit.presets,
            presetsTitle = if (edit.presets.isNotEmpty()) stringResource(R.string.sw_url_presets) else null,
            onDismiss = { editing = null },
            onConfirm = { value ->
                draft = edit.apply(draft, value.trim())
                editing = null
            },
        )
    }

    if (confirmVectorClear) AppConfirmDialog(
        title = stringResource(R.string.memory_index_clear), message = stringResource(R.string.memory_index_clear_hint),
        confirmText = stringResource(R.string.action_clear), destructive = true, onDismiss = { confirmVectorClear = false },
        onConfirm = { confirmVectorClear = false; semanticIndexer.cancelSync(); scope.launch { semanticIndexer.clearAll(); embeddingSyncNotice = null } },
    )
    if (confirmLeave) {
        AppConfirmDialog(
            title = stringResource(R.string.services_discard_title),
            message = stringResource(R.string.services_discard_body),
            confirmText = stringResource(R.string.services_discard_confirm),
            destructive = true,
            onDismiss = { confirmLeave = false; leaveForVoice = false },
            onConfirm = {
                confirmLeave = false
                draft = saved
                if (leaveForVoice) onOpenVoice() else onLeave()
            },
        )
    }
}
