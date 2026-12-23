package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * 网页链接抓取横幅独立作用域：通过 `snapshotFlow` + `"://"` 快速前置判断 + 120ms 防抖提取链接，
 * 普通打字全程零重组、零正则扫描。
 */
@Composable
internal fun rememberWebPageFetchBanner(
    vm: ChatViewModel,
    composer: ChatComposer,
    editId: String?,
    draftScope: CoroutineScope,
    httpClient: okhttp3.OkHttpClient,
    fetchingWebUrlState: MutableState<String?>,
    onAttachError: (String?) -> Unit,
    onPreview: (Attachment) -> Unit,
): (@Composable () -> Unit)? {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("web-page-import", android.content.Context.MODE_PRIVATE) }
    var allowProxy by remember { mutableStateOf(prefs.getBoolean("system-proxy", false)) }
    var attachedPages by remember(draftScope) { mutableStateOf(emptyMap<String, Attachment>()) }
    var dismissedFetchUrls by remember(draftScope) { mutableStateOf(emptySet<String>()) }
    var fetchingWebUrl by fetchingWebUrlState
    var draftWebUrls by remember(draftScope) { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(draftScope, composer) {
        snapshotFlow { splitDraft(composer.input.value).first }.collectLatest { text ->
            if (!text.contains("://")) {
                draftWebUrls = emptyList()
            } else {
                delay(120L)
                draftWebUrls = com.simplechat.app.data.WebPageExtractor.extractUrls(text)
            }
        }
    }

    val fetchingUrlInDraft = shouldKeepFetchingWebUrl(fetchingWebUrl, draftWebUrls)
    val pending = composer.pending.value
    LaunchedEffect(pending, draftWebUrls) {
        attachedPages = attachedPages.filter { (url, attachment) -> url in draftWebUrls && attachment in pending }
    }
    val activeFetchBannerUrl = activeWebFetchBannerUrl(fetchingWebUrl, draftWebUrls, dismissedFetchUrls + attachedPages.keys)
        ?: draftWebUrls.firstOrNull { it in attachedPages && it !in dismissedFetchUrls }

    LaunchedEffect(draftScope, fetchingWebUrl, fetchingUrlInDraft) {
        val url = fetchingWebUrl ?: return@LaunchedEffect
        if (!fetchingUrlInDraft) {
            fetchingWebUrl = null
            return@LaunchedEffect
        }
        val result = com.simplechat.app.data.WebPageExtractor.fetchAsAttachment(httpClient, url, allowProxy)
        if (fetchingWebUrl != url) return@LaunchedEffect
        fetchingWebUrl = null
        if (vm.currentConversationId.orEmpty() != composer.key ||
            composer.editing.value?.id != editId ||
            url !in com.simplechat.app.data.WebPageExtractor.extractUrls(composer.input.value)
        ) return@LaunchedEffect
        result.onSuccess { attachment ->
            composer.pending.value = composer.pending.value + attachment
            attachedPages = attachedPages + (url to attachment)
        }.onFailure { onAttachError(it.userMessage()) }
    }

    val bannerUrl = activeFetchBannerUrl ?: return null
    val attached = attachedPages[bannerUrl]
    return {
        WebPageFetchBanner(
            url = bannerUrl,
            allowProxy = allowProxy,
            onProxyChange = { allowProxy = it; prefs.edit().putBoolean("system-proxy", it).apply() },
            fetching = fetchingWebUrl == bannerUrl,
            attached = attached != null,
            onFetch = {
                if (attached != null) {
                    onPreview(attached)
                } else if (fetchingWebUrl == null && !vm.isSubmittingChatInput && composer.loaded) {
                    fetchingWebUrl = bannerUrl
                    onAttachError(null)
                }
            },
            onDismiss = {
                if (fetchingWebUrl == bannerUrl) fetchingWebUrl = null
                dismissedFetchUrls = dismissedFetchUrls + bannerUrl
            },
        )
    }
}
