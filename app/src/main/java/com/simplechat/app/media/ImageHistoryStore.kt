package com.simplechat.app.media

import androidx.compose.runtime.Immutable
import com.simplechat.app.data.Attachment
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
enum class ImageGenerationStatus { RUNNING, SUCCEEDED, FAILED, STOPPED, INTERRUPTED }

@Serializable
enum class ImageReferenceSource { SELECTED, PREVIOUS }

/**
 * A request owns its original references and result, independently of ordinary chats.
 *
 * [referenceImages] keep the user's order: "图1" in the prompt is the first element. Records
 * written before multi-reference support stored one image under `referenceImage`; that key is
 * still read ([legacyReferenceImage]) and folded into the list by [normalized] when loaded.
 */
@Immutable
@Serializable
data class ImageGeneration(
    val id: String = UUID.randomUUID().toString(),
    val prompt: String,
    val referenceImages: List<Attachment> = emptyList(),
    @SerialName("referenceImage") val legacyReferenceImage: Attachment? = null,
    val referenceSource: ImageReferenceSource? = null,
    val image: Attachment? = null,
    val status: ImageGenerationStatus = ImageGenerationStatus.RUNNING,
    val error: String = "",
    val seconds: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val sourceConversationId: String = "",
    val sourceMessageId: String = "",
    val resultMessageId: String = "",
    val managedReply: Boolean = true,
    val imageModel: String = "",
    /** 请求时使用的画幅、水印与透明底参数。 */
    val options: ImageOptions = ImageOptions(),
    /** 多轮连续改图链的最初原图（用于 Anchor+Delta 防漂移与看图器长按透视原图）。 */
    val anchorImage: Attachment? = null,
    /** 发起前 1 秒展示的中文构图速记（替代泛化等待文案）。 */
    val sketchNote: String = "",
    /** 画册收藏标记。 */
    val favorite: Boolean = false,
    /** 本次挂载的素材卡标签（角色卡/画风卡名称，用于画册与详情回溯）。 */
    val vaultLabels: List<String> = emptyList(),
    /** 本次生成的估算费用（单位：分）。 */
    val estimatedCostFen: Int = 0,
    val usageSource: String = if (managedReply) "panel" else "chat",
    val effectivePrompt: String = prompt,
    val stickerLabel: String = "",
    val stickerSaveFailed: Boolean = false,
) {
    val isChatSticker: Boolean get() = !managedReply && stickerLabel.isNotBlank()

    /** Folds the pre-multi-reference single image into [referenceImages]. */
    fun normalized(): ImageGeneration =
        if (legacyReferenceImage == null) this
        else copy(
            referenceImages = if (referenceImages.isEmpty()) listOf(legacyReferenceImage) else referenceImages,
            legacyReferenceImage = null,
        )

    /** 改图对比用原图：优先用最近一张参考图，否则退回最初锚点图。 */
    fun comparisonOriginal(): Attachment? =
        normalized().referenceImages.firstOrNull { it.isImage } ?: anchorImage?.takeIf { it.isImage }
}

data class ImageHistoryDeletion(val cleanupFailed: Boolean = false)

/** Metadata is replaced atomically; image bytes never enter the metadata JSON. */
class ImageHistoryStore(private val filesDir: File) {
    private val directory = File(filesDir, "image-history")
    private val metadata = File(directory, "history.json")
    private val attachments = File(filesDir, "attachments")
    private val ownedImages = File(attachments, "image-history")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /** Called on opening the page, never a trigger for another network request. */
    suspend fun load(activeIds: Set<String> = emptySet()): List<ImageGeneration> = locked {
        val state = read()
        val recovered = state.map {
            if (it.status == ImageGenerationStatus.RUNNING && it.id !in activeIds) it.copy(status = ImageGenerationStatus.INTERRUPTED) else it
        }
        if (recovered != state) write(recovered)
        recovered
    }

    val ownedImagesDir: File get() = ownedImages

