package com.simplechat.app.db

import androidx.room.TypeConverter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Both ends are inclusive. A legacy recap is a single valid initial section. */
@Serializable
data class RecapSegment(val startId: String, val endId: String, val text: String) {
    internal inline fun remap(transform: (String) -> String) =
        copy(startId = transform(startId), endId = transform(endId))
}

/**
 * Keep the plain overview and the index in the same Room row, including on backup/restore.
 * Bound serialized size so a long-lived chat never grows a CursorWindow-sized recap.
 */
class RecapSegments {
    @TypeConverter
    fun decode(text: String): List<RecapSegment> = json.decodeFromString(text)

    @TypeConverter
    fun encode(segments: List<RecapSegment>): String = json.encodeToString(segments)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        internal const val MAX_CHARS = 160_000
        internal const val MAX_PARTS = 128

        internal fun validated(
            segments: List<RecapSegment>, throughId: String, summary: String,
        ): List<RecapSegment> {
            if (segments.isEmpty() || summary.isBlank() || segments.size > MAX_PARTS ||
                segments.last().endId != throughId
            ) return emptyList()
            var room = MAX_CHARS
            for (segment in segments) {
                if (segment.text.isBlank() || segment.startId.isBlank() || segment.endId.isBlank()) return emptyList()
                room -= segment.text.length + segment.startId.length + segment.endId.length
                if (room < 0) return emptyList()
            }
            return segments.takeIf { json.encodeToString(it).length <= MAX_CHARS }.orEmpty()
        }
    }
}
