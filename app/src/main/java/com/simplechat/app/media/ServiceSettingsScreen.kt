package com.simplechat.app.media

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ProviderProfiles
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.deepSeekSearchKeys
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.changesLocalOrigin
import com.simplechat.app.net.chatBaseUrl
import com.simplechat.app.net.isLocalGateway
import com.simplechat.app.ui.settings.GatewayLanSwitch
import com.simplechat.app.ui.settings.gatewayUrlError
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.WebSearchApi
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.CardChoices
import com.simplechat.app.ui.common.PrimaryPillButton
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.theme.LocalChatColors
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val draftState = remember { mutableStateOf(MediaConfig()) }
    var draft by draftState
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
    var confirmKeyReset by remember { mutableStateOf(false) }
    val network by NetworkRouting.flow.collectAsState(initial = NetworkPreferences())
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

    val highlight = com.simplechat.app.ui.settings.LocalSettingsHighlight.current.orEmpty()
    val services = (context.applicationContext as App).container
    val editable = loaded && !busy
    val fields = ServiceFields(draftState, services, editable, highlight, savedSites, ::open)

    @Composable
    fun ChatDirectoryRow(url: String, key: String, model: String) {
        RowDivider(inset = 16.dp)
        ServiceTestRow(
            draft = draft,
            label = stringResource(R.string.sw_test_endpoint),
            enabled = loaded && !busy,
            missing = gatewayUrlError(url, network.allowLanHttp)?.let { stringResource(it) }
                ?: if (chatProvider.modelListNeedsAuth && key.isBlank() && !isLocalGateway(url)) {
                    stringResource(R.string.service_directory_missing)
                } else null,
            perform = ::perform,
        ) {
            val base = chatBaseUrl(url, network.allowLanHttp)
            val style = ApiStyle.resolve(chatProvider, chatStyle, base)
            val models = services.chatApi.fetchModelMetadata(base, key, style).getOrThrow().map { it.id }
            context.directoryTestResult(models, model)
        }
    }
    SettingsSectionLabel(stringResource(R.string.services_group_chat), modifier = Modifier.guideAnchor(GuideTarget.ServicesChat))
    SettingsFootnote(chatProfileName)
    SettingsCard {
        UrlRow(draft.chatBaseUrl, "https://…") { c, v -> c.withChatBaseUrl(v) }
        RowDivider(inset = 16.dp)
        fields.KeyRow(draft.chatApiKey) { c, v -> c.copy(chatApiKey = v) }
        RowDivider(inset = 16.dp)
        fields.TextRow(modelLabel, draft.chatModel, "") { c, v -> c.copy(chatModel = v) }
        ChatDirectoryRow(draft.chatBaseUrl.ifBlank { chatProvider.defaultBaseUrl },
            draft.allChatApiKeys().firstOrNull().orEmpty(), draft.chatModel)
    }
    if (isLocalGateway(draft.chatBaseUrl)) {
        SettingsFootnote(stringResource(R.string.chat_gateway_key_optional))
        GatewayLanSwitch()
    }

    SettingsSectionLabel(
        settingKey = highlight.takeIf { it.startsWith("media.search") },
        text = stringResource(R.string.services_group_search),
        help = stringResource(R.string.services_search_hint),
    )
    SettingsCard {
        CardChoices(
            options = listOf(
                WebSearchProvider.TAVILY to stringResource(R.string.services_search_provider_tavily),
                WebSearchProvider.BOCHA to stringResource(R.string.services_search_provider_bocha),
            ),
            selected = draft.searchProvider,
            onSelect = { draft = draft.withSearchProvider(it) },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            enabled = editable,
        )
        RowDivider(inset = 16.dp)
        var requestedSlots by rememberSaveable(draft.searchProvider) { mutableIntStateOf(1) }
        val slots = maxOf(requestedSlots, (draft.searchApiKeys.indexOfLast(String::isNotBlank) + 2).coerceAtLeast(1))
        repeat(slots.coerceAtMost(5)) { slot ->
            if (slot > 0) RowDivider(inset = 16.dp)
            val value = if (slot == 0) draft.searchApiKey else draft.searchApiKeys.getOrElse(slot - 1) { "" }
            fields.KeyRow(value, stringResource(R.string.services_search_key_slot, slot + 1)) { c, v -> c.withSearchKey(slot, v) }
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

    fields.ImageServiceSettings(storedSettings)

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
        fields.SiteRow(MediaService.VISION, draft.visionBaseUrl)
        RowDivider(inset = 16.dp)
        fields.KeyRow(draft.visionApiKey) { c, v -> c.copy(visionApiKey = v) }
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
        fields.SiteRow(MediaService.EMBEDDING, draft.embeddingBaseUrl)
        RowDivider(inset = 16.dp)
        fields.KeyRow(draft.embeddingApiKey) { c, v -> c.copy(embeddingApiKey = v) }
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
        CardChoices(
            options = listOf(
                512 to stringResource(R.string.services_embedding_dim_512),
                1024 to stringResource(R.string.services_embedding_dim_1024),
                0 to stringResource(R.string.memory_index_auto_dims),
            ),
            selected = draft.embeddingDimensions,
            onSelect = { draft = draft.copy(embeddingDimensions = it) },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            enabled = editable,
        )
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

    fields.SpeechServiceSettings(::perform)

    // ── 保存 ──
    Spacer(Modifier.size(24.dp))

    fun saveServices() {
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
    }
    PrimaryPillButton(
        modifier = Modifier.guideAnchor(GuideTarget.ServicesSave),
        text = stringResource(R.string.services_save),
        enabled = dirty && !busy,
        onClick = {
            if (!storedSettings?.activeProfile?.effectiveKeys.isNullOrEmpty() &&
                changesLocalOrigin(saved.chatBaseUrl, draft.chatBaseUrl)
            ) confirmKeyReset = true else saveServices()
        },
    )
    if (confirmKeyReset) AppConfirmDialog(
        title = stringResource(R.string.chat_gateway_clear_title),
        message = stringResource(R.string.chat_gateway_clear_hint),
        confirmText = stringResource(R.string.chat_gateway_clear_confirm),
        destructive = true,
        onDismiss = { confirmKeyReset = false },
        onConfirm = { confirmKeyReset = false; saveServices() },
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
