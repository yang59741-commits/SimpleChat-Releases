package com.simplechat.app.ui.guide

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.R
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.NightAvatarEndHour
import com.simplechat.app.ui.common.NightAvatarStartHour
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalTime
import kotlinx.coroutines.delay

internal enum class GuidePose(
    @DrawableRes val art: Int,
    @StringRes val description: Int,
    val placeholder: Boolean = true,
) {
    Wake(R.drawable.guide_pose_wake, R.string.guide_pose_wake, placeholder = false),
    Morning(R.drawable.guide_pose_morning, R.string.guide_pose_morning, placeholder = false),
    Lunch(R.drawable.guide_pose_lunch, R.string.guide_pose_lunch, placeholder = false),
    Afternoon(R.drawable.guide_pose_afternoon, R.string.guide_pose_afternoon, placeholder = false),
    Evening(R.drawable.guide_pose_evening, R.string.guide_pose_evening, placeholder = false),
    Night(R.drawable.guide_pose_night, R.string.guide_pose_night, placeholder = false),
    Memory(R.drawable.guide_pose_memory, R.string.guide_pose_memory, placeholder = false),
    Compression(R.drawable.guide_pose_compression, R.string.guide_pose_compression, placeholder = false),
    Binding(R.drawable.guide_pose_binding, R.string.guide_pose_binding, placeholder = false),
    CheckIn(R.drawable.guide_pose_check_in, R.string.guide_pose_check_in, placeholder = false),
    Welcome(R.drawable.guide_pose_welcome, R.string.guide_pose_welcome, placeholder = false),
    Introduce(R.drawable.guide_pose_introduce, R.string.guide_pose_introduce, placeholder = false),
    Write(R.drawable.guide_pose_write, R.string.guide_pose_write, placeholder = false),
    Hold(R.drawable.guide_pose_hold, R.string.guide_pose_hold, placeholder = false),
    NewChat(R.drawable.guide_pose_new_chat, R.string.guide_pose_new_chat, placeholder = false),
    Tools(R.drawable.guide_pose_tools, R.string.guide_pose_tools, placeholder = false),
    Setup(R.drawable.guide_pose_setup, R.string.guide_pose_setup, placeholder = false),
    Ready(R.drawable.guide_pose_ready, R.string.guide_pose_ready, placeholder = false),
}

internal fun timePose(hour: Int): GuidePose = when {
    hour < NightAvatarEndHour || hour >= NightAvatarStartHour -> GuidePose.Night
    hour < 9 -> GuidePose.Wake
    hour < 12 -> GuidePose.Morning
    hour < 14 -> GuidePose.Lunch
    hour < 18 -> GuidePose.Afternoon
    else -> GuidePose.Evening
}

@Composable
internal fun rememberTimePose(): GuidePose {
    val owner = LocalLifecycleOwner.current
    val pose by produceState(timePose(LocalTime.now().hour), owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = LocalTime.now()
                value = timePose(now.hour)
                delay(60_000L - now.second * 1000L)
            }
        }
    }
    return pose
}

@Composable
internal fun GuidePoseImage(pose: GuidePose, modifier: Modifier = Modifier) {
    val profile = rememberAssistantProfile()
    val filter = if (LocalIsDarkTheme.current) DarkAvatarFilterSoft else null
    if (profile.bundledAvatar) {
        Image(
            painterResource(pose.art),
            if (pose.placeholder) stringResource(R.string.guide_placeholder, stringResource(pose.description))
            else stringResource(pose.description),
            modifier, contentScale = ContentScale.Fit, colorFilter = filter,
        )
    } else {
        profile.avatar?.let {
            Image(it, profile.name, modifier, contentScale = ContentScale.Fit, colorFilter = filter)
        }
    }
}
