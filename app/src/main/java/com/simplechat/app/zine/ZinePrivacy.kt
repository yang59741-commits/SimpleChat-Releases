package com.simplechat.app.zine

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.simplechat.app.medication.LocalMedicationPrivacy

@Composable
internal fun zineLabel(normal: Int, checkIn: Int, vararg args: Any): String =
    stringResource(if (LocalMedicationPrivacy.current) checkIn else normal, *args)

private val proofLabels = Regex(
    """打卡凭证|打卡照片|签到照片|私密打卡|签到凭证|\b(?:check-in photos?|proof images?|private check-ins?)\b""",
    RegexOption.IGNORE_CASE,
)

internal fun String.checkInText(): String = replace(proofLabels) {
    if (it.value.first().code < 128) "check-in" else "打卡"
}

// 归档会把同一张实拍图另存为不同名称的 cover-* 和 clip-*，仅比较文件名无法排除副本。
internal fun ZineIssue.checkInCover(): String? {
    val file = coverFile ?: return null
    if (days.any { it.photoFile == file }) return null
    if (coverIsArtwork && (ZineStore.isCoverName(file) || ZineStore.isClipName(file))) return file
    if (days.any { it.done && it.rewardFile == file }) return file
    val possibleArchive = days.any { it.done && (it.photoFile == null || ZineStore.isClipName(it.photoFile)) }
    return file.takeIf { ZineStore.isCoverName(it) && !possibleArchive }
}

internal fun ZineExcerpt.checkInCopy() = copy(
    text = text.checkInText(),
    note = note.checkInText(),
    source = source?.copy(conversationTitle = source.conversationTitle.checkInText()),
)

/** 仅用于阅读和海报。保留原始期刊、夹图和实际打卡状态，以便随时恢复。 */
internal fun ZineIssue.checkInCopy(clips: List<ClippedZinePolaroid>): ZineIssue {
    val proofs = days.mapNotNull { it.photoFile }
    val visible = buildSet<String> {
        days.filter { it.done }.mapNotNullTo(this) { it.rewardFile }
        clips.filter { it.weekId == id }.mapTo(this) { it.imageFile }
        removeAll(proofs)
    }
    val visibleCover = checkInCover() ?: coverFile?.takeIf { it in visible }
    val visibleMagazine = magazineForCover(visibleCover)
    return copy(
        title = title.checkInText(),
        epigraph = epigraph.checkInText(),
        moods = moods.map { it.checkInText() },
        coverFile = visibleCover,
        magazineCoverFile = visibleMagazine,
        magazineCoverIsFull = visibleMagazine != null && magazineCoverIsFull,
        coverCaption = coverCaption.checkInText(),
        days = days.map { day ->
            day.copy(photoFile = null, rewardFile = day.rewardFile?.takeIf { it in visible },
                rewardTitle = day.rewardTitle.checkInText())
        },
        medSummary = medSummary.copy(headline = medSummary.headline.checkInText()),
        polaroids = polaroids.filter { it.imageFile in visible }.map { it.copy(title = it.title.checkInText()) },
        topics = topics.map { it.copy(name = it.name.checkInText(), quote = it.quote.checkInText()) },
        memories = memories.map { it.copy(topic = it.topic.checkInText(), content = it.content.checkInText(),
            source = it.source.checkInText(), category = it.category.checkInText()) },
        voiceClips = voiceClips.map { clip ->
            clip.copy(title = clip.title.checkInText(), quote = clip.quote.checkInText(), note = clip.note.checkInText(),
                lines = clip.lines.map { it.checkInText() })
        },
        stickyBoard = stickyBoard.copy(
            notes = stickyBoard.notes.map { it.copy(content = it.content.checkInText()) },
            assistantComment = stickyBoard.assistantComment.checkInText(),
        ),
        excerpts = excerpts.map { it.checkInCopy() },
        letter = letter.copy(action = letter.action.checkInText(),
            paragraphs = letter.paragraphs.map { it.checkInText() }),
    )
}