    suspend fun begin(record: ImageGeneration): ImageGeneration = locked {
        val state = read()
        require(record.prompt.isNotBlank()) { "Image description is empty" }
        require(state.none { it.id == record.id }) { "Image request already exists" }
        val source = record.normalized()
        require(source.referenceImages.size <= MediaApi.MAX_REFERENCES) { "Too many reference images" }
        // A partly copied set must not leave orphan files behind: undo whatever was copied.
        val references = mutableListOf<Attachment>()
        var copiedAnchor: Attachment? = null
        val next = try {
            source.referenceImages.forEach { references += copyImage(it) }
            copiedAnchor = source.anchorImage?.let { anchor ->
                val matchingIndex = source.referenceImages.indexOfFirst { it == anchor || (it.path != null && it.path == anchor.path) }
                if (matchingIndex >= 0) references[matchingIndex] else copyImage(anchor)
            }
            val prepared = source.copy(
                referenceImages = references.toList(),
                anchorImage = copiedAnchor,
                image = null,
                status = ImageGenerationStatus.RUNNING,
                error = "",
                seconds = 0,
            )
            write(state + prepared)
            prepared
        } catch (error: Exception) {
            references.forEach { runCatching { deleteOwned(it) } }
            copiedAnchor?.takeIf { it !in references }?.let { runCatching { deleteOwned(it) } }
            throw error
        }
        next
    }

    suspend fun complete(
        id: String,
        image: Attachment,
        seconds: Int,
        estimatedCostFen: Int? = null,
        stickerSaveFailed: Boolean = false,
    ): ImageGeneration = locked {
        val state = read()
        val previous = state.first { it.id == id }
        if (previous.status != ImageGenerationStatus.RUNNING) return@locked previous
        val stored = copyImage(image)
        val cost = estimatedCostFen ?: previous.estimatedCostFen.takeIf { it != 0 } ?: -1
        val next = previous.copy(
            image = stored,
            stickerSaveFailed = stickerSaveFailed,
            status = ImageGenerationStatus.SUCCEEDED,
            seconds = seconds,
            error = "",
            estimatedCostFen = cost,
        )
        try { write(state.map { if (it.id == id) next else it }) }
        catch (error: Exception) { deleteOwned(stored); throw error }
        next
    }

    suspend fun toggleFavorite(id: String): ImageGeneration? = locked {
        val state = read()
        val previous = state.firstOrNull { it.id == id } ?: return@locked null
        val next = previous.copy(favorite = !previous.favorite)
        write(state.map { if (it.id == id) next else it })
        next
    }

    suspend fun fail(id: String, error: String): ImageGeneration = locked {
        val state = read()
        val previous = state.first { it.id == id }
        if (previous.status != ImageGenerationStatus.RUNNING) return@locked previous
        val next = previous.copy(status = ImageGenerationStatus.FAILED, error = error)
        write(state.map { if (it.id == id) next else it })
        next
    }

    suspend fun stop(id: String): ImageGeneration? = locked {
        val state = read()
        val previous = state.firstOrNull { it.id == id } ?: return@locked null
        if (previous.status != ImageGenerationStatus.RUNNING) return@locked previous
        val next = previous.copy(status = ImageGenerationStatus.STOPPED)
        write(state.map { if (it.id == id) next else it })
        next
    }

    suspend fun delete(id: String): ImageHistoryDeletion = deleteWhere { it.id == id }

    suspend fun deleteByConversationIds(ids: Set<String>): ImageHistoryDeletion {
        if (ids.isEmpty()) return ImageHistoryDeletion()
        return deleteWhere { it.sourceConversationId in ids }
    }

    suspend fun deleteByMessageIds(ids: Set<String>): ImageHistoryDeletion {
        if (ids.isEmpty()) return ImageHistoryDeletion()
        return deleteWhere { it.resultMessageId in ids || it.sourceMessageId in ids }
    }

    suspend fun clearAll(): ImageHistoryDeletion = deleteWhere { true }

    private suspend fun deleteWhere(predicate: (ImageGeneration) -> Boolean): ImageHistoryDeletion = locked {
        val state = read()
        val (removed, remaining) = state.partition(predicate)
        if (removed.isEmpty()) return@locked ImageHistoryDeletion()
        write(remaining)
        val retainedPaths = remaining.flatMap { it.allAttachments() }.mapNotNull { it.path }.toSet()
        var cleanupFailed = false
        removed.flatMap { it.allAttachments() }
            .distinctBy { it.path }
            .filter { it.path !in retainedPaths }.forEach { image ->
                try { deleteOwned(image) }
                catch (_: Exception) { cleanupFailed = true }
            }
        // The record is already removed; callers must reconcile UI even if byte cleanup failed.
        ImageHistoryDeletion(cleanupFailed)
    }

    /** 备份导出：读取已落盘的稳定历史（跳过进行中占位）。 */
    suspend fun snapshotForBackup(): List<ImageGeneration> = locked {
        read()
            .filter { it.status != ImageGenerationStatus.RUNNING }
    }

