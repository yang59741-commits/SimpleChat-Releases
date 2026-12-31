package com.simplechat.app

import com.simplechat.app.media.forRewardDrawing
import com.simplechat.app.medication.streakDays

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Bundle
import androidx.core.content.res.ResourcesCompat
import com.simplechat.app.balance.BalanceAccounts
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.BalanceSnapshotStore
import com.simplechat.app.balance.BalanceSnapshots
import com.simplechat.app.balance.DeepSeekBalanceApi
import com.simplechat.app.balance.MonetwlBalanceApi
import com.simplechat.app.balance.MonetwlBalanceStore
import com.simplechat.app.balance.deepSeekBalanceConfiguration
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.Res
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.hasSpeechOutput
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.ui.common.ProcessMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

class App : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun attachBaseContext(newBase: Context) {
        // 先按语言设置包一层：数据层 / ViewModel 取词（Res）都走这条路。
        // wrapAppBase 会把**未包装**的 base 记给 LocaleHelper —— 换语言后 Res 要从它现算。
        super.attachBaseContext(LocaleHelper.wrapAppBase(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        ProcessMotion.start(contentResolver)
        Res.init(this)
        com.simplechat.app.net.NetworkRouting.initialize(this)
        container = AppContainer(this)
        // 立刻触发 SettingsStore 后台 IO 预热，赶在 MainActivity 首帧组合前备好内存快照。
        container.settingsStore
        appScope.launch { container.speechNotes.watchExpiry() }
        com.simplechat.app.system.LiveUpdates.ensureChannels(this)
        // 初始化后台任务协调器，让应用级生图与流式任务随时可驱动实时更新通知。
        container.backgroundTasks
        registerForegroundTracker()

        // 冷启早期在 IO 预热霞鹜文楷 Regular/Medium 字体，借系统启动幕窗口掩盖字形表加载，避免首帧阻塞。
        appScope.launch {
            runCatching { ResourcesCompat.getFont(this@App, R.font.lxgw_wenkai_regular) }
            runCatching { ResourcesCompat.getFont(this@App, R.font.lxgw_wenkai_medium) }
        }

        // 提醒调度、自制贴纸与会话 ID 全部移到后台 IO 初始化，消除 App.onCreate 主线程同步磁盘与 IPC 雪崩。
        appScope.launch {
            runCatching { container.openCodeSessionId }
            runCatching { container.customStickerStore }
            runCatching { com.simplechat.app.medication.MedicationReminder.init(this@App) }
            runCatching { com.simplechat.app.memory.MemoryReminderScheduler.init(this@App) }
            runCatching { com.simplechat.app.notes.StickyNoteReminderScheduler.init(this@App) }
            runCatching { com.simplechat.app.zine.ZineScheduler.init(this@App) }
        }

        // 把 v1.7 之前留在 DataStore 里的**明文** API Key 就地加密，并错峰执行非关键维护任务避免抢占首帧 CPU/WAL。
        appScope.launch {
            try {
                container.settingsStore.migrateLegacyApiKey()
            } catch (_: IllegalStateException) {
                // Failed encryption leaves legacy settings intact; editing a key can retry later.
                android.util.Log.w("SimpleChat", "Connection migration deferred: Keystore unavailable")
            }
            delay(STARTUP_MAINTENANCE_DELAY_MS)
            // 跨会话检索的全文索引与语义向量索引：升级后的首次回填与上次没追平的积压，都在后台慢慢做。
            container.chatRepository.searchIndexer.request()
            container.semanticIndexer.request()
            if (!BuildConfig.DEBUG) container.appUpdates.startDailyChecks()
            container.chatRepository.draftStore.cleanOrphanOriginals()
            runThrottledDailyCleanup()
        }
        // 后台预生成纸纹与蜡笔纸齿小图，避免首次切换深浅色或打开抽屉时在主线程同步计算噪声。
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            com.simplechat.app.ui.common.PaperGrain.warmAll()
            com.simplechat.app.zine.CrayonToothTiles.warmAll()
        }
    }

