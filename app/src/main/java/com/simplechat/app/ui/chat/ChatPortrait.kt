package com.simplechat.app.ui.chat

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.R
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.lampGlow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.guide.GuidePose
import com.simplechat.app.ui.guide.LocalGuidePortrait
import com.simplechat.app.ui.guide.rememberTimePose
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay

enum class PortraitActivity { Idle, Thinking, Searching, Reading, Painting, Sad, Happy, Wink }

@DrawableRes
internal fun portraitDrawableRes(activity: PortraitActivity): Int? = when (activity) {
    PortraitActivity.Idle -> null
    PortraitActivity.Thinking -> R.drawable.portrait_alie_thinking
    PortraitActivity.Searching -> R.drawable.portrait_alie_searching
    PortraitActivity.Reading -> R.drawable.portrait_alie_reading
    PortraitActivity.Painting -> R.drawable.portrait_alie_painting
    PortraitActivity.Sad -> R.drawable.portrait_alie_sad
    PortraitActivity.Happy -> R.drawable.portrait_alie_happy
    PortraitActivity.Wink -> R.drawable.portrait_alie_wink
}

internal fun portraitActivity(last: UiMessage?, painting: Boolean, checkedIn: Boolean): PortraitActivity = when {
    checkedIn -> PortraitActivity.Happy
    painting || last?.imageGeneration?.status == ImageGenerationStatus.RUNNING -> PortraitActivity.Painting
    last?.status == MessageStatus.ERROR || last?.imageGeneration?.status == ImageGenerationStatus.FAILED -> PortraitActivity.Sad
    last == null || !last.streaming -> PortraitActivity.Idle
    last.memoryToolStatus != null || last.historyLookupStatus != null -> PortraitActivity.Reading
    last.timeline.lastOrNull() is ReplyBlock.ToolUse -> PortraitActivity.Searching
    last.reasoningStreaming || last.content.isBlank() -> PortraitActivity.Thinking
    else -> PortraitActivity.Idle
}

@Composable
internal fun ChatPortrait(
    profile: AssistantProfile,
    activity: PortraitActivity,
    size: Dp,
    onClick: () -> Unit,
    allowWink: Boolean,
) {
    if (!profile.bundledAvatar) {
        AssistantAvatar(profile.avatar, size, profile.name, onClick = onClick)
        return
    }
    val motion = rememberMotionEnabled()
    val dark = LocalIsDarkTheme.current
    val owner = LocalLifecycleOwner.current
    val timePose = rememberTimePose()
    val specialPose = LocalGuidePortrait.current
    // 仅空白页前台停留时眨一次眼，历史阅读、后台和夜间均保持安静。
    val playful = allowWink && motion && LocalTabActive.current && activity == PortraitActivity.Idle &&
        specialPose == null && timePose != GuidePose.Night
    var wink by remember(playful) { mutableStateOf(false) }
    if (playful) LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(16_000)
            wink = true
            try { delay(650) } finally { wink = false }
        }
    }
    AssistantAvatar(profile.avatar, size, profile.name, onClick = onClick) {
        // 聊天和新手引导共用动作，记忆、打卡和装订各自使用对应页面的插图。
        val drawable = portraitDrawableRes(if (wink) PortraitActivity.Wink else activity)
            ?: when (val pose = specialPose ?: timePose) {
                GuidePose.Binding -> R.drawable.portrait_alie_binding
                else -> pose.art
            }
        Image(
            painterResource(drawable), null,
            Modifier.fillMaxSize().lampGlow().clearAndSetSemantics {},
            contentScale = ContentScale.Crop,
            colorFilter = if (dark) DarkAvatarFilterSoft else null,
        )
    }
}
