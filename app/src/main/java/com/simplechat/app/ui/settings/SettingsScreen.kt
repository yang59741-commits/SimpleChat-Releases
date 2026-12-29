package com.simplechat.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.balance.deepSeekBalanceOptions
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.media.ServicesPage
import com.simplechat.app.net.NetworkPage
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.ui.chat.SpeechVoice
import com.simplechat.app.ui.chat.loadSpeechVoices
import com.simplechat.app.ui.chat.rememberSpeechOutput
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.screenTransform
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ThemeMode
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 更多标签内的设置与二级页。
 *
 * 一级列表只放**入口**，具体编辑都进二级页面 —— 一级列表保持一屏内可扫完。
 * 外观例外：只有三个互斥选项，弹个菜单比切页面快。
 *
 * 每个一级入口配**各自不同**的图标（API 配置 / 模型与密钥 / 网络连接 / 预设 /
 * 自动折叠思考 / 朗读音色 / 外观 / 语言 / 主题色 / 字体大小 /
 * 数据管理 / 关于）；二级页面里的行不再配图标，避免图标语义打架。
 *
 * 一级分组按「这一组管什么」排：模型与服务 → 对话 → 个性化 → 数据 → 关于。
 * 模型与密钥、网络连接等二级页共用返回分发和滚动位置恢复。
 */