    private suspend fun runThrottledDailyCleanup() {
        val prefs = getSharedPreferences(MAINTENANCE_PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCleanupAt = prefs.getLong(KEY_LAST_CLEANUP_AT, 0L)
        if (lastCleanupAt > 0L && now - lastCleanupAt < DAILY_CLEANUP_INTERVAL_MS) return
        container.chatRepository.cleanOrphanAttachments()
        container.branchLabelStore.pruneOrphans(
            hasMessage = { container.database.messageDao().findExistingId(it) != null },
            hasConversation = { container.database.conversationDao().findExistingId(it) != null },
        )
        val stale = now - 7L * 24 * 60 * 60 * 1000
        cacheDir.listFiles().orEmpty().filter {
            it.isFile && it.lastModified() < stale && (
                (it.name.startsWith("import-") && it.extension == "bak") ||
                ((it.name.startsWith("personal-import-") || it.name.startsWith("chatbox-import-")) && it.extension == "zip")
            )
        }.forEach { it.delete() }
        for (name in listOf("captures", "updates")) {
            java.io.File(cacheDir, name).listFiles().orEmpty().filter { it.isFile && it.lastModified() < stale }.forEach { it.delete() }
        }
        val medication = container.medicationStore
        val reward = container.rewardStore
        val state = medication.read()
        val day = com.simplechat.app.medication.MedicationSchedule.doseDay(java.time.ZonedDateTime.now())
        val protect: (String, java.io.File) -> Unit = { name, file -> container.zineStore.preserveExternalImage(name, file) }
        medication.archiveExpiredPhotos(day, protect)
        val images = reward.read()
        val annual = com.simplechat.app.medication.MedicationRetention.planAnnualRewardCleanup(images.images, images.downloadedDays, state.records.keys, day)
        if (annual.canAutoCleanSilently) reward.deleteImages(annual.candidates, protect)
        runCatching { container.zineStore.cleanupOrphanFiles() }
        container.speechCache.prune()
        container.speechTableSummaryCache.prune()
        container.speechCondenseCache.prune()
        runCatching { container.stickyNoteStore.pruneExpiredRecycleBin() }
        runCatching {
            val candidates = container.adventureStore.read().storyIdByConversation.keys
            val liveIds = container.database.conversationDao().allIds().toSet()
            container.adventureStore.pruneOrphans(liveIds, candidates)
        }
        prefs.edit().putLong(KEY_LAST_CLEANUP_AT, now).apply()
    }

    /** 以存活的前台 Activity 计数追踪进程前后台切换，供实时语音保活与后台完成通知共用。 */
    private fun registerForegroundTracker() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivities = 0

            override fun onActivityStarted(activity: Activity) {
                val wasBackground = startedActivities == 0
                startedActivities++
                if (wasBackground) {
                    container.backgroundTasks.setAppForeground(true)
                    com.simplechat.app.notes.StickyNoteReminderScheduler.setAppForeground(true)
                    if (container.isVoiceCallSessionInitialized) {
                        container.voiceCallSession.onAppForegrounded()
                    }
                }
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0 && !activity.isChangingConfigurations) {
                    container.backgroundTasks.setAppForeground(false)
                    com.simplechat.app.notes.StickyNoteReminderScheduler.setAppForeground(false)
                    if (container.isVoiceCallSessionInitialized) {
                        container.voiceCallSession.onAppBackgrounded()
                    }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) {
                com.simplechat.app.memory.MemoryReminderScheduler.syncAsync(activity)
                com.simplechat.app.notes.StickyNoteReminderScheduler.syncAsync(activity)
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            com.simplechat.app.ui.common.CrayonBorderMasks.clear()
            com.simplechat.app.ui.common.ConversationAvatarCache.clear()
            com.simplechat.app.ui.history.clearConversationImageThumbCache()
            com.simplechat.app.ui.chat.clearStickerBitmapCache()
            com.simplechat.app.ui.chat.clearAttachmentImageCache()
            com.simplechat.app.media.clearVaultThumbnailCache()
            com.simplechat.app.medication.clearMedicationPhotoCache()
            com.simplechat.app.zine.clearZineImageCache()
            com.simplechat.app.ui.markdown.MermaidSnapshots.evictAll()
            com.simplechat.app.ui.markdown.CodeHighlightCache.clear()
            if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                com.simplechat.app.ui.markdown.clearMarkdownStateCache()
                if (::container.isInitialized) container.offlineSenseVoice.release()
            }
        }
    }

    private companion object {
        const val STARTUP_MAINTENANCE_DELAY_MS = 2_500L
        const val DAILY_CLEANUP_INTERVAL_MS = 24L * 60 * 60 * 1000L
        const val MAINTENANCE_PREFS = "simplechat_maintenance"
        const val KEY_LAST_CLEANUP_AT = "last_cleanup_at_ms"
    }
}

/**
 * 手写依赖容器。不引入 Hilt / Koin —— 依赖少到这程度，框架是负担。
 * 各 Store 与 Repository 随里程碑逐步填充。
 */
