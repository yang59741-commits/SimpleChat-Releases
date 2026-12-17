package com.simplechat.app.zine

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.rememberBundledAssistantAvatar

@Composable
internal fun ZineSampleScreen(onBack: () -> Unit, onStart: () -> Unit) {
    var reading by rememberSaveable { mutableIntStateOf(0) }
    key(reading) {
        // Reopening the sample resets the pager, seal and stamp together.
        var sealed by rememberSaveable { mutableStateOf(true) }
        var stamped by rememberSaveable { mutableStateOf(false) }
        ZineReaderPages(
            issue = lighthouseIssue().copy(sealed = sealed, capsuleSealed = stamped),
            settings = ZineSettings(stampMode = ZineStampMode.MIX),
            onUnseal = { sealed = false },
            onSealCapsule = { stamped = true },
            onBack = onBack,
            onFinish = { reading++ },
            onSampleStart = onStart,
        )
    }
}

@Composable
internal fun sampleProfile() = AssistantProfile(
    stringResource(R.string.assistant_default_name),
    rememberBundledAssistantAvatar(),
    bundledAvatar = true,
)

private const val DAY = "day"
private const val DUSK = "dusk"
private const val NIGHT = "night"

@Composable
internal fun sampleImage(key: String?): ImageBitmap? {
    val drawable = when (key) {
        DAY -> R.drawable.sample_zine_49
        DUSK -> R.drawable.sample_zine_47
        NIGHT -> R.drawable.sample_zine_48
        else -> return null
    }
    return ImageBitmap.imageResource(drawable)
}

@Composable
private fun lighthouseIssue(): ZineIssue {
    val weekdays = stringArrayResource(R.array.sample_zine_days)
    val titles = stringArrayResource(R.array.sample_zine_titles)
    val memories = stringArrayResource(R.array.sample_zine_letters)
    val lines = stringArrayResource(R.array.sample_zine_lines)
    val pictures = listOf(DAY, DAY, DUSK, DAY, DUSK, NIGHT, NIGHT)
    val days = weekdays.mapIndexed { i, day ->
        ZineDayStamp(
            wd = day, date = "12.0${i + 1}", isoDate = "2025-12-0${i + 1}",
            done = true, time = "21:0$i", milestone = i == 6, rewardFile = pictures[i],
        )
    }
    val completed = stringArrayResource(R.array.sample_zine_completed_notes).mapIndexed { i, text ->
        ZineStickyNoteItem(
            id = "sample-sticky-${i + 1}",
            content = text,
            done = true,
            locked = i == 2,
            colorIndex = listOf(0, 2, 1, 3)[i % 4],
            dueLabel = "12/0${i + 1}",
            tiltSeed = (i + 1) * 101,
        )
    }
    return ZineIssue(
        id = "sample-lighthouse", vol = 0, monthGroup = "2025-12",
        weekStartIso = "2025-12-01", weekEndIso = "2025-12-07",
        dateRange = stringResource(R.string.sample_zine_label),
        postmarkPlace = stringResource(R.string.sample_zine_place), postmarkDate = "2025.12.07",
        title = stringResource(R.string.sample_zine_title),
        epigraph = stringResource(R.string.sample_zine_epigraph),
        moods = stringArrayResource(R.array.sample_zine_moods).toList(),
        coverFile = DAY, coverCaption = titles.first(),
        stats = ZineStats(turns = 40, newMemories = 3, medDone = 7, voiceMinutes = 8),
        days = days,
        medSummary = ZineMedSummary(done = 7, headline = stringResource(R.string.sample_zine_week)),
        polaroids = listOf(0, 4, 6).mapIndexed { i, index ->
            val day = days[index]
            ZinePolaroid(day.wd, day.date, titles[i], imageFile = day.rewardFile)
        },
        topics = titles.mapIndexed { i, title ->
            val count = listOf(18, 12, 10)[i]
            ZineTopic(title, count, count * 100 / 40, quote = memories[i].substringBefore('。').substringBefore('.'))
        },
        memories = memories.mapIndexed { i, text ->
            ZineMemoryItem("sample-$i", "event", titles[i], text)
        },
        voiceClips = listOf(
            ZineVoiceClip(
                id = "sample-call", title = titles.last(), whenLabel = "12.07 · 21:08", duration = "08:00",
                quote = lines.last(), lines = lines.toList(), memorySaved = true,
                note = stringResource(R.string.sample_zine_note),
            ),
        ),
        letter = ZineLetter(paragraphs = stringArrayResource(R.array.sample_zine_goodbye).toList()),
        stickyBoard = ZineStickyBoard(
            notes = completed,
            assistantComment = stringResource(R.string.sample_zine_sticky_comment),
            doneCount = completed.size,
        ),
    )
}
