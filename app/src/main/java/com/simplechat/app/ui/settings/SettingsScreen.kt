package com.simplechat.app.ui.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.balance.DeepSeekCurrencyMode
import com.simplechat.app.data.AppLanguage
import com.simplechat.app.data.ImportFailure
import com.simplechat.app.data.ImportMode
import com.simplechat.app.data.archive.ArchiveEncryption
import com.simplechat.app.data.Res
import com.simplechat.app.data.labelRes
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ServicesPage
import com.simplechat.app.net.NetworkPage
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.headersFor
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsAssistantContext
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.ui.chat.SpeechVoice
import com.simplechat.app.ui.chat.loadSpeechVoices
import com.simplechat.app.ui.chat.rememberSpeechOutput
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.screenTransform
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.ThemeMode
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

private val SettingsPageSaver = Saver<SettingsPage, Any>(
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
    data object DeleteAll : SettingsDialog
    data object ImportFailures : SettingsDialog
    data object ImportMode : SettingsDialog
    data class CheckImport(val mode: com.simplechat.app.data.ImportMode) : SettingsDialog
    data object ArchiveOptions : SettingsDialog
    data object ArchivePassword : SettingsDialog
    /** 协议通道（自动 / OpenAI 兼容 / Anthropic 兼容）。 */
    data object ApiStyle : SettingsDialog
    /** 地区（时间地点提醒里的地点那一项）。 */
    data object Location : SettingsDialog
    data object DefaultPreferences : SettingsDialog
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
    var importServiceConfig by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var lastFetchedModelCount by remember { mutableStateOf<Int?>(null) }

    var highlight by remember { mutableStateOf<String?>(null) }
    val activeHealth by container.gatewayKeyPool.healthFlow.collectAsState()
    val activeEntries = stored.activeProfile?.effectiveKeys.orEmpty().filter { it.enabled && it.key.isNotBlank() }
    val poolState = activeHealth[stored.activeProfileId].orEmpty()
    var cooldownTime by remember { mutableStateOf(System.currentTimeMillis()) }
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
        }
        kotlinx.coroutines.delay(2400)
        highlight = null
    }
    var summaryBackfillBusy by SummaryBackfillWork.busy
    var summaryBackfillStatus by SummaryBackfillWork.status
    var importFailures by remember { mutableStateOf(emptyList<ImportFailure>()) }
    var dataMessage by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<File?>(null) }
    var dataError by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf(false) }
    var archivePassword by remember { mutableStateOf<CharArray?>(null) }
    var protectedExport by rememberSaveable { mutableStateOf(false) }
    var includeUsage by rememberSaveable { mutableStateOf(false) }
    val backupPrefs = remember(context) { context.getSharedPreferences("backup_transfer", android.content.Context.MODE_PRIVATE) }
    var lastBackup by remember { mutableStateOf(backupPrefs.getLong("lastFullBackup", 0L)) }
    DisposableEffect(Unit) {
        onDispose {
            archivePassword?.fill('\u0000')
            pendingImport?.delete()
        }
    }
    fun discardPendingImport() {
        val file = pendingImport
        pendingImport = null
        archivePassword?.fill('\u0000')
        archivePassword = null
        dialog = null
        file?.delete()
    }
    // 导入进度：null = 没在导入；0..1 = 解析进度（拷贝阶段是 indeterminate）
    val importProgress = remember { MutableStateFlow<Float?>(null) }
    val importPercent by importProgress.collectAsState()
    // 读文件 / 开包阶段：没有可用进度，界面给循环进度条 + 「读取中」
    var importReading by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf<List<Preset>>(emptyList()) }

    fun editConnection(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                testResult = error.userMessage()
            }
        }
    }

    /*
     * 朗读音色。
     *
     * - 清单要**临时起一个 TTS 引擎**才拿得到（见 loadSpeechVoices），所以只在
     *   进二级页时读一次，读到就缓存到页面关闭；
     * - [speaker] 只用于「试听」与选完顺手念一句，不参与对话页的朗读。
     */
    var speechVoices by remember { mutableStateOf<List<SpeechVoice>?>(null) }
    val speaker = if (page == SettingsPage.VOICE) rememberSpeechOutput(stored.ttsVoiceName) else null
    /** 朗读相关的报错（引擎缺失 / 合成失败），显示在音色页的说明位置。 */
    var speechError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(speaker?.error) {
        speaker?.error?.let {
            speechError = it
            speaker.consumeError()
        }
    }
    LaunchedEffect(page) {
        if (page == SettingsPage.VOICE && speechVoices == null) {
            speechError = null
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
    LaunchedEffect(stored.activeProfileId, stored.baseUrl, stored.apiKey) {
        testResult = null
        lastFetchedModelCount = null
    }

    val networkSummary: NetworkPreferences? by NetworkRouting.flow
        .collectAsState(initial = null)

    // 二级 / 三级页面按返回键逐层回退，而不是直接退出设置
    fun leavePage() {
        page = when {
            page.depth >= 2 -> SettingsPage.API
            page == SettingsPage.API && apiOpenedFromBalance -> {
                apiOpenedFromBalance = false
                SettingsPage.BALANCE
            }
            else -> {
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

    // ── 文件读写：导出 / 导入 ─────────────────────────────

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            exportBusy = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val text = repository.exportBackup()
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray())
                    } ?: error(Res.get(R.string.error_write_failed))
                }
            }
            exportBusy = false
            dataError = outcome.isFailure
            dataMessage = outcome.fold(
                onSuccess = { Res.get(R.string.export_done) },
                onFailure = { Res.get(R.string.export_failed, it.userMessage()) },
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            /*
             * **流式**落到缓存文件，不再整包读进内存。
             *
             * 实测一份 228MB 的 DeepSeek 导出包：`readBytes()` 会直接 OOM，
             * 或者卡到用户以为"点了没反应"。这里改成按块拷贝 —— 内存占用是常量，
             * 之后 `ZipFile` 直接按中央目录读这个文件。
             */
            importReading = true
            importFailures = emptyList()
            dataMessage = null
            var staged: File? = null
            try {
                val file = withContext(Dispatchers.IO) {
                    val target = File.createTempFile("import-", ".bak", context.cacheDir)
                    staged = target
                    val job = currentCoroutineContext()
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                job.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                            }
                        }
                    } ?: error(Res.get(R.string.import_read_failed))
                    if (target.length() == 0L) error(Res.get(R.string.import_read_failed))
                    target
                }
                val encrypted = withContext(Dispatchers.IO) { ArchiveEncryption.isEncrypted(file) }
                importProgress.value = null
                pendingImport = file
                staged = null
                dialog = if (encrypted) SettingsDialog.ArchivePassword else SettingsDialog.ImportMode
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dataError = true
                dataMessage = Res.get(R.string.error_import_failed, e.userMessage())
            } finally {
                importReading = false
                withContext(NonCancellable + Dispatchers.IO) { staged?.delete() }
            }
        }
    }

    fun startExport() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        dataMessage = null
        exportLauncher.launch("Fu chat-$stamp.json")
    }

    /*
     * ZIP 归档：同一份备份 + 每个会话一份 Markdown 文稿。
     *
     * 与 JSON 导出并列而不是替换：JSON 好读好 diff，ZIP 好传好归档
     * （一个大文件里既有可导入的数据，也有能直接看的文稿）。
     */
    val archiveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        val password = archivePassword
        archivePassword = null
        if (uri == null) password?.fill('\u0000')
        if (uri == null) return@rememberLauncherForActivityResult
        if (protectedExport && password == null) {
            dataError = true
            dataMessage = Res.get(R.string.backup_password_required)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            exportBusy = true
            try {
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error(Res.get(R.string.error_write_failed))
                    out.use { repository.exportArchive(it, password, includeUsage) { p -> importProgress.value = p } }
                }
                lastBackup = System.currentTimeMillis()
                backupPrefs.edit().putLong("lastFullBackup", lastBackup).apply()
                dataError = false
                dataMessage = Res.get(R.string.export_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dataError = true
                dataMessage = Res.get(R.string.export_failed, e.userMessage())
            } finally {
                password?.fill('\u0000')
                exportBusy = false
                importProgress.value = null
            }
        }
    }

    fun startArchiveExport(password: CharArray?, usage: Boolean) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        dataMessage = null
        archivePassword = password
        protectedExport = password != null
        includeUsage = usage
        archiveLauncher.launch("Fu chat-$stamp." + if (protectedExport) "scbackup" else "zip")
    }

    fun startSummaryBackfill() {
        if (summaryBackfillBusy) return
        val providerKind = runCatching { com.simplechat.app.net.ProviderKind.valueOf(stored.providerId) }
            .getOrDefault(com.simplechat.app.net.ProviderKind.DEEPSEEK)
        if (!stored.hasKey && providerKind != com.simplechat.app.net.ProviderKind.OPENCODE_GO) {
            summaryBackfillStatus = Res.get(R.string.memory_consolidate_need_key)
            return
        }
        summaryBackfillBusy = true
        summaryBackfillStatus = null
        SummaryBackfillWork.scope.launch {
            try {
                val activeProfile = stored.activeProfile
                val catalog = activeProfile?.pickerModels(alwaysIncludeId = stored.modelId)
                    ?.takeIf { it.isNotEmpty() }
                    ?: com.simplechat.app.net.ModelCatalog.knownModels(providerKind)
                val model = catalog.firstOrNull { it.id.contains("flash", ignoreCase = true) }
                    ?: catalog.firstOrNull { it.id == stored.modelId }
                    ?: com.simplechat.app.net.ModelCatalog.find(providerKind, stored.modelId)
                val candidates = repository.staleSummaryCandidates("", 50)
                val eligible = candidates.mapNotNull { id ->
                    val material = repository.summaryMaterial(id) ?: return@mapNotNull null
                    val existing = repository.conversationSummary(id)
                    if (com.simplechat.app.data.ConversationSummaries.needsSummary(material.second, existing, minNew = 2)) {
                        Triple(id, material, existing)
                    } else null
                }
                if (eligible.isEmpty()) {
                    summaryBackfillStatus = Res.get(R.string.settings_summaries_backfill_none)
                    return@launch
                }
                var updated = 0
                eligible.forEachIndexed { index, (id, material, existing) ->
                    summaryBackfillStatus = Res.get(R.string.settings_summaries_backfill_running, index + 1, eligible.size)
                    val prompt = com.simplechat.app.data.ConversationSummaries.material(material.first, existing?.summary, material.second)
                    val collected = StringBuilder()
                    runCatching {
                        container.chatApi.streamChat(
                            baseUrl = stored.baseUrl.ifBlank { providerKind.defaultBaseUrl },
                            apiKey = stored.apiKey,
                            model = model,
                            messages = listOf(
                                com.simplechat.app.net.OutMessageDto("system", com.simplechat.app.net.MessageContent.text(com.simplechat.app.data.ConversationSummaries.SYSTEM_PROMPT)),
                                com.simplechat.app.net.OutMessageDto("user", com.simplechat.app.net.MessageContent.text(prompt)),
                            ),
                            thinkingEnabled = false,
                            offReasoningEffort = stored.offReasoningEffort,
                            maxTokens = 400,
                            temperature = 0.2,
                            extraHeaders = providerKind.headersFor(container.openCodeSessionId),
                            credentials = stored.activeCredentials(),
                        ).collect { event ->
                            if (event is com.simplechat.app.net.StreamEvent.Content) collected.append(event.text)
                        }
                    }.onFailure { if (it is CancellationException) throw it }
                    val parsed = com.simplechat.app.data.ConversationSummaries.parse(collected.toString())
                    if (parsed != null) {
                        repository.saveConversationSummary(
                            com.simplechat.app.db.ConversationSummaryEntity(
                                conversationId = id,
                                summary = parsed.summary,
                                keywords = parsed.keywords.joinToString("、"),
                                messageCount = material.second.size,
                                throughMessageId = material.second.last().id,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        updated++
                    }
                }
                summaryBackfillStatus = Res.get(R.string.sw_summary_result, model.displayName, updated, eligible.size - updated)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                summaryBackfillStatus = Res.get(R.string.memory_op_failed)
            } finally {
                summaryBackfillBusy = false
            }
        }
    }

    fun fetchActiveProfileModels() {
        if (testing) return
        testing = true
        testResult = null
        lastFetchedModelCount = null
        val profileId = stored.activeProfileId
        val baseUrl = stored.baseUrl.ifBlank { provider.defaultBaseUrl }
        val credentials = stored.activeCredentials()
        editConnection {
            try {
                val result = container.chatApi.fetchModelMetadata(
                    baseUrl = baseUrl,
                    credentials = credentials,
                    style = stored.resolvedApiStyle,
                )
                if (stored.activeProfileId == profileId &&
                    stored.baseUrl.ifBlank { provider.defaultBaseUrl } == baseUrl
                ) {
                    result.onSuccess { remoteModels ->
                        val ids = remoteModels.map { it.id }
                        val fetchedWindows = remoteModels.mapNotNull { info ->
                            info.contextWindow?.takeIf { it > 0 }?.let { info.id to it }
                        }.toMap()
                        val fetchedMaxOutputs = remoteModels.mapNotNull { info ->
                            info.maxOutputTokens?.takeIf { it > 0 }?.let { info.id to it }
                        }.toMap()
                        store.setProfileModels(profileId, ids, fetchedWindows, fetchedMaxOutputs)
                        lastFetchedModelCount = remoteModels.size
                    }
                    testResult = result.fold(
                        onSuccess = { Res.get(R.string.api_test_ok, it.size) },
                        onFailure = { Res.get(R.string.api_test_failed, it.userMessage()) },
                    )
                }
            } finally {
                testing = false
            }
        }
    }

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
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        ApiModelsPage(
                            stored = stored,
                            provider = provider,
                            fetching = testing,
                            fetchMessage = testResult,
                            onFetchModels = ::fetchActiveProfileModels,
                            onSetVisibilityMode = { mode, hiddenIds, visibleIds ->
                                editConnection {
                                    store.setProfileModelVisibility(
                                        stored.activeProfileId,
                                        mode,
                                        hiddenIds,
                                        visibleIds,
                                    )
                                }
                            },
                            onToggleVisible = { modelId, visible ->
                                editConnection {
                                    store.toggleModelVisibility(stored.activeProfileId, modelId, visible)
                                }
                            },
                            onBatchSetVisible = { modelIds, visible ->
                                editConnection {
                                    store.batchSetModelsVisible(stored.activeProfileId, modelIds, visible)
                                }
                            },
                            onTogglePinned = { modelId ->
                                editConnection {
                                    store.toggleModelPinned(stored.activeProfileId, modelId)
                                }
                            },
                            onAddCustomModel = { modelId ->
                                editConnection {
                                    store.addCustomModel(stored.activeProfileId, modelId)
                                }
                            },
                            onRemoveCustomModel = { modelId ->
                                editConnection {
                                    store.removeCustomModel(stored.activeProfileId, modelId)
                                }
                            },
                            onSetModelThinking = { modelId, enabled ->
                                editConnection {
                                    store.setModelThinking(stored.activeProfileId, modelId, enabled)
                                }
                            },
                            onSetDefault = { modelId -> editConnection { store.setModel(modelId) } },
                            onSetMaxOutput = { modelId, limit -> editConnection { store.setModelMaxOutput(stored.activeProfileId, modelId, limit) } },
                            onSetModelWindow = { modelId, window ->
                                editConnection {
                                    store.setModelContextWindow(stored.activeProfileId, modelId, window)
                                }
                            },
                            modifier = Modifier
                                .widthIn(max = Space.ContentMaxWidth)
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                        )
                    }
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
                                onToggleAutoCollapse = {
                                    scope.launch { store.setAutoCollapseThinking(it) }
                                },
                                onToggleSummaries = {
                                    scope.launch { store.setConversationSummaries(it) }
                                },
                                summaryBackfillStatus = summaryBackfillStatus,
                                summaryBackfillBusy = summaryBackfillBusy,
                                onBackfillSummaries = ::startSummaryBackfill,
                                onToggleRecentDirectory = {
                                    scope.launch { store.setRecentDirectory(it) }
                                },
                                onToggleAutoCompact = {
                                    scope.launch { store.setAutoCompact(it) }
                                },
                                onContextCapChange = {
                                    scope.launch { store.setContextCap(it) }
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

                            SettingsPage.DATA -> DataPage(
                                message = dataMessage,
                                messageIsError = dataError,
                                exporting = exportBusy,
                                lastBackup = lastBackup,
                                hasFailures = importFailures.isNotEmpty(),
                                onShowFailures = { dialog = SettingsDialog.ImportFailures },
                                progress = importPercent,
                                reading = importReading,
                                onExport = { startExport() },
                                onExportArchive = { dialog = SettingsDialog.ArchiveOptions },
                                onImport = {
                                    // 全放行：Chatbox 的备份是 .zip，有的设备报的 MIME 还很不标准。
                                    // 真正的判定放在解析那一步，认不出来会给出明确原因。
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                                onDeleteAll = { dialog = SettingsDialog.DeleteAll },
                            )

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
                            )

                            SettingsPage.API -> ApiPage(
                                stored = stored,
                                provider = provider,
                                gatewayKeyPool = container.gatewayKeyPool,
                                testing = testing,
                                testResult = testResult,
                                testFailed = testResult != null && lastFetchedModelCount == null,
                                lastFetchedModelCount = lastFetchedModelCount,
                                onSelectProfile = { id -> editConnection { store.selectProfile(id) } },
                                onAddProfile = { name, kind -> editConnection { store.addProfile(name, kind) } },
                                onRenameProfile = { id, name -> editConnection { store.renameProfile(id, name) } },
                                onRemoveProfile = { id -> editConnection { store.removeProfile(id) } },
                                onShowInPickerChange = { show ->
                                    editConnection { store.setProfileShowInPicker(stored.activeProfileId, show) }
                                },
                                onOpenKeys = { page = SettingsPage.API_KEYS },
                                onOpenModels = { page = SettingsPage.API_MODELS },
                                onPick = { dialog = it },
                                onWebSearch = { enabled ->
                                    scope.launch { store.setWebSearch(enabled) }
                                },
                                onOffThinkingAsLow = { enabled ->
                                    editConnection { store.setProfileOffThinkingAsLow(stored.activeProfileId, enabled) }
                                },
                                onTest = ::fetchActiveProfileModels,
                            )

                            SettingsPage.API_KEYS -> ApiKeysPage(
                                stored = stored,
                                provider = provider,
                                chatApi = container.chatApi,
                                gatewayKeyPool = container.gatewayKeyPool,
                                onUpdateKeys = { profileId, keys, strategy ->
                                    editConnection { store.updateProfileKeys(profileId, keys, strategy) }
                                },
                                onStrategyChange = { profileId, strategy ->
                                    editConnection { store.setProfileKeyStrategy(profileId, strategy) }
                                },
                            )

                            SettingsPage.API_MODELS -> Unit

                            SettingsPage.SERVICES -> ServicesPage(
                                onOpenVoice = { page = SettingsPage.VOICE },
                                onLeave = { page = SettingsPage.ROOT },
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
                                        name = context.getString(R.string.sw_copy_name, preset.name)), presets.size)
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
                                onOpenImageModelSettings = { page = SettingsPage.SERVICES },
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
                                previewing = speaker?.previewing == true,
                                playbackControls = {
                                    if (speaker != null && speaker.previewing) {
                                        com.simplechat.app.ui.chat.SpeechPlaybackBar(
                                            loading = false, paused = speaker.paused,
                                            onTogglePause = speaker::togglePause, onStop = speaker::stop,
                                        )
                                    }
                                },
                                error = speechError,
                                onSelect = { voice ->
                                    scope.launch { store.setTtsVoice(voice?.name.orEmpty(), voice?.label.orEmpty()) }
                                    // 选完顺手念一句：省得用户"选了但不知道变了没有"
                                    speaker?.preview(Res.get(R.string.tts_voice_preview_text), voice?.name.orEmpty())
                                },
                                onPreview = { voice ->
                                    speaker?.preview(Res.get(R.string.tts_voice_preview_text), voice?.name.orEmpty())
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
            importPercent == null && !importReading && !exportBusy,
        replay = replayPageTour,
    ) { link ->
        replayPageTour = false
        link?.settingsPage()?.let { destination ->
            if (destination == SettingsPage.API) apiOpenedFromBalance = page == SettingsPage.BALANCE
            page = destination
        }
    }

    // ── 弹窗 ──────────────────────────────────────────────

    // 先收进局部变量：dialog 是委托属性，直接 when(dialog) 无法智能转换
    val activeDialog = dialog
    when (activeDialog) {
        SettingsDialog.Provider -> ChoiceDialog(
            title = stringResource(R.string.label_provider),
            options = ProviderKind.entries.map { it to it.displayName },
            selected = provider,
            onDismiss = { dialog = null },
            onSelect = { picked ->
                dialog = null
                editConnection {
                    store.setProvider(
                        providerId = picked.name,
                        baseUrl = picked.defaultBaseUrl,
                        modelId = picked.defaultModel.ifBlank { stored.modelId },
                    )
                }
            },
        )

        SettingsDialog.BaseUrl -> TextInputDialog(
            title = "Base URL",
            initial = stored.baseUrl.ifBlank { provider.defaultBaseUrl },
            placeholder = "https://api.deepseek.com",
            validate = { raw -> if (raw.isNotBlank() && runCatching { com.simplechat.app.media.MediaApi.secureUrl(raw) }.isFailure) context.getString(R.string.media_err_https) else null },
            onDismiss = { dialog = null },
            onConfirm = { value ->
                dialog = null
                editConnection { store.setBaseUrl(value) }
            },
        )

        SettingsDialog.Model -> ChoiceDialog(
            searchable = true,
            title = stringResource(R.string.label_model),
            options = profileModels(stored, provider).map { it to it.displayName },
            selected = profileModels(stored, provider).firstOrNull { it.id == stored.modelId },
            onDismiss = { dialog = null },
            onSelect = { picked ->
                dialog = null
                editConnection { store.setModel(picked.id) }
            },
        )

        SettingsDialog.ApiKey -> TextInputDialog(
            title = "API Key",
            initial = stored.apiKey,
            placeholder = "sk-…",
            validate = { raw -> if (raw.trim().any { it.code !in 33..126 }) context.getString(R.string.media_err_key_format) else null },
            secret = true,
            onDismiss = { dialog = null },
            onConfirm = { value ->
                dialog = null
                editConnection { store.setApiKey(value) }
            },
        )

        SettingsDialog.ApiStyle -> ChoiceDialog(
            title = stringResource(R.string.settings_api_style),
            options = ApiStylePreference.entries.map { it to stringResource(it.labelRes) },
            selected = ApiStylePreference.fromId(stored.apiStyleId),
            onDismiss = { dialog = null },
            onSelect = { picked ->
                dialog = null
                editConnection { store.setApiStyle(picked.name) }
            },
        )

        SettingsDialog.Location -> TextInputDialog(
            title = stringResource(R.string.settings_location),
            initial = stored.locationRegion,
            // 占位符要给出**可照抄的例子**，而不是复述"这是干什么用的"
            placeholder = stringResource(R.string.settings_location_placeholder),
            onDismiss = { dialog = null },
            onConfirm = { value ->
                dialog = null
                scope.launch { store.setLocationRegion(value) }
            },
        )

        SettingsDialog.DefaultPreferences -> {
            var saving by remember { mutableStateOf(false) }
            var saveFailed by remember { mutableStateOf(false) }
            TextInputDialog(
                title = stringResource(R.string.settings_default_preferences),
                initial = stored.defaultPreferences,
                placeholder = stringResource(R.string.settings_default_preferences_placeholder),
                description = stringResource(R.string.settings_default_preferences_description),
                multiline = true,
                saving = saving,
                error = if (saveFailed) stringResource(R.string.settings_default_preferences_save_failed) else null,
                onDismiss = { dialog = null },
                onConfirm = { value ->
                    if (!saving) {
                        saving = true
                        saveFailed = false
                        scope.launch {
                            try {
                                store.setDefaultPreferences(value)
                                dialog = null
                            } catch (_: IOException) {
                                saveFailed = true
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
            )
        }

        SettingsDialog.DeleteAll -> AppConfirmDialog(
            title = stringResource(R.string.settings_delete_all_title),
            message = stringResource(R.string.settings_delete_all_body),
            confirmText = stringResource(R.string.settings_delete_all_confirm),
            destructive = true,
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                scope.launch {
                    val outcome = runCatching { repository.deleteAllConversations() }
                    dataMessage = outcome.fold(
                        onSuccess = { Res.get(R.string.settings_delete_all_done) },
                        onFailure = { Res.get(R.string.error_delete_failed, it.userMessage()) },
                    )
                }
            },
        )

        SettingsDialog.ImportFailures -> CrayonSheet(onDismiss = { dialog = null }) {
            Text(
                text = stringResource(R.string.import_failure_details),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 360.dp)) {
                items(importFailures) { failure ->
                    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                        Text(
                            text = failure.title?.takeIf(String::isNotBlank) ?: failure.reference
                                ?: stringResource(R.string.import_failure_unknown),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(failure.reason.labelRes()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            SheetButton(
                text = stringResource(R.string.action_close),
                onClick = { dialog = null },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SettingsDialog.ArchiveOptions -> ArchiveOptionsDialog(false, { dialog = null }) { password, usage ->
            dialog = null
            startArchiveExport(password, usage)
        }
        SettingsDialog.ArchivePassword -> ArchiveOptionsDialog(true, ::discardPendingImport) { password, _ ->
            archivePassword = password
            dialog = SettingsDialog.ImportMode
        }
        SettingsDialog.ImportMode -> ChoiceDialog(
            title = stringResource(R.string.import_mode_title),
            options = listOf(
                ImportMode.MERGE to stringResource(R.string.import_mode_merge),
                ImportMode.REPLACE_SAME to stringResource(R.string.import_mode_replace_same),
                ImportMode.RENAME to stringResource(R.string.import_mode_rename),
            ),
            selected = null,
            onDismiss = ::discardPendingImport,
            onSelect = { mode -> dialog = SettingsDialog.CheckImport(mode) },
        )
        is SettingsDialog.CheckImport -> ImportPreviewDialog(
            mode = activeDialog.mode,
            load = { progress ->
                val file = pendingImport ?: error(Res.get(R.string.import_read_failed))
                repository.previewImport(file, context.cacheDir, activeDialog.mode, archivePassword, progress)
            },
            onChangeMode = { dialog = SettingsDialog.ImportMode },
            onDismiss = ::discardPendingImport,
            onError = { error ->
                discardPendingImport()
                dataError = true
                dataMessage = Res.get(R.string.error_import_failed, error.userMessage())
            },
            onConfirm = {
                if (dialog != activeDialog) return@ImportPreviewDialog
                val file = pendingImport ?: return@ImportPreviewDialog
                dialog = null
                scope.launch {
                    pendingImport = null
                    val password = archivePassword
                    archivePassword = null
                    dataMessage = Res.get(R.string.import_working)
                    dataError = false
                    importReading = true
                    try {
                        val (report, summary) = repository.importExternal(file, context.cacheDir, activeDialog.mode, password) { p ->
                            if (p > 0f) importProgress.value = p.coerceIn(0f, 1f)
                        }
                        importFailures = report.failures
                        dataError = report.hasLoss
                        dataMessage = summary
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        dataError = true
                        dataMessage = Res.get(R.string.error_import_failed, error.userMessage())
                    } finally {
                        password?.fill('\u0000')
                        importProgress.value = null
                        importReading = false
                        withContext(NonCancellable + Dispatchers.IO) { file.delete() }
                    }
                }
            },
        )

        is SettingsDialog.PresetEditor -> PresetEditorDialog(
            initial = activeDialog.preset,
            onDismiss = { dialog = null },
            onConfirm = { name, content ->
                val target = activeDialog.preset
                dialog = null
                scope.launch {
                    repository.upsertPreset(
                        preset = Preset(
                            id = target?.id ?: UUID.randomUUID().toString(),
                            name = name,
                            content = content,
                        ),
                        // 新建排在末尾；编辑保持原有位置
                        order = target?.let { presets.indexOfFirst { p -> p.id == it.id } }
                            ?.takeIf { it >= 0 }
                            ?: presets.size,
                    )
                }
            },
        )

        is SettingsDialog.DeletePreset -> AppConfirmDialog(
            title = stringResource(R.string.preset_delete_title, activeDialog.preset.name),
            message = stringResource(R.string.preset_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { dialog = null },
            onConfirm = {
                val id = activeDialog.preset.id
                dialog = null
                scope.launch { repository.deletePreset(id) }
            },
        )

        null -> Unit
    }
}

/**
 * 读系统音色列表的超时。
 *
 * `TextToSpeech` 的初始化回调在个别设备上可能永远不来（引擎被禁用 / 服务被冻结）。
 * 不设上限的话，音色页会永远停在「正在读取…」—— 用户既看不到音色、也不知道该怎么办。
 */
private const val TtsVoiceLoadTimeoutMs = 4_000L


private object SummaryBackfillWork {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    val busy = mutableStateOf(false)
    val status = mutableStateOf<String?>(null)
}
