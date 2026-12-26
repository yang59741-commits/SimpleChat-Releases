package com.simplechat.app.settings.catalog

import android.content.Context
import com.simplechat.app.AppContainer
import com.simplechat.app.balance.BalanceController
import com.simplechat.app.balance.BalanceMonitor
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.embedding.SemanticIndexer
import com.simplechat.app.mcp.McpStore
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.offline.OfflineAsrModelManager
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.zine.ZineStore
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置目录、脱敏诊断、提案校验与事务执行引擎实现。
 *
 * 严格遵循单写入口与副作用收敛原则：
 * - 所有写入只经各领域 Store / Reminder / Scheduler 官方方法；
 * - 应用前自动拍摄 [SettingsUndoSnapshot]，支持原地一键撤销与断连回退；
 * - 任何路径绝不返回明文 API Key / Token / URL 查询串。
 */
class SettingsCatalogExecutor(
    context: Context,
    private val settingsStore: SettingsStore,
    private val mediaConfigStore: MediaConfigStore,
    private val memoryStore: MemoryStore,
    private val mcpStore: McpStore,
    private val branchLabelStore: BranchLabelStore,
    private val medicationStore: MedicationStore,
    private val rewardStore: RewardStore,
    private val zineStore: ZineStore,
    private val chatRepository: ChatRepository,
    gatewayKeyPool: GatewayKeyPool,
    private val balanceController: BalanceController,
    deepSeekBalance: BalanceMonitor<DeepSeekBalance>,
    tokenLedgerStore: TokenLedgerStore,
    semanticIndexer: SemanticIndexer,
    private val offlineAsrModelManager: OfflineAsrModelManager,
    private val stickyNoteStore: StickyNoteStore? = null,
) : SettingsCatalogEngine {

    constructor(context: Context, container: AppContainer) : this(
        context = context,
        settingsStore = container.settingsStore,
        mediaConfigStore = container.mediaConfigStore,
        memoryStore = container.memoryStore,
        mcpStore = container.mcpStore,
        branchLabelStore = container.branchLabelStore,
        medicationStore = container.medicationStore,
        rewardStore = container.rewardStore,
        zineStore = container.zineStore,
        chatRepository = container.chatRepository,
        gatewayKeyPool = container.gatewayKeyPool,
        balanceController = container.balanceController,
        deepSeekBalance = container.deepSeekBalance,
        tokenLedgerStore = container.tokenLedgerStore,
        semanticIndexer = container.semanticIndexer,
        offlineAsrModelManager = container.offlineAsrModelManager,
        stickyNoteStore = container.stickyNoteStore,
    )

    private val appContext = context.applicationContext
    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var latestMediaConfig: MediaConfig? = null

    @Volatile
    private var latestNetworkPrefs: NetworkPreferences? = null

    @Volatile
    private var latestConnectivityUndo: SettingsUndoSnapshot? = null

    private val diagnostics = SettingsCatalogDiagnostics(
        appContext = appContext,
        gatewayKeyPool = gatewayKeyPool,
        balanceController = balanceController,
        deepSeekBalance = deepSeekBalance,
        tokenLedgerStore = tokenLedgerStore,
        semanticIndexer = semanticIndexer,
        loadReadEnvironment = ::loadReadEnvironment,
    )
    private val values = SettingsCatalogValues(
        appContext = appContext,
        branchLabelStore = branchLabelStore,
        gatewayKeyPool = gatewayKeyPool,
        balanceController = balanceController,
        semanticIndexer = semanticIndexer,
    )
    private val writer = SettingsCatalogWriter(
        appContext = appContext,
        settingsStore = settingsStore,
        memoryStore = memoryStore,
        mcpStore = mcpStore,
        branchLabelStore = branchLabelStore,
        medicationStore = medicationStore,
        rewardStore = rewardStore,
        zineStore = zineStore,
        chatRepository = chatRepository,
        balanceController = balanceController,
        semanticIndexer = semanticIndexer,
        offlineAsrModelManager = offlineAsrModelManager,
        stickyNoteStore = stickyNoteStore,
        updateMediaConfig = ::updateMediaConfig,
        updateNetworkPrefs = ::updateNetworkPrefs,
    )

    init {
        warmScope.launch {
            runCatching { mediaConfigStore.flow.collect { latestMediaConfig = it } }
        }
        warmScope.launch {
            runCatching { NetworkRouting.flow.collect { latestNetworkPrefs = it } }
        }
    }

    override val medicationPrivacyEnabled: Boolean get() = medicationStore.read().privacyEnabled

    override fun allDescriptors(): List<SettingDescriptor> =
        if (medicationPrivacyEnabled) SettingsCatalogRegistry.all.filterNot { it.concernsMedication }
        else SettingsCatalogRegistry.all

    override fun descriptor(key: String): SettingDescriptor? = SettingsCatalogRegistry.descriptor(key)
        ?.takeUnless { it.concernsMedication && medicationPrivacyEnabled }

    override fun containsCredential(text: String): Boolean = SettingsCatalogLogic.containsCredential(text)

    override fun lastConnectivityUndo(): SettingsUndoSnapshot? = latestConnectivityUndo

    override fun clearLastConnectivityUndo() {
        latestConnectivityUndo = null
    }

    override fun search(
        query: String,
        category: SettingCategory?,
        limit: Int,
        ctx: SettingsAssistantContext,
    ): List<SettingCatalogSearchHit> {
        val candidates = allDescriptors().let { all ->
            if (category == null) all else all.filter { it.category == category }
        }
        val stored = settingsStore.currentOrDefault()
        val media = latestMediaConfig ?: MediaConfig()
        val network = latestNetworkPrefs ?: NetworkPreferences()
        val memory = memoryStore.cachedStateOrNull() ?: MemoryState()
        val mcp = mcpStore.servers.value
        val medication = runCatching { medicationStore.read() }.getOrDefault(MedicationState())
        val reward = runCatching { rewardStore.read().settings }.getOrDefault(RewardSettings())
        val zine = zineStore.flow.value
        val stickyNotes = stickyNoteStore?.flow?.value ?: StickyNoteState()
        val offlinePrefs = offlineAsrModelManager.preferences.value
        val offlineState = offlineAsrModelManager.state.value

        val scored = candidates.mapNotNull { desc ->
            val score = SettingsCatalogLogic.scoreDescriptor(desc, query)
            if (score <= 0f) null else desc to score
        }.sortedWith(compareByDescending<Pair<SettingDescriptor, Float>> { it.second }.thenBy { it.first.key })
            .take(limit.coerceIn(1, 30))

        return scored.map { (desc, score) ->
            val display = values.quickDisplayFor(
                desc = desc,
                stored = stored,
                media = media,
                network = network,
                memory = memory,
                mcp = mcp,
                medication = medication,
                reward = reward,
                zine = zine,
                offlinePrefs = offlinePrefs,
                offlineState = offlineState,
                ctx = ctx,
                stickyNotes = stickyNotes,
            )
            SettingCatalogSearchHit(descriptor = desc, currentDisplay = display, score = score)
        }
    }

    override suspend fun readSnapshots(
        keys: List<String>?,
        categories: List<SettingCategory>?,
        ctx: SettingsAssistantContext,
    ): List<SettingValueSnapshot> = withContext(Dispatchers.IO) {
        val targetDescriptors = when {
            !keys.isNullOrEmpty() -> keys.mapNotNull(SettingsCatalogRegistry::descriptor).distinctBy { it.key }
            !categories.isNullOrEmpty() -> categories.flatMap(SettingsCatalogRegistry::byCategory).distinctBy { it.key }
            else -> SettingsCatalogRegistry.all
        }
        val env = loadReadEnvironment(ctx)
        targetDescriptors.filterNot { env.medication.privacyEnabled && it.concernsMedication }
            .map { desc -> values.buildSnapshot(desc, env) }
    }

    override suspend fun readDiagnosticsJson(ctx: SettingsAssistantContext): String =
        diagnostics.readDiagnosticsJson(ctx)

    override suspend fun runHealthCheck(ctx: SettingsAssistantContext): List<SettingHealthItem> =
        diagnostics.runHealthCheck(ctx)

    override suspend fun buildProposal(
        requests: List<SettingChangeRequest>,
        summary: String,
        ctx: SettingsAssistantContext,
    ): SettingsChangeProposal = withContext(Dispatchers.IO) {
        buildSettingsProposal(requests, summary, loadReadEnvironment(ctx), values, appContext)
    }

    override suspend fun applyProposal(
        proposal: SettingsChangeProposal,
        selectedItemIds: Set<String>,
    ): SettingsProposalApplyResult = withContext(Dispatchers.IO) {
        val chosen = proposal.items.filter { it.id in selectedItemIds }
        if (chosen.isEmpty()) {
            return@withContext SettingsProposalApplyResult(appliedCount = 0, skippedReasons = listOf("未勾选任何变更项。"))
        }

        val ctx = SettingsAssistantContext(activeConversationId = proposal.conversationId)
        val envBefore = loadReadEnvironment(ctx)
        val rollbackEntries = mutableListOf<SettingRollbackEntry>()
        val skipped = mutableListOf<String>()
        var appliedCount = 0
        var hasConnectivityChange = false

        for (item in chosen.sortedBy { settingsWriteOrder(it.key) }) {
            val desc = SettingsCatalogRegistry.descriptor(item.key)
            if (desc == null || !desc.isWritable) {
                skipped += "${item.title}：安全拦截（不可写项）"
                continue
            }
            if (containsCredential(item.newValueRaw)) {
                skipped += "${item.title}：安全拦截（含疑似密钥内容）"
                continue
            }
            try {
                val stored = settingsStore.flow.first()
                val live = envBefore.copy(stored = stored, convModelLock = proposal.conversationId?.let(branchLabelStore::modelLockFor))
                val target = item.profileTarget ?: live.profileTarget(item.key, item.scope, item.newValueRaw)
                val before = if (target == null) live else live.forTarget(target)
                val lockingConversation = item.key == Keys.API_CONVERSATION_MODEL_LOCK
                val (prevRaw, prevDisplay) = values.readRawAndDisplayForScope(desc, item.scope, item.newValueRaw, if (lockingConversation) live else before)
                writer.applySingleWrite(
                    key = desc.key,
                    rawValue = item.newValueRaw,
                    scope = item.scope,
                    conversationId = proposal.conversationId,
                    stored = stored,
                    target = target,
                )
                rollbackEntries += SettingRollbackEntry(
                    key = desc.key,
                    scope = item.scope,
                    conversationId = proposal.conversationId,
                    previousRawValue = if (item.key == Keys.API_OFF_THINKING_AS_LOW) {
                        before.stored.activeProfile?.offThinkingAsLow?.toString() ?: "AUTO"
                    } else prevRaw,
                    title = item.title,
                    previousDisplay = prevDisplay,
                    profileTarget = if (lockingConversation) null else target,
                    previousActiveProfileId = stored.activeProfileId.takeIf {
                        item.key == Keys.API_MODEL && item.scope == SettingScope.GLOBAL && it != target?.profileId
                    },
                )
                appliedCount++
                if (desc.isConnectivityCritical) hasConnectivityChange = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                skipped += "${item.title}：写入失败（${error.message ?: "未知错误"}）"
            }
        }

        val undoSnapshot = if (rollbackEntries.isNotEmpty()) {
            SettingsUndoSnapshot(
                id = UUID.randomUUID().toString(),
                summary = proposal.summary,
                entries = rollbackEntries,
                isConnectivityCritical = hasConnectivityChange,
            )
        } else null

        if (undoSnapshot != null && hasConnectivityChange) {
            latestConnectivityUndo = undoSnapshot
        }

        SettingsProposalApplyResult(
            appliedCount = appliedCount,
            skippedReasons = skipped,
            undoSnapshot = undoSnapshot,
        )
    }

    override suspend fun undo(snapshot: SettingsUndoSnapshot): Boolean = withContext(Dispatchers.IO) {
        if (snapshot.entries.isEmpty()) return@withContext false
        var allSucceeded = true
        for (entry in snapshot.entries.asReversed()) {
            val desc = SettingsCatalogRegistry.descriptor(entry.key)
            if (desc == null || !desc.isWritable) {
                allSucceeded = false
                continue
            }
            try {
                val target = entry.profileTarget
                val stored = settingsStore.flow.first()
                if (target != null) require(stored.providerProfiles.any { it.id == target.profileId }) { "原连接已移除" }
                if (entry.key == Keys.API_MODEL && entry.scope == SettingScope.GLOBAL && target != null) {
                    settingsStore.restoreProfileModel(target.profileId, entry.previousRawValue.substringAfter("::"), entry.previousActiveProfileId)
                } else {
                    writer.applySingleWrite(entry.key, entry.previousRawValue, entry.scope, entry.conversationId, stored, target)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                allSucceeded = false
            }
        }
        if (allSucceeded && latestConnectivityUndo?.id == snapshot.id) {
            latestConnectivityUndo = null
        }
        allSucceeded
    }

    private suspend fun loadReadEnvironment(ctx: SettingsAssistantContext): SettingsReadEnvironment {
        val stored = runCatching { settingsStore.flow.first() }.getOrElse { settingsStore.currentOrDefault() }
        val media = runCatching { mediaConfigStore.flow.first() }.getOrElse { latestMediaConfig ?: MediaConfig() }
            .also { latestMediaConfig = it }
        val network = runCatching { NetworkRouting.flow.first() }.getOrElse { latestNetworkPrefs ?: NetworkPreferences() }
            .also { latestNetworkPrefs = it }
        val memory = runCatching { memoryStore.read() }.getOrElse { memoryStore.cachedStateOrNull() ?: MemoryState() }
        val mcp = mcpStore.servers.value
        val medication = runCatching { medicationStore.read() }.getOrDefault(MedicationState())
        val reward = runCatching { rewardStore.read().settings }.getOrDefault(RewardSettings())
        val zine = runCatching { zineStore.read() }.getOrElse { zineStore.flow.value }
        val stickyNotes = stickyNoteStore?.let { store ->
            runCatching { store.read() }.getOrElse { store.flow.value }
        } ?: StickyNoteState()
        val offlinePrefs = offlineAsrModelManager.preferences.value
        val offlineState = offlineAsrModelManager.state.value
        val studioWatermark = readStudioWatermark(appContext)
        val balanceAutoRefresh = balanceController.state.value.autoRefresh
        val notificationsAllowed = runCatching { MedicationReminder.canPostNotifications(appContext) }.getOrDefault(true)

        val convId = ctx.activeConversationId?.takeIf { it.isNotBlank() }
        val convModelLock = convId?.let { branchLabelStore.modelLockFor(it) }
        val convContextCap = convId?.let { branchLabelStore.contextCapFor(it) }
        val convCompactionMode = convId?.let { branchLabelStore.compactionModeFor(it) }
        val convEntity = convId?.let { runCatching { chatRepository.findConversation(it) }.getOrNull() }
        val enabledPresets = convId?.let { runCatching { chatRepository.getEnabledPresetIds(it) }.getOrDefault(emptyList()) }
            .orEmpty()
        val allPresets = runCatching { chatRepository.observePresets().first() }.getOrDefault(emptyList())

        return SettingsReadEnvironment(
            ctx = ctx,
            stored = stored,
            media = media,
            network = network,
            memory = memory,
            mcp = mcp,
            medication = medication,
            reward = reward,
            zine = zine,
            offlinePrefs = offlinePrefs,
            offlineState = offlineState,
            imageStudioWatermark = studioWatermark,
            balanceAutoRefresh = balanceAutoRefresh,
            notificationsAllowed = notificationsAllowed,
            convModelLock = convModelLock,
            convContextCap = convContextCap,
            convCompactionMode = convCompactionMode,
            conversationTitle = convEntity?.title ?: ctx.activeConversationTitle,
            conversationSystemPrompt = convEntity?.systemPrompt,
            enabledPresetIds = enabledPresets,
            allPresets = allPresets,
            stickyNotes = stickyNotes,
        )
    }

    private suspend fun updateMediaConfig(transform: (MediaConfig) -> MediaConfig): MediaConfig {
        val current = mediaConfigStore.flow.first()
        val updated = transform(current)
        mediaConfigStore.save(updated, chatProfileId = null)
        latestMediaConfig = updated
        return updated
    }

    private suspend fun updateNetworkPrefs(transform: (NetworkPreferences) -> NetworkPreferences) {
        val current = NetworkRouting.flow.first()
        val updated = transform(current)
        NetworkRouting.save(updated)
        latestNetworkPrefs = updated
    }

    companion object {
        private const val IMAGE_STUDIO_PREFS = "image_studio_prefs"
        private const val IMAGE_STUDIO_WATERMARK_KEY = "watermark"

        internal fun readStudioWatermark(context: Context): Boolean = runCatching {
            context.getSharedPreferences(IMAGE_STUDIO_PREFS, Context.MODE_PRIVATE)
                .getBoolean(IMAGE_STUDIO_WATERMARK_KEY, true)
        }.getOrDefault(true)

        internal fun writeStudioWatermark(context: Context, enabled: Boolean) {
            context.getSharedPreferences(IMAGE_STUDIO_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(IMAGE_STUDIO_WATERMARK_KEY, enabled)
                .apply()
        }
    }
}