    /**
     * 备份恢复（只补不删）：合并本机尚未存在的记录，并确保引用的文件位于 [ownedImages] 下。
     * @return 实际新补入的记录条数。
     */
    suspend fun restoreRecords(incoming: List<ImageGeneration>): Int = locked {
        if (incoming.isEmpty()) return@locked 0
        val current = read()
        val existingIds = current.mapTo(HashSet()) { it.id }
        val additions = mutableListOf<ImageGeneration>()
        for (raw in incoming) {
            val record = raw.normalized()
            if (record.id in existingIds || record.prompt.isBlank()) continue
            val validAttachments = record.allAttachments().all { att ->
                val path = att.path ?: return@all false
                att.isImage && att.data.isEmpty() && runCatching {
                    val file = attachmentFile(path)
                    file.parentFile == ownedImages.canonicalFile && file.isFile
                }.getOrDefault(false)
            }
            if (!validAttachments) continue
            additions += record.copy(
                status = if (record.status == ImageGenerationStatus.RUNNING) ImageGenerationStatus.INTERRUPTED else record.status,
            )
            existingIds += record.id
        }
        if (additions.isNotEmpty()) {
            write((current + additions).sortedBy { it.createdAt })
        }
        additions.size
    }

    private fun ImageGeneration.allAttachments(): List<Attachment> =
        listOfNotNull(image, anchorImage) + referenceImages

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock { block() }
    }

    private var quarantined: List<JsonElement> = emptyList()
    internal val damagedCount: Int get() = quarantined.size

    private fun read(): List<ImageGeneration> {
        if (!metadata.exists()) {
            quarantined = emptyList()
            return emptyList()
        }
        val document = json.parseToJsonElement(metadata.readText()).jsonObject
        check((document["version"]?.jsonPrimitive?.int ?: 1) == 1) { "Unsupported image history version" }
        val entries = document["records"] as? JsonArray ?: error("Missing image history records")
        val rejected = document["quarantinedRecords"]?.let { (it as JsonArray).toMutableList() } ?: mutableListOf()
        val seen = mutableSetOf<String>()
        val records = entries.mapNotNull { entry ->
            try {
                val record = json.decodeFromJsonElement<ImageGeneration>(entry).normalized()
                require(!entry.jsonObject["id"]?.jsonPrimitive?.content.isNullOrBlank() && record.prompt.isNotBlank())
                record.allAttachments().forEach { image ->
                    require(image.isImage && image.data.isEmpty() && image.isStored)
                    require(attachmentFile(requireNotNull(image.path)).parentFile == ownedImages.canonicalFile)
                }
                require(seen.add(record.id))
                record
            } catch (_: IllegalArgumentException) {
                rejected += entry
                null
            }
        }
        quarantined = rejected
        return records
    }

    private fun write(records: List<ImageGeneration>) {
        Files.createDirectories(directory.toPath())
        val temporary = Files.createTempFile(directory.toPath(), "history-", ".tmp")
        try {
            temporary.toFile().outputStream().use { output ->
                output.write(json.encodeToString(History(records = records, quarantinedRecords = quarantined)).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            try {
                Files.move(temporary, metadata.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, metadata.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { Files.deleteIfExists(temporary) }
    }

    private fun copyImage(image: Attachment): Attachment {
        require(image.isImage) { "Expected image attachment" }
        val bytes = if (image.isStored) attachmentFile(image.path!!).readBytes()
        else Base64.getMimeDecoder().decode(image.data)
        check(bytes.isNotEmpty()) { "Image source is missing" }
        Files.createDirectories(ownedImages.toPath())
        val suffix = when (image.mime.lowercase()) {
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            else -> ".jpg"
        }
        val name = UUID.randomUUID().toString() + suffix
        val target = File(ownedImages, name)
        try {
            target.outputStream().use { output -> output.write(bytes); output.fd.sync() }
        } catch (error: Exception) { target.delete(); throw error }
        return image.copy(data = "", path = "image-history/$name")
    }

    private fun attachmentFile(path: String): File {
        val root = attachments.canonicalFile
        val file = File(root, path).canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file != root) { "Invalid image attachment path" }
        return file
    }

    private fun deleteOwned(image: Attachment) {
        val path = image.path ?: return
        val file = attachmentFile(path)
        if (file.parentFile == ownedImages.canonicalFile) Files.deleteIfExists(file.toPath())
    }

    @Serializable
    private data class History(val version: Int = 1, val records: List<ImageGeneration> = emptyList(), val quarantinedRecords: List<JsonElement> = emptyList())

    companion object { private val mutex = Mutex() }
}