class AppContainer(private val app: Application) {

    val json: Json by lazy { ChatApi.defaultJson() }

    val httpClient: OkHttpClient by lazy { ChatApi.defaultClient() }
    internal val appUpdates by lazy { com.simplechat.app.update.AppUpdates(app, httpClient) }

    private val sseClient: SseClient by lazy { SseClient(httpClient, json) }

    private val anthropicApi: AnthropicApi by lazy { AnthropicApi(httpClient, json) }

    val gatewayKeyPool: GatewayKeyPool by lazy { GatewayKeyPool() }

    val chatApi: ChatApi by lazy { ChatApi(httpClient, sseClient, anthropicApi, json, gatewayKeyPool) }

    val settingsStore: SettingsStore by lazy { SettingsStore(app) }
    val branchLabelStore by lazy { com.simplechat.app.data.BranchLabelStore(app) }
    val mcpStore by lazy { com.simplechat.app.mcp.McpStore(app) }
    val mcpClient by lazy { com.simplechat.app.mcp.McpClient(httpClient) }
    val offlineAsrModelManager by lazy { com.simplechat.app.media.offline.OfflineAsrModelManager(app, httpClient) }
    val offlineSenseVoice by lazy { com.simplechat.app.media.offline.OfflineSenseVoiceEngine(offlineAsrModelManager) }
    private val balanceStore by lazy { MonetwlBalanceStore(app) }
    /** 每次成功查询后的余额快照，额度监控的趋势与预测都由它推出。 */
    internal val balanceSnapshots: BalanceSnapshots by lazy { BalanceSnapshotStore(app) }
    val tokenLedgerStore by lazy { com.simplechat.app.balance.TokenLedgerStore(app) }
    val balanceController by lazy {
        BalanceController(
            store = balanceStore,
            fetch = MonetwlBalanceApi(httpClient)::fetch,
            onSuccess = { balance, at ->
                balanceSnapshots.record(BalanceAccounts.MONETWL, BalanceSample(at, balance.yuan.toDouble()))
            },
            onAccountChanged = { balanceSnapshots.clear(BalanceAccounts.MONETWL) },
        )
    }
    val deepSeekBalance by lazy {
        val connections = settingsStore.flow.map { it.deepSeekBalanceConfiguration() }
        BalanceMonitor(
            configurations = combine(connections, balanceStore.autoRefresh) { connection, autoRefresh ->
                connection.copy(autoRefresh = autoRefresh)
            },
            fetch = DeepSeekBalanceApi(httpClient)::fetch,
            onSourceKeyChanged = { id ->
                for (currency in listOf("CNY", "USD")) balanceSnapshots.clear(BalanceAccounts.deepSeek(id, currency))
            },
            onSuccess = { balance, at, sourceId ->
                for (currency in balance.balances) {
                    balanceSnapshots.record(
                        BalanceAccounts.deepSeek(sourceId, currency.currency),
                        BalanceSample(at, currency.total.toDouble()),
                    )
                }
            },
        )
    }
    val mediaConfigStore by lazy { com.simplechat.app.media.MediaConfigStore(app, settingsStore) }
    val speechCache by lazy { com.simplechat.app.media.CloudSpeechCache.default(app) }
    internal val speechNotes by lazy { com.simplechat.app.media.SpeechNoteStore.create(app) }
    val speechTableSummaryCache by lazy {
        com.simplechat.app.media.SpeechTableSummaryCache.default(app) { id ->
            database.messageDao().findExistingId(id) != null
        }
    }
    internal fun speechTableSummarizer(stored: com.simplechat.app.data.StoredSettings) =
        com.simplechat.app.media.FlashSpeechTableSummarizer.fromChatApi(
            stored = stored,
            chatApi = chatApi,
            openCodeSessionId = openCodeSessionId,
            cache = speechTableSummaryCache,
        )
    val speechCondenseCache by lazy {
        com.simplechat.app.media.SpeechCondenseCache.default(app) { id ->
            database.messageDao().findExistingId(id) != null
        }
    }
    internal val speechCondenser by lazy {
        com.simplechat.app.media.SilentSpeechCondenser.fromChatApi(
            isSilentCondenseEnabled = {
                val config = mediaConfigStore.flow.first()
                config.ttsSilentCondense && config.hasSpeechOutput
            },
            chatApi = chatApi,
            openCodeSessionId = openCodeSessionId,
            cache = speechCondenseCache,
            onCondensed = { id, segments -> chatRepository.saveMessageDigestFromSpeech(id, segments) },
            onInvalidated = { id -> database.messageDigestDao().delete(id) },
        )
    }
    val memoryWarehouseStore by lazy { com.simplechat.app.memory.MemoryWarehouseStore(app) }
    val memoryStore by lazy { com.simplechat.app.memory.MemoryStore(app, memoryWarehouseStore) }
    val memoryEngine by lazy {
        com.simplechat.app.memory.MemoryEngine(
            memoryStore = memoryStore,
            semanticIndexerProvider = { semanticIndexer },
            chatApiProvider = { chatApi },
            openCodeSessionIdProvider = { openCodeSessionId },
        )
    }
    val stickyNoteStore by lazy { com.simplechat.app.notes.StickyNoteStore(app) }
    val adventureStore by lazy { com.simplechat.app.adventure.AdventureStore(app) }
    val medicationStore by lazy { com.simplechat.app.medication.MedicationStore(app) }

