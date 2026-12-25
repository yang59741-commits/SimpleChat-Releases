package com.simplechat.app.media

import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.Attachment
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 表情专用的方案。姿势图只随单次请求使用，不写入方案。 */
internal data class StickerDesign(
    val name: String = "",
    val character: Attachment? = null,
    val style: Attachment? = null,
    val stylePrompt: String = "",
) {
    val customStyle get() = style != null || stylePrompt.isNotBlank()
}

@Serializable
data class StickerTemplate(
    val id: String,
    val name: String,
    val characterFile: String? = null,
    val styleFile: String? = null,
    val stylePrompt: String = "",
) {
    val customStyle get() = styleFile != null || stylePrompt.isNotBlank()
}

@Serializable
internal data class StickerTemplates(
    val items: List<StickerTemplate> = emptyList(),
    val activeId: String = "",
) {
    val active get() = items.firstOrNull { it.id == activeId }
}

/** 图片与角色工坊的全局形象分开存储。先提交新索引，再清理被替换的图片。 */
internal class StickerTemplateStore(filesDir: File) {
    private val dir = File(filesDir, "sticker_templates")
    private val index = File(dir, "templates.json")
    private val lock = Mutex()
    private val current = MutableStateFlow<StickerTemplates?>(null)
    private val json = Json { ignoreUnknownKeys = true }
    val flow: Flow<StickerTemplates> = current.filterNotNull().onStart {
        withContext(Dispatchers.IO) { lock.withLock { read() } }
    }

    private fun read(): StickerTemplates = current.value ?: (
        if (index.isFile) json.decodeFromString<StickerTemplates>(index.readText()) else StickerTemplates()
    ).also { current.value = it }

    fun file(name: String): File {
        require(name.startsWith("ref-") && '/' !in name && '\\' !in name)
        return File(dir, name)
    }

    suspend fun load(template: StickerTemplate): StickerDesign = withContext(Dispatchers.IO) {
        fun loadImage(name: String): Attachment {
            val bytes = file(name).readBytes()
            val mime = requireNotNull(ApiImage.detect(bytes).mime)
            return Attachment(Attachment.Kind.IMAGE, name, mime, Base64.getEncoder().encodeToString(bytes))
        }
        StickerDesign(template.name, template.characterFile?.let(::loadImage),
            template.styleFile?.let(::loadImage), template.stylePrompt)
    }

    suspend fun select(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            val state = read()
            require(id.isEmpty() || state.items.any { it.id == id })
            if (id != state.activeId) commit(state.copy(activeId = id))
        }
    }

    suspend fun save(id: String?, design: StickerDesign, activate: Boolean = true): StickerTemplate = withContext(Dispatchers.IO) {
        lock.withLock {
            val state = read()
            val old = id?.let { target -> state.items.first { it.id == target } }
            val name = design.name.trim()
            require(name.length in 1..24 && design.stylePrompt.length <= 500)
            val created = mutableListOf<File>()
            fun write(image: Attachment): String {
                require(image.isImage && !image.isStored)
                val bytes = MediaApi.decodeAudioOrImage(image.data, MediaApi.MAX_IMAGE)
                val extension = requireNotNull(ApiImage.detect(bytes).mime).substringAfter('/')
                val next = file("ref-${UUID.randomUUID()}.$extension")
                created += next
                next.writeBytes(bytes)
                return next.name
            }
            dir.mkdirs()
            val saved = try {
                val item = StickerTemplate(
                    id ?: UUID.randomUUID().toString(), name, design.character?.let(::write),
                    design.style?.let(::write), design.stylePrompt.trim(),
                )
                val items = if (old == null) state.items + item else state.items.map { if (it.id == id) item else it }
                commit(StickerTemplates(items, if (activate) item.id else state.activeId))
                item
            } catch (error: Exception) {
                created.forEach { it.delete() }
                throw error
            }
            old?.let(::removeImages)
            saved
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            val state = read()
            val old = state.items.first { it.id == id }
            commit(StickerTemplates(state.items - old, if (state.activeId == id) "" else state.activeId))
            removeImages(old)
        }
    }

    private fun removeImages(item: StickerTemplate) {
        listOfNotNull(item.characterFile, item.styleFile).forEach { file(it).delete() }
    }

    private fun commit(next: StickerTemplates) {
        val temp = File(dir, "templates.tmp")
        temp.writeText(json.encodeToString(next))
        Files.move(temp.toPath(), index.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        current.value = next
    }
}
