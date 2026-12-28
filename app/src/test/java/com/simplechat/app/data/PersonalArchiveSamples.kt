package com.simplechat.app.data

import com.simplechat.app.memory.MemoryEntry

internal object PersonalArchiveSamples {
    fun memory(id: String, content: String) = MemoryEntry(id = id, content = content, updatedAt = 1L)
}
