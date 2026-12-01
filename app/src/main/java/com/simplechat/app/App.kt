package com.simplechat.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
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
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.ui.common.ProcessMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

class App : Application() {

    lateinit var container: AppContainer
        private set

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
        com.simplechat.app.checkin.CheckInReminder.init(this)

        // 把 v1.7 之前留在 DataStore 里的**明文** API Key 就地加密。
        // 一次性动作，放在进程启动时做，不与任何界面竞争。
        CoroutineScope(Dispatchers.IO).launch {
            try {
                container.settingsStore.migrateLegacyApiKey()
            } catch (_: IllegalStateException) {
                // Failed encryption leaves legacy settings intact; editing a key can retry later.
                android.util.Log.w("SimpleChat", "Connection migration deferred: Keystore unavailable")
            }
            // 跨会话检索的全文索引与语义向量索引：升级后的首次回填与上次没追平的积压，都在后台慢慢做。
            container.chatRepository.searchIndexer.request()
            container.semanticIndexer.request()
            container.chatRepository.cleanOrphanAttachments()
            container.speechCache.prune()
            container.speechTableSummaryCache.prune()
        }
        // 后台预生成日夜两张 96×96 纸纹小图，避免首次切换深浅色时在主线程同步计算噪声。
        CoroutineScope(Dispatchers.Default).launch {
            com.simplechat.app.ui.common.PaperGrain.warmAll()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            com.simplechat.app.ui.common.CrayonBorderMasks.clear()
            com.simplechat.app.ui.common.ConversationAvatarCache.clear()
            com.simplechat.app.ui.chat.clearStickerBitmapCache()
            com.simplechat.app.ui.markdown.MermaidSnapshots.evictAll()
            com.simplechat.app.ui.markdown.CodeHighlightCache.clear()
            if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                com.simplechat.app.ui.markdown.clearMarkdownStateCache()
            }
        }
    }
}

/**
 * 手写依赖容器。不引入 Hilt / Koin —— 依赖少到这程度，框架是负担。
 * 各 Store 与 Repository 随里程碑逐步填充。
 */
class AppContainer(private val app: Application) {

    val json: Json by lazy { ChatApi.defaultJson() }

    val httpClient: OkHttpClient by lazy { ChatApi.defaultClient() }

    private val sseClient: SseClient by lazy { SseClient(httpClient, json) }

    private val anthropicApi: AnthropicApi by lazy { AnthropicApi(httpClient, json) }

    val chatApi: ChatApi by lazy { ChatApi(httpClient, sseClient, anthropicApi, json) }

    val settingsStore: SettingsStore by lazy { SettingsStore(app) }
    private val balanceStore by lazy { MonetwlBalanceStore(app) }
    /** 每次成功查询后的余额快照，额度监控的趋势与预测都由它推出。 */
    internal val balanceSnapshots: BalanceSnapshots by lazy { BalanceSnapshotStore(app) }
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
    val mediaConfigStore by lazy { com.simplechat.app.media.MediaConfigStore(app) }
    val speechCache by lazy { com.simplechat.app.media.CloudSpeechCache.default(app) }
    val speechTableSummaryCache by lazy {
        com.simplechat.app.media.SpeechTableSummaryCache.default(app) { id ->
            database.messageDao().findExistingId(id) != null
        }
    }
    internal val speechTableSummarizer by lazy {
        com.simplechat.app.media.FlashSpeechTableSummarizer.fromChatApi(
            settingsStore = settingsStore,
            chatApi = chatApi,
            openCodeSessionId = openCodeSessionId,
            cache = speechTableSummaryCache,
        )
    }
    val memoryStore by lazy { com.simplechat.app.memory.MemoryStore(app) }
    val memoryEngine by lazy { com.simplechat.app.memory.MemoryEngine(memoryStore) { semanticIndexer } }
    val checkInStore by lazy { com.simplechat.app.checkin.CheckInStore(app) }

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

    /** 长期记忆与每日打卡进出备份（导出 / 导入都经 [chatRepository]）。 */
    private val personalBackup by lazy {
        com.simplechat.app.data.PersonalBackup(app, memoryStore, checkInStore, rewardStore)
    }

    val chatRepository: ChatRepository by lazy {
        ChatRepository(database, app, personalBackup, speechTableSummaryCache, semanticIndexer)
    }

    private val imageTaskScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val imageGenerationController by lazy {
        com.simplechat.app.media.ImageGenerationController(
            historyStore = com.simplechat.app.media.ImageHistoryStore(app.filesDir),
            scope = imageTaskScope,
            config = { mediaConfigStore.flow.first() },
            materialize = { image -> withContext(Dispatchers.IO) {
                com.simplechat.app.data.AttachmentFiles.materialize(app, image)
            } },
            generate = { config, prompt, references -> com.simplechat.app.media.MediaApi().generateImage(config, prompt, references) },
            onChanged = { record -> chatRepository.applyImageGeneration(record) },
        )
    }

    val rewardStore by lazy { com.simplechat.app.checkin.RewardStore(app) }
    val rewardEngine by lazy {
        com.simplechat.app.checkin.RewardEngine(
            store = rewardStore,
            config = { mediaConfigStore.flow.first() },
            generate = { config, prompt, references, options ->
                com.simplechat.app.media.MediaApi().generateImage(config, prompt, references, options)
            },
            scope = imageTaskScope,
            checkedDays = { checkInStore.read().records.keys },
            weather = { day, place ->
                // 查那一晚提醒钟点的天气；任何失败都当「没查到」，少一句天气照样画
                try {
                    val now = java.time.ZonedDateTime.now()
                    val at = com.simplechat.app.checkin.CheckInSchedule
                        .reminderAt(day, now, checkInStore.read().reminderTime)
                    weatherApi.forecast(place, at)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            },
        )
    }
    val weatherApi by lazy { com.simplechat.app.checkin.OpenMeteo() }

    /**
     * OpenCode Go 的路由标识（`x-opencode-session`），安装级稳定即可。
     * 后续会持久化到 DataStore，避免每次启动变化。
     */
    val openCodeSessionId: String by lazy { java.util.UUID.randomUUID().toString() }
}