    val database: AppDatabase by lazy { AppDatabase.build(app) }

    val embeddingApi by lazy { com.simplechat.app.embedding.EmbeddingApi(httpClient) }
    val semanticIndexer by lazy {
        com.simplechat.app.embedding.SemanticIndexer(
            db = database,
            memoryStates = memoryStore.flow,
            vectorStore = com.simplechat.app.embedding.SqliteVectorStore(app),
            api = embeddingApi,
            configFlow = mediaConfigStore.flow,
        )
    }

    val mediaApi by lazy { com.simplechat.app.media.MediaApi(httpClient.newBuilder()) }

    val imageHistoryStore by lazy { com.simplechat.app.media.ImageHistoryStore(app.filesDir) }

    val customStickerStore by lazy {
        com.simplechat.app.stickers.CustomStickerStore(app.filesDir) { com.simplechat.app.ui.chat.clearStickerBitmapCache() }
    }
    internal val stickerTemplates by lazy { com.simplechat.app.media.StickerTemplateStore(app.filesDir) }

    val visualVaultStore by lazy {
        com.simplechat.app.media.VisualVaultStore(
            context = app,
            rewardStore = rewardStore,
            defaultCharacterName = { settingsStore.resolvedAssistantName(app) },
            characterNameFlow = settingsStore.resolvedAssistantNameFlow(app),
        )
    }

    /** 长期记忆、便签板、每日打卡、每周手账周刊、生图历史、视觉素材库与自制贴纸进出备份（导出 / 导入都经 [chatRepository]）。 */
    private val personalBackup by lazy {
        com.simplechat.app.data.PersonalBackup(
            context = app,
            memory = memoryStore,
            medication = medicationStore,
            reward = rewardStore,
            zine = zineStore,
            imageHistory = imageHistoryStore,
            onImageHistoryRestored = { imageGenerationController.reloadAfterRestore() },
            visualVault = visualVaultStore,
            customStickers = customStickerStore,
            assets = com.simplechat.app.data.PersonalAssetStore(app, settingsStore, mcpStore, tokenLedgerStore),
            stickyNotes = stickyNoteStore,
            warehouse = memoryWarehouseStore,
        )
    }

