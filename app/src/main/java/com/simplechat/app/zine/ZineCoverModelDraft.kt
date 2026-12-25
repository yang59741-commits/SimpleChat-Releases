package com.simplechat.app.zine

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MonetwlCoverConfig
import com.simplechat.app.media.MonetwlCoverRoute
import com.simplechat.app.ui.settings.maskKey

internal fun MonetwlCoverRoute.matchesCover(saved: MonetwlCoverConfig?): Boolean =
    saved != null && profileId == saved.profileId && baseUrl == saved.baseUrl

/** 周刊只能切换已绑定站点的模型，不向它提供候选站点或替换地址。 */
internal fun List<MonetwlCoverRoute>.coverModelRoutes(
    saved: MonetwlCoverConfig?,
    manageConnections: Boolean,
): List<MonetwlCoverRoute> = if (manageConnections) this else filter { it.matchesCover(saved) }

internal class CoverConnectionDraft(
    routes: List<MonetwlCoverRoute>,
    saved: MonetwlCoverConfig?,
    val route: MonetwlCoverRoute?,
    val enteredKey: String,
) {
    // A replacement address must be selected explicitly, even if it is the only candidate.
    val showRoutePicker = routes.size > 1 || (routes.size == 1 && route == null)
    val sameRoute = route?.matchesCover(saved) == true
    val key = enteredKey.trim().ifEmpty { if (sameRoute) saved?.apiKey.orEmpty() else "" }
    val invalid = key.isNotEmpty() && !MonetwlCoverConfig.isValidKey(key)
    val maskedKey = key.takeIf { it.isNotEmpty() && !invalid }?.let(::maskKey)
    val changed = saved != null && route != null && (!sameRoute || key != saved.apiKey)
}

internal class CoverChannelSelection(
    config: MediaConfig,
    modelReady: Boolean,
    hasSavedRoute: Boolean,
    remove: Boolean,
    seedreamChoice: Boolean?,
) {
    val useSeedream = seedreamChoice ?: config.seedreamCoverEnabled
    val hasPrimary = !remove && (modelReady || (hasSavedRoute && config.monetwlCover?.isSupportedModel() == true))

    @StringRes
    val summaryRes = when {
        useSeedream && !config.seedreamCoverAvailable ->
            if (hasPrimary) R.string.zine_cover_save_monetwl_pending else R.string.zine_cover_save_seedream_pending
        hasPrimary && useSeedream -> R.string.zine_cover_save_both
        hasPrimary -> R.string.zine_cover_save_monetwl
        useSeedream -> R.string.zine_cover_save_seedream
        else -> R.string.zine_cover_save_off
    }
}
