package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry
import kotlinx.coroutines.delay

internal val LocalSettingsHighlight = staticCompositionLocalOf<String?> { null }

@Composable
internal fun Modifier.settingHighlight(label: String, key: String?): Modifier {
    val target = LocalSettingsHighlight.current ?: return this
    val descriptor = SettingsCatalogRegistry.descriptor(target)
    if (key != target && label != descriptor?.titleZh && label != descriptor?.titleEn) return this
    return pulseSettingIntoView(target)
}

@Composable
internal fun Modifier.pulseSettingIntoView(request: Any, settleMillis: Long = 180, onFinished: () -> Unit = {}): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val strength = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(request) {
        delay(settleMillis)
        requester.bringIntoView()
        repeat(2) {
            strength.animateTo(.28f, androidx.compose.animation.core.tween(300))
            strength.animateTo(0f, androidx.compose.animation.core.tween(550))
        }
        onFinished()
    }
    return this.bringIntoViewRequester(requester).background(MaterialTheme.colorScheme.primary.copy(alpha = strength.value))
}
