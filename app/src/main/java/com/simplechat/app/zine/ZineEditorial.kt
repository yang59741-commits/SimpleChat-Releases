package com.simplechat.app.zine

import kotlinx.serialization.Serializable

@Serializable
enum class ZineEditorialField { TITLE, EPIGRAPH, LETTER }

internal fun ZineIssue.editText(title: String, epigraph: String, letterText: String): ZineIssue {
    val nextTitle = title.trim()
    val nextEpigraph = epigraph.trim()
    val paragraphs = letterText.lines().map(String::trim).filter(String::isNotEmpty)
    val edits = buildSet {
        addAll(editedFields)
        if (nextTitle != this@editText.title) add(ZineEditorialField.TITLE)
        if (nextEpigraph != this@editText.epigraph) add(ZineEditorialField.EPIGRAPH)
        if (paragraphs != letter.paragraphs) add(ZineEditorialField.LETTER)
    }
    return copy(
        title = nextTitle,
        epigraph = nextEpigraph,
        letter = letter.copy(paragraphs = paragraphs),
        editedFields = edits,
        pendingCloudRetry = pendingCloudRetry && (edits + lockedFields).size < ZineEditorialField.entries.size,
    )
}

// 自动更新保留手改文字，主动重写也保留锁定的文字。解锁不会抹掉手改记录。
internal fun ZineIssue.keepEditorialFrom(previous: ZineIssue?, scheduled: Boolean): ZineIssue {
    if (previous == null) return this
    val locks = previous.lockedFields
    val edits = if (scheduled) previous.editedFields else previous.editedFields.intersect(locks)
    val keep = locks + edits
    return copy(
        title = if (ZineEditorialField.TITLE in keep) previous.title else title,
        epigraph = if (ZineEditorialField.EPIGRAPH in keep) previous.epigraph else epigraph,
        letter = if (ZineEditorialField.LETTER in keep) letter.copy(paragraphs = previous.letter.paragraphs) else letter,
        editedFields = edits,
        lockedFields = locks,
        pendingCloudRetry = pendingCloudRetry && keep.size < ZineEditorialField.entries.size,
    )
}
