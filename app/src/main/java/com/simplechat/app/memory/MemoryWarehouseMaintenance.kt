package com.simplechat.app.memory

import android.util.Log
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull

/** 在应用内串行处理仓库。聊天开始、切换会话、暂停记忆时取消本轮等待或请求。 */
internal suspend fun MemoryEngine.maintainWarehouse(
    api: ChatApi,
    openCodeSessionId: String,
    availability: Flow<Pair<String, StoredSettings>?>,
) {
    val warehouse = warehouseStore ?: return
    availability.collectLatest { context ->
        val (conversationId, stored) = context ?: return@collectLatest
        try {
            // 一批提交后由仓库变化触发下一批，空仓或失败时不轮询。
            warehouse.flow.collect { state ->
                val now = System.currentTimeMillis()
                if (MemoryWarehouseIntake.ready(state, now) && MemoryWarehouseIntake.connection(stored) != null) {
                    delay(5_000L)
                    if (MemoryWarehouseIntake.distill(memoryStore, stored, api, conversationId, openCodeSessionId)) return@collect
                }
                if (MemoryTiering.canAutoCompress(state, now)) {
                    delay(60_000L)
                    withTimeoutOrNull(120_000L) {
                        compressWarehouseNow(
                            stored = stored,
                            manual = false,
                            chatApi = api,
                            openCodeSessionId = openCodeSessionId,
                            conversationId = conversationId,
                        )
                    } ?: warehouse.recordCompressionFailure()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Log.w("SimpleChatMemory", "仓库读写失败，已停止本轮整理。")
        }
    }
}
