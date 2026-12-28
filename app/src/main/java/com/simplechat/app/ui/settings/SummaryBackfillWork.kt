package com.simplechat.app.ui.settings

import androidx.compose.runtime.mutableStateOf
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.ConversationSummaries
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal object SummaryBackfillWork {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val busy = mutableStateOf(false)
    val status = mutableStateOf<String?>(null)

    fun start(container: AppContainer, stored: StoredSettings) {
        val repository = container.chatRepository
        if (busy.value) return
        val connection = stored.auxiliaryConnection()
        if (connection == null) {
            status.value = Res.get(R.string.auxiliary_unavailable)
            return
        }
        busy.value = true
        status.value = null
        scope.launch {
            try {
                val model = connection.auxiliaryModel()
                val candidates = repository.staleSummaryCandidates("", 50)
                val eligible = candidates.mapNotNull { id ->
                    val material = repository.summaryMaterial(id) ?: return@mapNotNull null
                    val existing = repository.conversationSummary(id)?.takeIf { ConversationSummaries.matchesPath(material.second, it) }
                    if (ConversationSummaries.needsSummary(material.second, existing, minNew = 2)) {
                        Triple(id, material, existing)
                    } else null
                }
                if (eligible.isEmpty()) {
                    status.value = Res.get(R.string.settings_summaries_backfill_none)
                    return@launch
                }
                var updated = 0
                eligible.forEachIndexed { index, (id, material, existing) ->
                    status.value = Res.get(R.string.settings_summaries_backfill_running, index + 1, eligible.size)
                    val prompt = ConversationSummaries.material(material.first, existing?.summary, material.second)
                    val summary = container.chatApi.requestPlainText(
                        stored = connection,
                        model = model,
                        systemPrompt = ConversationSummaries.SYSTEM_PROMPT,
                        userPrompt = prompt,
                        maxTokens = 400,
                        temperature = 0.2,
                        openCodeSessionId = container.openCodeSessionId,
                    )
                    val parsed = summary?.let { ConversationSummaries.parse(it) }
                    if (parsed != null) {
                        val saved = repository.saveConversationSummary(
                            com.simplechat.app.db.ConversationSummaryEntity(
                                conversationId = id,
                                summary = parsed.summary,
                                keywords = parsed.keywords.joinToString("、"),
                                messageCount = material.second.size,
                                throughMessageId = material.second.last().id,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        if (saved) updated++
                    }
                }
                status.value = Res.get(R.string.sw_summary_result, model.displayName, updated, eligible.size - updated)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.value = Res.get(R.string.memory_op_failed)
            } finally {
                busy.value = false
            }
        }
    }
}
