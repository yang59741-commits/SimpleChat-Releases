package com.simplechat.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.RemoteModelInfo
import com.simplechat.app.net.chatBaseUrl
import com.simplechat.app.net.isLocalGateway

/** One in-memory draft per preset. Never save a secret in a Bundle or reuse it on another endpoint. */
internal class QuickSetupDraft(val provider: ProviderKind) {
    var url by mutableStateOf(provider.defaultBaseUrl)
        private set
    var key by mutableStateOf("")
        private set
    var model by mutableStateOf(provider.defaultModel)
    var models by mutableStateOf<List<RemoteModelInfo>>(emptyList())
        private set
    var error by mutableStateOf<Int?>(null)
    var tested by mutableStateOf(false)
        private set

    val keyOptional: Boolean get() = isLocalGateway(url)

    fun changeEndpoint(value: String, allowLanHttp: Boolean = false) {
        val updated = chatBaseUrl(value, allowLanHttp).trimEnd('/')
        if (url == updated) return
        url = updated
        key = ""
        model = provider.defaultModel
        resetTest()
    }

    fun changeKey(value: String) {
        val updated = value.trim()
        if (key == updated) return
        key = updated
        resetTest()
    }

    fun resetTest() {
        tested = false
        error = null
        models = emptyList()
    }

    fun showModels(fetched: List<RemoteModelInfo>) {
        models = fetched.filter { it.id.isNotBlank() && it.id.none(Char::isISOControl) }.distinctBy { it.id }
        tested = true
        if (model == provider.defaultModel && models.isNotEmpty() && models.none { it.id == model }) {
            model = models.singleOrNull()?.id.orEmpty()
        }
    }
}
