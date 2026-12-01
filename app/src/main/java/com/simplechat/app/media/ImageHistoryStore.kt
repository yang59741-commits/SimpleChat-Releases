package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import java.io.File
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
) {
    /** Folds the pre-multi-reference single image into [referenceImages]. */
    fun normalized(): ImageGeneration =
        if (legacyReferenceImage == null) this
        else copy(
            referenceImages = if (referenceImages.isEmpty()) listOf(legacyReferenceImage) else referenceImages,
            legacyReferenceImage = null,
        )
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

    suspend fun begin(record: ImageGeneration): ImageGeneration = locked {
        val state = read()
        require(record.prompt.isNotBlank()) { "Image description is empty" }
        require(state.none { it.id == record.id }) { "Image request already exists" }
        val source = record.normalized()
        require(source.referenceImages.size <= MediaApi.MAX_REFERENCES) { "Too many reference images" }
        // A partly copied set must not leave orphan files behind: undo whatever was copied.
        val references = mutableListOf<Attachment>()
        val next = try {
            source.referenceImages.forEach { references += copyImage(it) }
            val prepared = source.copy(referenceImages = references.toList(), image = null,
                status = ImageGenerationStatus.RUNNING, error = "", seconds = 0)
            write(state + prepared)
            prepared
        } catch (error: Exception) {
            references.forEach { runCatching { deleteOwned(it) } }
            throw error
        }
        next
    }

    suspend fun complete(id: String, image: Attachment, seconds: Int): ImageGeneration = locked {
        val state = read()
        val previous = state.first { it.id == id }
        if (previous.status != ImageGenerationStatus.RUNNING) return@locked previous
        val stored = copyImage(image)
        val next = previous.copy(image = stored, status = ImageGenerationStatus.SUCCEEDED,
            seconds = seconds, error = "")
        try { write(state.map { if (it.id == id) next else it }) }
        catch (error: Exception) { deleteOwned(stored); throw error }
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

    suspend fun delete(id: String): ImageHistoryDeletion = locked {
        val state = read()
        val removed = state.firstOrNull { it.id == id } ?: return@locked ImageHistoryDeletion()
        val remaining = state.filterNot { it.id == id }
        write(remaining)
        val retainedPaths = remaining.flatMap { record ->
            listOfNotNull(record.image?.path) + record.referenceImages.mapNotNull { it.path }
        }.toSet()
        var cleanupFailed = false
        (listOfNotNull(removed.image) + removed.referenceImages)
            .filter { it.path !in retainedPaths }.forEach { image ->
                try { deleteOwned(image) }
                catch (_: Exception) { cleanupFailed = true }
            }
        // The record is already removed; callers must reconcile UI even if byte cleanup failed.
        ImageHistoryDeletion(cleanupFailed)
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock { block() }
    }

    private fun read(): List<ImageGeneration> {
        if (!metadata.exists()) return emptyList()
        val state = json.decodeFromString<History>(metadata.readText())
        check(state.version == 1) { "Unsupported image history version" }
        check(state.records.map { it.id }.distinct().size == state.records.size) { "Duplicate image history IDs" }
        val records = state.records.map { it.normalized() }
        records.forEach { record ->
            (listOfNotNull(record.image) + record.referenceImages).forEach { image ->
                check(image.isImage && image.data.isEmpty() && image.isStored) { "Invalid image history attachment" }
                check(attachmentFile(image.path!!).parentFile == ownedImages.canonicalFile) { "Invalid image history path" }
            }
        }
        return records
    }

    private fun write(records: List<ImageGeneration>) {
        Files.createDirectories(directory.toPath())
        val temporary = Files.createTempFile(directory.toPath(), "history-", ".tmp")
        try {
            temporary.toFile().outputStream().use { output ->
                output.write(json.encodeToString(History(records = records)).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(temporary, metadata.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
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
    private data class History(val version: Int = 1, val records: List<ImageGeneration> = emptyList())

    companion object { private val mutex = Mutex() }
}