    val zineStore by lazy { com.simplechat.app.zine.ZineStore(app) }
    val zineGenerator by lazy {
        com.simplechat.app.zine.ZineGenerator(
            context = app,
            zineStore = zineStore,
            database = database,
            memoryStore = memoryStore,
            medicationStore = medicationStore,
            rewardStore = rewardStore,
            settingsStore = settingsStore,
            mediaConfigStore = mediaConfigStore,
            chatApi = chatApi,
            openCodeSessionId = openCodeSessionId,
            scope = imageTaskScope,
            mediaApi = mediaApi,
            stickyNoteStore = stickyNoteStore,
            adventureStore = adventureStore,
            onImageGenerated = { model, refCount, costFen ->
                tokenLedgerStore.appendImage(
                    com.simplechat.app.balance.ImageUsageEntry(
                        id = "zine-${java.util.UUID.randomUUID()}",
                        model = model,
                        source = "zine",
                        referenceCount = refCount,
                        estimatedCostFen = costFen,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            },
        )
    }

    val chatRepository: ChatRepository by lazy {
        ChatRepository(
            database,
            app,
            personalBackup,
            speechTableSummaryCache,
            semanticIndexer,
            branchLabelStore = branchLabelStore,
            condenseCache = speechCondenseCache,
            speechCondenser = speechCondenser,
            stickyNoteStore = stickyNoteStore,
            adventureStore = adventureStore,
        )
    }

    private val imageTaskScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val imageGenerationController by lazy {
        com.simplechat.app.media.ImageGenerationController(
            historyStore = imageHistoryStore,
            scope = imageTaskScope,
            config = { mediaConfigStore.flow.first() },
            materialize = { image -> withContext(Dispatchers.IO) {
                com.simplechat.app.data.AttachmentFiles.materialize(app, image)
            } },
            generateWithOptions = { config, prompt, references, options ->
                mediaApi.generateImage(config, prompt, references, options)
            },
            onChanged = { record -> chatRepository.applyImageGeneration(record) },
            saveChatSticker = { image, label -> customStickerStore.saveChatSticker(app, image, label) },
            onSucceeded = { record ->
                tokenLedgerStore.appendImage(
                    com.simplechat.app.balance.ImageUsageEntry(
                        id = record.id,
                        model = record.imageModel,
                        source = record.usageSource,
                        referenceCount = record.referenceImages.size,
                        transparent = record.options.transparent,
                        estimatedCostFen = record.estimatedCostFen,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            },
            filterPendingSync = { records -> chatRepository.filterUnsyncedImageGenerations(records) },
        )
    }

    val backgroundTasks: com.simplechat.app.system.BackgroundTaskCoordinator by lazy {
        com.simplechat.app.system.BackgroundTaskCoordinator(
            context = app,
            settingsStore = settingsStore,
            imageGenerationController = imageGenerationController,
        )
    }

    private val voiceCallSessionDelegate = lazy {
        com.simplechat.app.system.VoiceCallSession(
            context = app,
            settingsStore = settingsStore,
            mediaConfigStore = mediaConfigStore,
        )
    }
    val voiceCallSession: com.simplechat.app.system.VoiceCallSession by voiceCallSessionDelegate
    val isVoiceCallSessionInitialized: Boolean get() = voiceCallSessionDelegate.isInitialized()

    val rewardStore by lazy { com.simplechat.app.medication.RewardStore(app) }
    val rewardEngine by lazy {
        com.simplechat.app.medication.RewardEngine(
            store = rewardStore,
            config = { mediaConfigStore.flow.first().forRewardDrawing() },
            generate = { config, prompt, references, options ->
                mediaApi.generateImage(config, prompt, references, options).also { output ->
                    tokenLedgerStore.appendImage(
                        com.simplechat.app.balance.ImageUsageEntry(
                            id = "reward-${java.util.UUID.randomUUID()}",
                            model = config.imageModel,
                            source = "reward",
                            referenceCount = references.size,
                            transparent = options.transparent,
                            estimatedCostFen = com.simplechat.app.media.ImageOptions.estimatedCostFen(
                                references.size, options, com.simplechat.app.media.ImageOptions.pricingModel(config), output,
                            ),
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            },
            scope = imageTaskScope,
            checkedDays = { medicationStore.read().streakDays },
            weather = { day, place ->
                // 查那一晚提醒钟点的天气；任何失败都当「没查到」，少一句天气照样画
                try {
                    val now = java.time.ZonedDateTime.now()
                    val at = com.simplechat.app.medication.MedicationSchedule
                        .reminderAt(day, now, medicationStore.read().reminderTime)
                    weatherApi.forecast(place, at)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            },
        )
    }
    val weatherApi by lazy { com.simplechat.app.medication.OpenMeteo(httpClient) }

    /**
     * OpenCode Go 的路由标识（`x-opencode-session`），按安装持久化，冷启动保持稳定。
     */
    val openCodeSessionId: String by lazy { com.simplechat.app.data.SessionIdStore(app).getOrCreate() }

    /** 单一事实源设置目录、脱敏诊断与提案事务执行引擎（按需惰性初始化，零冷启负担）。 */
    val settingsCatalogEngine: com.simplechat.app.settings.catalog.SettingsCatalogEngine by lazy {
        com.simplechat.app.settings.catalog.SettingsCatalogExecutor(app, this)
    }

    /** 独立隔离的「设置助手」控制器（纯内存临时会话，不写入主聊天记录与记忆）。 */
    val settingsAssistantController: com.simplechat.app.settings.assistant.SettingsAssistantController by lazy {
        com.simplechat.app.settings.assistant.SettingsAssistantController(
            engine = settingsCatalogEngine,
            chatApi = chatApi,
            settingsStore = settingsStore,
            openCodeSessionId = openCodeSessionId,
            tokenLedgerStore = tokenLedgerStore,
            scope = imageTaskScope,
        )
    }
}
