package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment

internal data class CompactionWindow(
    val batch: CompactionBatch,
    val throughExclusive: Int,
    val canCommit: Boolean,
)

/**
 * A request may carry part of a turn. Only a full turn is a safe database checkpoint:
 * orderedOutgoingMessages would drop a leading assistant reply after a partial checkpoint.
 */
internal class CompactionWindows(
    private val messages: List<UiMessage>,
    private val existingHeader: String,
    private val newHeader: String,
    private val userPrefix: String,
    private val aiPrefix: String,
    private val hasImageMarker: String,
    private val maxTotalChars: Int,
    private val normalizeContent: (String) -> String,
) {
    private data class Position(val message: Int, val part: Int = 0, val offset: Int = 0)
    private var position = Position(0)
    val hasNext: Boolean get() = position.message < messages.size

    // Keep only the current message's normalized body. File data stays in the original strings.
    private var loaded = -1
    private var parts = emptyList<Part>()

    private fun load(index: Int) {
        if (loaded == index) return
        val message = messages[index]
        parts = buildList {
            val body = normalizeContent(message.content)
            if (body.isNotEmpty()) add(Part(body))
            for (file in message.attachments) {
                if (file.kind == Attachment.Kind.TEXT) add(Part(file.data, file))
            }
            val markers = buildString {
                if (message.attachments.any { it.isImage }) append(hasImageMarker)
                for (file in message.attachments) {
                    if (file.isOriginal) append("\n[附件：").append(file.name).append(']')
                }
            }
            if (markers.isNotEmpty() || isEmpty()) add(Part(markers))
        }
        loaded = index
    }

    /** Repeat the file delimiters on each request so a continuation remains identifiable as data. */
    private class Part(val text: String, val file: Attachment? = null) {
        private val overhead = if (file == null) 0 else 1 + file.copy(data = "").toPromptBlock().length

        fun appendTo(out: StringBuilder, offset: Int, room: Int): Int? {
            val space = room - overhead
            if (space < 0) return null
            val end = if (file != null && text.length - offset == space + 1 && text.endsWith('\n')) {
                text.length
            } else {
                textChunkEnd(text, offset, space)
            }
            if (end == offset && offset < text.length) return null
            if (file == null) {
                out.append(text, offset, end)
            } else {
                out.append('\n').append(file.copy(data = text.substring(offset, end)).toPromptBlock())
            }
            return end
        }
    }

    fun next(previousSummary: String?): CompactionWindow? {
        if (!hasNext) return null
        val out = StringBuilder()
        if (!previousSummary.isNullOrBlank()) {
            out.append(existingHeader).append(previousSummary).append(newHeader)
        }
        val initialLength = out.length
        var cursor = position
        var checkpoint = position.message
        var checkpointLength = initialLength

        while (cursor.message < messages.size) {
            val start = out.length
            val prefix = if (messages[cursor.message].role == MessageRole.USER) userPrefix else aiPrefix
            if (maxTotalChars - start < prefix.length + 2) break
            load(cursor.message)
            out.append(prefix)
            val before = cursor
            while (cursor.part < parts.size) {
                val part = parts[cursor.part]
                val end = part.appendTo(out, cursor.offset, maxTotalChars - out.length - 2) ?: break
                if (end < part.text.length) {
                    cursor = cursor.copy(offset = end)
                    break
                }
                cursor = Position(cursor.message, cursor.part + 1)
            }
            if (before == cursor) {
                out.setLength(start)
                break
            }
            out.append("\n\n")
            if (cursor.part < parts.size) break
            cursor = Position(cursor.message + 1)
            if (cursor.message == messages.size || messages[cursor.message].role == MessageRole.USER) {
                checkpoint = cursor.message
                checkpointLength = out.length
            }
        }
        if (cursor == position) return null
        // Leave the next turn for a fresh window if any complete turn already fits.
        val canCommit = checkpoint > position.message
        if (canCommit) {
            cursor = Position(checkpoint)
            out.setLength(checkpointLength)
        }
        val touched = cursor.message - position.message + if (cursor.part != 0 || cursor.offset != 0) 1 else 0
        position = cursor
        return CompactionWindow(CompactionBatch(out.toString(), touched), cursor.message, canCommit)
    }
}