@Composable
fun SettingsScreen(
    // The root tab owns its own navigation. Keep the existing call shape for callers.
    @Suppress("UNUSED_PARAMETER") onBack: () -> Unit,
    modifier: Modifier = Modifier,
    requestedPageName: String? = null,
    pendingHighlightKey: String? = null,
    onHighlightConsumed: () -> Unit = {},
    onRequestedPageConsumed: () -> Unit = {},
    onReplayGuide: () -> Unit = {},
    onQuickSetup: () -> Unit = {},
    focusReading: Boolean = false,
    onFocusReading: (Boolean) -> Unit = {},
    onOpenSettingsAssistant: (initialPrompt: String?) -> Unit = {},
    onNavigateSettingRoute: (AppSettingRoute, String?) -> Unit = { _, _ -> },
    settingsIssueCount: Int = 0,
    assistantContext: SettingsAssistantContext = SettingsAssistantContext(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = (context.applicationContext as App).container
    val scope = rememberCoroutineScope()
    val store = container.settingsStore
    val repository = container.chatRepository

    val stored by store.flow.collectAsState(initial = remember(store) { store.currentOrDefault() })
    // rememberSaveable：换语言会 recreate()（见 MainActivity），二级页要停在原地
    var page by rememberSaveable(stateSaver = SettingsPageSaver) { mutableStateOf(SettingsPage.ROOT) }
    var replayPageTour by rememberSaveable(page) { mutableStateOf(false) }
    var previewCharacter by remember(page) { mutableStateOf(false) }
    var birthdayPreview by remember(page) { mutableStateOf<LocalDate?>(null) }
    var rootSearchQuery by rememberSaveable { mutableStateOf("") }
    val rootSearchHits = remember(rootSearchQuery, stored, assistantContext) {
        if (rootSearchQuery.isBlank()) emptyList()
        else container.settingsCatalogEngine.search(
            query = rootSearchQuery,
            limit = 8,
            ctx = assistantContext,
        )
    }
    var apiOpenedFromBalance by rememberSaveable { mutableStateOf(false) }
    var servicesOpenedFromStudio by rememberSaveable { mutableStateOf(false) }
    var importServiceConfig by rememberSaveable { mutableStateOf(false) }
    val dialogState = remember { mutableStateOf<SettingsDialog?>(null) }
    var dialog by dialogState
    val connection = rememberSettingsConnection(container, stored, scope)

    var highlight by remember { mutableStateOf<String?>(null) }
    val activeHealth by container.gatewayKeyPool.healthFlow.collectAsState()
    val activeEntries = stored.activeProfile?.effectiveKeys.orEmpty().filter { it.enabled && it.key.isNotBlank() }
    val poolState = activeHealth[stored.activeProfileId].orEmpty()
    var cooldownTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(poolState) {
        cooldownTime = System.currentTimeMillis()
        while (true) {
            val next = poolState.values.map { it.cooldownUntilEpochMs }.filter { it > cooldownTime }.minOrNull() ?: break
            kotlinx.coroutines.delay((next - cooldownTime).coerceAtLeast(1L))
            cooldownTime = System.currentTimeMillis()
        }
    }
    val allCooling = activeEntries.isNotEmpty() && activeEntries.all { poolState[it.id]?.isCoolingAt(cooldownTime) == true }
    val contextKeys = setOf("chat.auto_compact", "chat.context_cap", "chat.compact_model", "chat.compaction_mode")
    LaunchedEffect(requestedPageName, pendingHighlightKey) {
        if (pendingHighlightKey != null) {
            highlight = pendingHighlightKey
            if (pendingHighlightKey in contextKeys) page = SettingsPage.CONTEXT
            onHighlightConsumed()
        }
        val targetName = requestedPageName ?: return@LaunchedEffect
        val targetPage = SettingsPage.entries.firstOrNull {
            it.name == targetName && it != SettingsPage.MEMORY
        }
        if (targetPage != null) {
            servicesOpenedFromStudio = false
            apiOpenedFromBalance = false
            page = if (pendingHighlightKey in contextKeys) SettingsPage.CONTEXT else targetPage
        }
        onRequestedPageConsumed()
    }
    LaunchedEffect(highlight, page) {
        if (highlight == null) return@LaunchedEffect
        when (highlight) {
            "api.base_url" -> if (page == SettingsPage.API) dialog = SettingsDialog.BaseUrl
            "api.model" -> if (page == SettingsPage.API) dialog = SettingsDialog.Model
            "prompt.default_preferences" -> if (page == SettingsPage.ROOT) dialog = SettingsDialog.DefaultPreferences
            "appearance.user_description" -> if (page == SettingsPage.ROOT) dialog = SettingsDialog.UserDescription
        }
        kotlinx.coroutines.delay(2400)
        highlight = null
    }
    val transfer = rememberSettingsTransfer(dialogState, scope)
    var presets by remember { mutableStateOf<List<Preset>>(emptyList()) }

    /*
     * 朗读音色。
     *
     * - 清单要**临时起一个 TTS 引擎**才拿得到（见 loadSpeechVoices），所以只在
     *   进二级页时读一次，读到就缓存到页面关闭；
     * - [speaker] 只用于「试听」与选完顺手念一句，不参与对话页的朗读。
     */
    var speechVoices by remember { mutableStateOf<List<SpeechVoice>?>(null) }
    val speaker = if (page == SettingsPage.VOICE) rememberSpeechOutput(stored.ttsVoiceName) else null
    LaunchedEffect(page) {
        if (page == SettingsPage.VOICE && speechVoices == null) {
            /*
             * 加超时兜底：个别设备的 TTS 引擎初始化回调可能**永远不来**
             * （引擎被禁用 / 服务被冻结）。不设限的话这一页会永远停在「正在读取…」，
             * 而用户完全不知道该怎么办。超时按"没有可用引擎"处理，至少给一句提示。
             */
            speechVoices = withTimeoutOrNull(TtsVoiceLoadTimeoutMs) {
                loadSpeechVoices(context)
            } ?: emptyList()
        }
    }

    LaunchedEffect(Unit) { repository.observePresets().collect { presets = it } }

    val networkSummary: NetworkPreferences? by NetworkRouting.flow
        .collectAsState(initial = null)

    // 二级 / 三级页面按返回键逐层回退，而不是直接退出设置
    fun leavePage() {
        page = when {
            page.depth >= 2 -> SettingsPage.API
            page == SettingsPage.SERVICES && servicesOpenedFromStudio -> {
                servicesOpenedFromStudio = false
                SettingsPage.CHARACTER_STUDIO
            }
            page == SettingsPage.API && apiOpenedFromBalance -> {
                apiOpenedFromBalance = false
                SettingsPage.BALANCE
            }
            else -> {
                servicesOpenedFromStudio = false
                apiOpenedFromBalance = false
                SettingsPage.ROOT
            }
        }
    }
    BackHandler(enabled = page != SettingsPage.ROOT) { leavePage() }

    /*
     * 左上角返回键与系统返回走**同一条路**：交给返回分发器，而不是直接改 page。
     * 这样二级页自己挂的 BackHandler（如「模型与密钥」的未保存确认）对两种返回都生效 ——
     * 否则点左上角会绕过确认，草稿直接丢掉。
     */
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

    val provider = runCatching { ProviderKind.valueOf(stored.providerId) }
        .getOrDefault(ProviderKind.DEEPSEEK)

    val themeMode = runCatching { ThemeMode.valueOf(stored.themeModeId) }
        .getOrDefault(ThemeMode.SYSTEM)

    val accentColor = AccentColor.fromId(stored.accentColorId)

    // ── 页面 ──────────────────────────────────────────────

    val slide = updateTransition(targetState = page, label = "settingsPage")

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper(),
    ) {
        SettingsTopBar(
            title = when (page) {
                SettingsPage.ROOT, SettingsPage.MEMORY -> stringResource(R.string.tab_more)
                SettingsPage.CONTEXT -> stringResource(R.string.sw_context)
                SettingsPage.DATA -> stringResource(R.string.settings_data)
                SettingsPage.API -> stringResource(R.string.settings_api)
                SettingsPage.API_KEYS -> stringResource(R.string.api_keys_title)
                SettingsPage.API_MODELS -> stringResource(R.string.api_models_title)
                SettingsPage.BALANCE -> stringResource(R.string.balance_title)
                SettingsPage.SERVICES -> stringResource(R.string.sw_services)
                SettingsPage.NETWORK -> stringResource(R.string.settings_network)
                SettingsPage.MCP -> stringResource(R.string.settings_mcp)
                SettingsPage.PRESETS -> stringResource(R.string.settings_presets)
                SettingsPage.FONT -> stringResource(R.string.settings_font_size)
                SettingsPage.CHARACTER_STUDIO -> stringResource(R.string.fu_studio_title)
                SettingsPage.BIRTHDAY -> stringResource(R.string.birthday_title)
                SettingsPage.VOICE -> stringResource(R.string.asr_voice_settings)
                SettingsPage.ABOUT -> stringResource(R.string.settings_about)
            },
            onBack = if (page == SettingsPage.ROOT) null else {
                { if (backDispatcher != null) backDispatcher.onBackPressed() else leavePage() }
            },
            action = { TourReplayButton { replayPageTour = true } },
        )

        /*
         * 二级页面从右侧滑入、返回原路退回（见 ui/common/Motion.kt）。
         *
         * 滚动容器放在 AnimatedContent **里面**，有两个原因：
         *   1. 转场要在**整屏宽**上滑，放在外层 16dp 内边距里会从内容边缘"挤"出来；
         *   2. 顺带修掉一个真问题 —— 六个页面原先共用同一个 scroll state，
         *      从「设置」滚到底再进「数据管理」，进去就是滚到底的。
         *      现在每页各有一份，且用 SaveableStateHolder 存档，来回切不丢位置。
         */
        val pageStates = rememberSaveableStateHolder()

        slide.AnimatedContent(
            transitionSpec = {
                screenTransform(forward = targetState.depth > initialState.depth)
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { target ->
            pageStates.SaveableStateProvider(target.name) {
                if (target == SettingsPage.API_MODELS) {
                    connection.ModelsPanel(stored, provider)
                } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = Space.ContentMaxWidth)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalSettingsHighlight provides highlight) {
                        when (target) {
                            SettingsPage.ROOT, SettingsPage.MEMORY, SettingsPage.CONTEXT -> SettingsRootPage(
                                contextOnly = target == SettingsPage.CONTEXT,
                                allKeysCooling = allCooling,
                                stored = stored,
                                balanceController = container.balanceController,
                                deepSeekBalance = container.deepSeekBalance,
                                presetCount = presets.size,
                                network = networkSummary,
                                themeMode = themeMode,
                                accentColor = accentColor,
                                language = AppLanguage.fromId(stored.languageId),
                                onOpen = { page = it },
                                onImportServiceConfig = {
                                    importServiceConfig = true
                                    page = SettingsPage.SERVICES
                                },
                                onThemeChange = { scope.launch { store.setThemeMode(it.name) } },
                                onToggleColdStartAnimation = { scope.launch { store.setColdStartAnimation(it) } },
                                onAccentChange = { scope.launch { store.setAccentColor(it.name) } },
                                onLanguageChange = { scope.launch { store.setLanguage(it.name) } },
                                onEditDefaultPreferences = { dialog = SettingsDialog.DefaultPreferences },
                                onEditUserDescription = { dialog = SettingsDialog.UserDescription },
                                onToggleAutoCollapse = {
                                    scope.launch { store.setAutoCollapseThinking(it) }
                                },
                                onToggleSummaries = {
                                    scope.launch { store.setConversationSummaries(it) }
                                },
                                summaryBackfillStatus = SummaryBackfillWork.status.value,
                                summaryBackfillBusy = SummaryBackfillWork.busy.value,
                                onBackfillSummaries = { SummaryBackfillWork.start(container, stored) },
                                onToggleRecentDirectory = {
                                    scope.launch { store.setRecentDirectory(it) }
                                },
                                onToggleAutoCompact = {
                                    scope.launch { store.setAutoCompact(it) }
                                },
                                onContextCapChange = {
                                    scope.launch { store.setContextCap(it) }
                                },
                                onAuxiliaryModelChange = { profileId, modelId ->
                                    scope.launch { store.setAuxiliaryModel(profileId, modelId) }
                                },
                                onCompactModelChange = { profileId, modelId ->
                                    scope.launch { store.setCompactModel(profileId, modelId) }
                                },
                                onCompactionModeChange = {
                                    scope.launch { store.setCompactionMode(it) }
                                },
                                onToggleLiveUpdates = {
                                    scope.launch { store.setLiveUpdatesEnabled(it) }
                                },
                                onToggleBackgroundVoiceCall = {
                                    scope.launch { store.setBackgroundVoiceCallEnabled(it) }
                                },
                                onReplayGuide = onReplayGuide,
                                onQuickSetup = onQuickSetup,
                                focusReading = focusReading,
                                onFocusReading = onFocusReading,
                                searchQuery = rootSearchQuery,
                                onSearchQueryChange = { rootSearchQuery = it },
                                searchHits = rootSearchHits,
                                settingsIssueCount = settingsIssueCount,
                                onOpenSettingsAssistant = { initialPrompt ->
                                    if (!initialPrompt.isNullOrBlank()) rootSearchQuery = ""
                                    onOpenSettingsAssistant(initialPrompt)
                                },
                                onNavigateSettingRoute = { route, key ->
                                    rootSearchQuery = ""
                                    val localPage = when (route) {
                                        AppSettingRoute.SETTINGS_ROOT -> SettingsPage.ROOT
                                        AppSettingRoute.API -> SettingsPage.API
                                        AppSettingRoute.API_KEYS -> SettingsPage.API_KEYS
                                        AppSettingRoute.API_MODELS -> SettingsPage.API_MODELS
                                        AppSettingRoute.SERVICES -> SettingsPage.SERVICES
                                        AppSettingRoute.NETWORK -> SettingsPage.NETWORK
                                        AppSettingRoute.MCP -> SettingsPage.MCP
                                        AppSettingRoute.BALANCE -> SettingsPage.BALANCE
                                        AppSettingRoute.PRESETS -> SettingsPage.PRESETS
                                        AppSettingRoute.FONT -> SettingsPage.FONT
                                        AppSettingRoute.BIRTHDAY -> SettingsPage.BIRTHDAY
                                        AppSettingRoute.VOICE -> SettingsPage.VOICE
                                        AppSettingRoute.DATA -> SettingsPage.DATA
                                        AppSettingRoute.ABOUT -> SettingsPage.ABOUT
                                        else -> null
                                    }
                                    if (localPage != null) {
                                        highlight = key
                                        apiOpenedFromBalance = false
                                        page = if (key in contextKeys) SettingsPage.CONTEXT else localPage
                                    } else {
                                        onNavigateSettingRoute(route, key)
                                    }
                                },
                            )

                            SettingsPage.DATA -> transfer.renderPage()

                            SettingsPage.BALANCE -> BalancePage(
                                controller = container.balanceController,
                                deepSeek = container.deepSeekBalance,
                                snapshots = container.balanceSnapshots,
                                currencyMode = DeepSeekCurrencyMode.fromId(stored.deepSeekCurrencyId),
                                onCurrencyModeChange = { scope.launch { store.setDeepSeekCurrency(it.name) } },
                                onConfigureDeepSeek = {
                                    apiOpenedFromBalance = true
                                    page = SettingsPage.API
                                },
                                database = container.database,
                                tokenLedgerStore = container.tokenLedgerStore,
                                deepSeekBalanceOptions = remember(stored) { stored.deepSeekBalanceOptions() },
                                onDeepSeekBalanceShared = { currentId, otherId, shared ->
                                    connection.editConnection { store.setDeepSeekBalanceShared(currentId, otherId, shared) }
                                },
                            )

                            SettingsPage.API -> ApiPage(
                                stored = stored,
                                provider = provider,
                                gatewayKeyPool = container.gatewayKeyPool,
                                testing = connection.testing,
                                testResult = connection.testResult,
                                testFailed = connection.testResult != null && connection.lastFetchedModelCount == null,
                                lastFetchedModelCount = connection.lastFetchedModelCount,
                                onSelectProfile = { id -> connection.editConnection { store.selectProfile(id) } },
                                onAddProfile = { name, kind -> connection.editConnection { store.addProfile(name, kind) } },
                                onRenameProfile = { id, name -> connection.editConnection { store.renameProfile(id, name) } },
                                onRemoveProfile = { id -> connection.editConnection { store.removeProfile(id) } },
                                onShowInPickerChange = { show ->
                                    connection.editConnection { store.setProfileShowInPicker(stored.activeProfileId, show) }
                                },
                                onOpenKeys = { page = SettingsPage.API_KEYS },
                                onOpenModels = { page = SettingsPage.API_MODELS },
                                onPick = { dialog = it },
                                onWebSearch = { enabled ->
                                    scope.launch { store.setWebSearch(enabled) }
                                },
                                onOffThinkingAsLow = { enabled ->
                                    connection.editConnection { store.setProfileOffThinkingAsLow(stored.activeProfileId, enabled) }
                                },
                                onTest = { connection.fetchActiveProfileModels(stored, provider) },
                            )

                            SettingsPage.API_KEYS -> ApiKeysPage(
                                stored = stored,
                                provider = provider,
                                chatApi = container.chatApi,
                                gatewayKeyPool = container.gatewayKeyPool,
                                onUpdateKeys = { profileId, keys, strategy ->
                                    connection.editConnection { store.updateProfileKeys(profileId, keys, strategy) }
                                },
                                onStrategyChange = { profileId, strategy ->
                                    connection.editConnection { store.setProfileKeyStrategy(profileId, strategy) }
                                },
                            )

                            SettingsPage.API_MODELS -> Unit

                            SettingsPage.SERVICES -> ServicesPage(
                                onOpenVoice = { page = SettingsPage.VOICE },
                                onLeave = ::leavePage,
                                openImport = importServiceConfig,
                                onImportOpened = { importServiceConfig = false },
                            )

                            SettingsPage.NETWORK -> NetworkPage()

                            SettingsPage.MCP -> com.simplechat.app.mcp.McpSettingsPage(
                                store = container.mcpStore,
                                client = container.mcpClient,
                            )

                            SettingsPage.PRESETS -> PresetsPage(
                                presets = presets,
                                onMove = { preset, by -> scope.launch { repository.movePreset(preset.id, by) } },
                                onCopy = { preset -> scope.launch {
                                    repository.upsertPreset(preset.copy(id = java.util.UUID.randomUUID().toString(),
                                        name = resources.getString(R.string.sw_copy_name, preset.name)), presets.size)
                                } },
                                onEdit = { dialog = SettingsDialog.PresetEditor(it) },
                                onDelete = { dialog = SettingsDialog.DeletePreset(it) },
                            )

                            SettingsPage.FONT -> FontPage(
                                stored = stored,
                                onFollowSystem = { scope.launch { store.setFollowSystemFont(it) } },
                                onScaleCommit = { scope.launch { store.setFontScale(it) } },
                            )

                            SettingsPage.CHARACTER_STUDIO -> com.simplechat.app.ui.common.CharacterStudioScreen(
                                onOpenImageModelSettings = {
                                    servicesOpenedFromStudio = true
                                    highlight = SettingsCatalogRegistry.Keys.MEDIA_IMAGE_MODEL
                                    page = SettingsPage.SERVICES
                                },
                                onPreviewSplash = { previewCharacter = true },
                            )
                            SettingsPage.BIRTHDAY -> BirthdaySettingsPage(
                                birthday = stored.splashBirthday,
                                coldStartAnimation = stored.coldStartAnimation,
                                onToggleColdStartAnimation = { scope.launch { store.setColdStartAnimation(it) } },
                                onSave = store::setSplashBirthday,
                                onPreview = { birthdayPreview = it },
                            )

                            SettingsPage.ABOUT -> AboutPage()

                            SettingsPage.VOICE -> VoicePage(
                                selectedName = stored.ttsVoiceName,
                                voices = speechVoices,
                                speaker = speaker,
                                onSelect = { voice ->
                                    scope.launch { store.setTtsVoice(voice?.name.orEmpty(), voice?.label.orEmpty()) }
                                },
                                offlineAsrManager = container.offlineAsrModelManager,
                                onOfflineModelDeleted = { container.offlineSenseVoice.release() },
                            )
                        }

                        }
                        Spacer(Modifier.size(32.dp))
                        Spacer(Modifier.navigationBarsPadding())
                    }
                }
                }
            }
        }
    }

    if (previewCharacter) SplashPreviewDialog(null) { previewCharacter = false }
    birthdayPreview?.let { SplashPreviewDialog(it, onFinished = { birthdayPreview = null }) }

    // A route request, its automatic editor and its highlight all take precedence over teaching.
    PageGuide(
        chapter = page.tour,
        ready = slide.currentState == page && !slide.isRunning &&
            requestedPageName == null && pendingHighlightKey == null && highlight == null &&
            dialog == null && birthdayPreview == null && !previewCharacter && !importServiceConfig &&
            (page != SettingsPage.SERVICES || !servicesOpenedFromStudio || replayPageTour) &&
            !transfer.busy,
        replay = replayPageTour,
    ) { link ->
        replayPageTour = false
        link?.settingsPage()?.let { destination ->
            if (destination == SettingsPage.API) apiOpenedFromBalance = page == SettingsPage.BALANCE
            page = destination
        }
    }

    SettingsEditorDialogs(dialogState, stored, provider, presets, scope, connection::editConnection, transfer)
}

/**
 * 读系统音色列表的超时。
 *
 * `TextToSpeech` 的初始化回调在个别设备上可能永远不来（引擎被禁用 / 服务被冻结）。
 * 不设上限的话，音色页会永远停在「正在读取…」—— 用户既看不到音色、也不知道该怎么办。
 */
private const val TtsVoiceLoadTimeoutMs = 4_000L
