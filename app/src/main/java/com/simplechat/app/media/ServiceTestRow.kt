package com.simplechat.app.media

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.DeepSeekSearch
import com.simplechat.app.net.GatewayHttpException
import com.simplechat.app.net.WebSearchEngine
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.net.httpErrorText
import com.simplechat.app.net.networkText
import com.simplechat.app.ui.settings.SettingsActionRow
import java.io.IOException
import kotlinx.coroutines.CancellationException

/** 结果只属于被测草稿，留在操作行，避免滚动到页面最底部才能看到。 */
@Composable
internal fun ServiceTestRow(
    draft: MediaConfig,
    label: String,
    enabled: Boolean,
    perform: (suspend () -> Unit) -> Unit,
    hint: String? = null,
    missing: String? = null,
    test: suspend () -> String,
) {
    val resources = LocalResources.current
    var testing by remember { mutableStateOf(false) }
    var result by remember(draft) { mutableStateOf<String?>(null) }
    SettingsActionRow(
        label = if (testing) stringResource(R.string.api_testing) else label,
        hint = result ?: missing,
        help = hint,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        collapseLongHint = false,
        enabled = enabled && missing == null && !testing,
        onClick = {
            perform {
                testing = true
                result = null
                try {
                    result = test()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val reason = when (error) {
                        is AppTextException -> error.text.resolve()
                        is GatewayHttpException -> httpErrorText(error.code, null)
                        is IOException -> error.networkText()
                        else -> resources.getString(R.string.services_failed)
                    }
                    result = resources.getString(R.string.api_test_failed, reason)
                } finally {
                    testing = false
                }
            }
        },
    )
}

internal fun Context.directoryTestResult(models: List<String>, model: String): String {
    if (models.isEmpty()) throw AppTextException(R.string.media_err_empty_response)
    val label = when {
        model.isBlank() -> R.string.service_directory_count
        model.trim() in models -> R.string.service_directory_contains
        else -> R.string.service_directory_absent
    }
    return getString(label, models.size)
}

internal fun Context.searchTestResult(engine: WebSearchEngine, count: Int): String {
    val name = when (engine) {
        WebSearchProvider.TAVILY -> getString(R.string.services_search_provider_tavily)
        WebSearchProvider.BOCHA -> getString(R.string.services_search_provider_bocha)
        DeepSeekSearch -> "DeepSeek"
    }
    return getString(R.string.service_search_result, name, count)
}
