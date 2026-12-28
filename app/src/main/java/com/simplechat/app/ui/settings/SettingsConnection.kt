package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.userMessage
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun rememberSettingsConnection(
    container: AppContainer,
    stored: StoredSettings,
    scope: CoroutineScope,
): SettingsConnection {
    // 切换连接、协议或任一密钥后，取消旧测试并隔离它的结果。
    val testCredentials = stored.activeCredentials()
    val testScope = key(stored.activeProfileId, stored.providerId, stored.baseUrl, stored.apiStyleId, testCredentials) {
        rememberCoroutineScope()
    }
    return remember(container, scope, testScope) { SettingsConnection(container, scope, testScope) }
}

internal class SettingsConnection(
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val testScope: CoroutineScope,
) {
    private val store = container.settingsStore
    var testing by mutableStateOf(false)
        private set
    var testResult by mutableStateOf<String?>(null)
        private set
    var lastFetchedModelCount by mutableStateOf<Int?>(null)
        private set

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

    fun fetchActiveProfileModels(stored: StoredSettings, provider: ProviderKind) {
        val testCredentials = stored.activeCredentials()
        if (testing) return
        testing = true
        testResult = null
        lastFetchedModelCount = null
        val profileId = stored.activeProfileId
        val baseUrl = stored.baseUrl.ifBlank { provider.defaultBaseUrl }
        val style = stored.resolvedApiStyle
        testScope.launch {
            try {
                val result = container.chatApi.fetchModelMetadata(
                    baseUrl = baseUrl,
                    credentials = testCredentials,
                    style = style,
                )
                val current = store.currentOrDefault()
                if (current.activeProfileId == profileId && current.activeCredentials() == testCredentials &&
                    current.resolvedApiStyle == style && current.baseUrl.ifBlank { provider.defaultBaseUrl } == baseUrl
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
                        onSuccess = { Res.get(R.string.quick_setup_count, it.size) },
                        onFailure = { Res.get(R.string.api_test_failed, modelDirectoryFailure(it)) },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                testResult = Res.get(R.string.api_directory_save_failed)
            } finally {
                testing = false
            }
        }
    }

    @Composable
    fun ModelsPanel(stored: StoredSettings, provider: ProviderKind) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            ApiModelsPage(
                stored = stored,
                provider = provider,
                fetching = testing,
                fetchMessage = testResult,
                fetchFailed = testResult != null && lastFetchedModelCount == null,
                onFetchModels = { fetchActiveProfileModels(stored, provider) },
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
    }
}
