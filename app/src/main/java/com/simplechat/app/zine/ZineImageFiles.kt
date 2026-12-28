package com.simplechat.app.zine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.exifOrientationMatrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun deleteFileAndEvict(file: File) {
    runCatching { file.delete() }
    evictZineImage(file.name)
}

internal class ZineImageFiles(private val edits: ZineIssueEdits) {
    private val store = edits.store
    private val dir = store.dir

    suspend fun saveCoverImage(weekId: String, image: Attachment): String = withContext(Dispatchers.IO) {
        require(ZineStore.isWeekId(weekId))
        val bytes = Base64.decode(image.data, Base64.DEFAULT)
        val jpegBytes = encodeNormalizedJpeg(bytes, MAX_COVER_EDGE, "undecodable cover image")
        dir.mkdirs()
        writeWeekImage("cover", weekId, jpegBytes)
    }

    private fun encodeNormalizedJpeg(bytes: ByteArray, maxEdge: Int, errorMessage: String): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = ZineStore.computeCoverSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: error(errorMessage)
        var current = decoded
        return try {
            val matrix = exifOrientationMatrix { bytes.inputStream() }
            if (matrix != null) {
                val oriented = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
                if (oriented !== current) {
                    current.recycle()
                    current = oriented
                }
            }
            val scale = maxEdge.toFloat() / max(current.width, current.height).coerceAtLeast(1)
            if (scale < 1f) {
                val scaled = Bitmap.createScaledBitmap(
                    current,
                    (current.width * scale).roundToInt().coerceAtLeast(1),
                    (current.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== current) {
                    current.recycle()
                    current = scaled
                }
            }
            val out = ByteArrayOutputStream()
            check(current.compress(Bitmap.CompressFormat.JPEG, 90, out) && out.size() > 0) {
                "failed to compress zine jpeg"
            }
            out.toByteArray()
        } finally {
            if (!current.isRecycled) current.recycle()
        }
    }

    private fun centerCropSquareBitmap(decoded: Bitmap, maxEdge: Int = 384): Bitmap {
        val edge = minOf(decoded.width, decoded.height).coerceAtLeast(1)
        val left = (decoded.width - edge) / 2
        val top = (decoded.height - edge) / 2
        val cropped = Bitmap.createBitmap(decoded, left, top, edge, edge)
        if (cropped !== decoded) decoded.recycle()
        val targetSize = minOf(maxEdge, edge)
        return if (edge > targetSize) {
            Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true).also { cropped.recycle() }
        } else {
            cropped
        }
    }

    private fun decodeAttachmentBitmap(context: Context, image: Attachment): Bitmap {
        val inline = com.simplechat.app.data.AttachmentFiles.materialize(context, image)
        val bytes = Base64.decode(inline.data, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("undecodable badge image")
    }

    private fun saveBadgeBitmap(slot: ZineBadgeSlot, decoded: Bitmap): String {
        val scaled = centerCropSquareBitmap(decoded, maxEdge = 384)
        dir.mkdirs()
        val prefix = when (val season = slot.season) {
            null -> "custom-paw-"
            else -> "custom-stamp-${season.id}-"
        }
        val output = File.createTempFile(prefix, ".png", dir)
        try {
            output.outputStream().use { stream -> check(scaled.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
            synchronized(store) {
                val curSettings = store.readOrThrow().settings
                val previous = store.badgeFile(slot, curSettings)
                store.updateSettings { s ->
                    when (val season = slot.season) {
                        null -> s.copy(customPawFile = output.name)
                        else -> s.copy(customSeasonStamps = s.customSeasonStamps + (season.id to output.name))
                    }
                }
                if (previous != null && previous.name != output.name) {
                    deleteFileAndEvict(previous)
                }
            }
            ZineStamps.clearStampCache()
            return output.name
        } catch (error: Exception) {
            output.delete()
            throw error
        } finally {
            scaled.recycle()
        }
    }

    suspend fun importCustomPaw(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = AttachmentImport.decodeImage(context, uri, maxSide = 768)
            saveBadgeBitmap(ZineBadgeSlot.ATTENDANCE, decoded)
        }
    }

    /** 保存 AI 生成或内存附件为满勤主徽章图片。 */
    suspend fun saveCustomPawFromAttachment(context: Context, image: Attachment): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = decodeAttachmentBitmap(context, image)
            saveBadgeBitmap(ZineBadgeSlot.ATTENDANCE, decoded)
        }
    }

    /** 导入用户自定义的四季手账徽章图片（居中裁切缩放至 ≤384×384 PNG）。 */
    suspend fun importSeasonStamp(context: Context, animal: ZineSeasonAnimal, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = AttachmentImport.decodeImage(context, uri, maxSide = 768)
            saveBadgeBitmap(ZineBadgeSlot.fromAnimal(animal), decoded)
        }
    }

    /** 保存 AI 生成或内存附件为对应四季手账徽章图片。 */
    suspend fun saveSeasonStampFromAttachment(
        context: Context,
        animal: ZineSeasonAnimal,
        image: Attachment,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = decodeAttachmentBitmap(context, image)
            saveBadgeBitmap(ZineBadgeSlot.fromAnimal(animal), decoded)
        }
    }

    suspend fun clipImageToWeek(
        context: Context,
        image: Attachment,
        caption: String,
        weather: String = "",
        setAsCover: Boolean = false,
        anchor: java.time.LocalDate = java.time.LocalDate.now(),
    ): ClippedZinePolaroid = withContext(Dispatchers.IO) {
        val inline = com.simplechat.app.data.AttachmentFiles.materialize(context, image)
        val window = ZineCompiler.weekWindow(anchor)
        val bytes = Base64.decode(inline.data, Base64.DEFAULT)
        val jpegBytes = encodeNormalizedJpeg(bytes, MAX_COVER_EDGE, "undecodable clip image")
        dir.mkdirs()
        val now = System.currentTimeMillis()
        val clipFileName = writeWeekImage("clip", window.id, jpegBytes)
        var coverFileName: String? = null
        try {
            if (setAsCover) coverFileName = writeWeekImage("cover", window.id, jpegBytes)
            val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
            val wd = weekdays[(anchor.dayOfWeek.value - 1).coerceIn(0, 6)]
            val md = "%02d.%02d".format(anchor.monthValue, anchor.dayOfMonth)
            val cleanTitle = caption.trim().take(24).ifBlank { "$md 手账画作" }
            val entry = ClippedZinePolaroid(
                weekId = window.id,
                day = wd,
                date = md,
                title = cleanTitle,
                weather = weather.trim(),
                imageFile = clipFileName,
                createdAt = now,
            )
            synchronized(store) {
                val cur = store.read()
                val nextClips = (cur.clippedPolaroids + entry).takeLast(36)
                val currentIssue = cur.issues.firstOrNull { it.id == window.id }
                if (currentIssue?.isFinalized() == true) throw ZineFinalizedException()
                val acceptedCover = coverFileName?.takeUnless { currentIssue?.isCoverLocked() == true }
                val nextPendingCovers = if (acceptedCover != null) {
                    cur.pendingCovers + (window.id to acceptedCover)
                } else cur.pendingCovers
                val nextIssues = if (currentIssue != null) {
                    cur.issues.map { issue ->
                        if (issue.id != window.id) issue
                        else {
                            val mergedPolaroids = (listOf(entry.toPolaroid()) + issue.polaroids)
                                .distinctBy { it.imageFile }
                                .take(6)
                            val nextCover = acceptedCover ?: issue.coverFile
                            val nextMagazine = issue.magazineForCover(nextCover)
                            issue.copy(
                                polaroids = mergedPolaroids,
                                coverFile = nextCover,
                                coverIsArtwork = acceptedCover != null || issue.coverIsArtwork,
                                magazineCoverFile = nextMagazine,
                                magazineCoverIsFull = nextMagazine != null && issue.magazineCoverIsFull,
                                coverCaption = if (acceptedCover != null && caption.isNotBlank()) cleanTitle else issue.coverCaption,
                            )
                        }
                    }
                } else cur.issues
                val nextState = cur.copy(issues = nextIssues, clippedPolaroids = nextClips, pendingCovers = nextPendingCovers)
                val toDelete = buildList {
                    if (coverFileName != null) {
                        edits.unusedCoverFile(nextState, coverFileName)?.let(::add)
                        edits.unusedCoverFile(nextState, cur.pendingCovers[window.id])?.let(::add)
                        edits.unusedCoverFile(nextState, currentIssue?.coverFile)?.let(::add)
                        edits.unusedCoverFile(nextState, currentIssue?.magazineCoverFile)?.let(::add)
                    }
                    val dropped = cur.clippedPolaroids.dropLast((nextClips.size - 1).coerceAtLeast(0))
                    addAll(edits.unusedClipFiles(nextState, dropped.map { it.imageFile }))
                }.distinct()
                edits.persist(nextState, toDelete, synchronous = true)
            }
            entry
        } catch (error: Exception) {
            synchronized(store) {
                val state = store.read()
                val toDelete = buildList {
                    addAll(edits.unusedClipFiles(state, listOf(clipFileName)))
                    edits.unusedCoverFile(state, coverFileName)?.let(::add)
                }.distinct()
                edits.deleteFiles(toDelete)
            }
            throw error
        }
    }

    fun preserveExternalImage(fileName: String, sourceFile: File): Boolean {
        if (fileName.isBlank() || !sourceFile.isFile) return false
        val cur = store.read()
        val referenced = cur.issues.any { issue ->
            issue.coverFile == fileName ||
                issue.polaroids.any { it.imageFile == fileName } ||
                issue.days.any { it.rewardFile == fileName || it.photoFile == fileName }
        }
        if (!referenced) return false
        val bytes = sourceFile.readBytes()
        if (bytes.isEmpty()) return false
        dir.mkdirs()
        val createdFiles = mutableListOf<File>()
        return try {
            val nextIssues = cur.issues.map { issue ->
                val safeWeekId = issue.id.takeIf(ZineStore::isWeekId) ?: "2026-W01"
                val hasCoverRef = issue.coverFile == fileName
                val hasPolaroidRef = issue.polaroids.any { it.imageFile == fileName }
                val hasMedDayRef = issue.days.any { it.rewardFile == fileName || it.photoFile == fileName }
                val isProof = issue.days.any { it.photoFile == fileName }
                val isUnlockedReward = !isProof && issue.days.any { it.done && it.rewardFile == fileName }
                val archivedClip = if (hasPolaroidRef || hasMedDayRef) {
                    writeWeekImage("clip", safeWeekId, bytes).also { createdFiles += File(dir, it) }
                } else {
                    null
                }
                val nextCover = when {
                    !hasCoverRef -> issue.coverFile
                    (isProof || isUnlockedReward) && archivedClip != null -> archivedClip
                    else -> writeWeekImage("cover", safeWeekId, bytes).also { createdFiles += File(dir, it) }
                }
                val nextCoverIsArtwork = when {
                    !hasCoverRef -> issue.coverIsArtwork
                    isProof -> false
                    isUnlockedReward -> true
                    else -> issue.coverIsArtwork
                }
                val nextPolaroids = if (hasPolaroidRef && archivedClip != null) {
                    issue.polaroids.map { polaroid ->
                        if (polaroid.imageFile == fileName) polaroid.copy(imageFile = archivedClip) else polaroid
                    }
                } else {
                    issue.polaroids
                }
                val nextDays = if (hasMedDayRef && archivedClip != null) {
                    issue.days.map { day ->
                        day.copy(
                            rewardFile = if (day.rewardFile == fileName) archivedClip else day.rewardFile,
                            photoFile = if (day.photoFile == fileName) archivedClip else day.photoFile,
                        )
                    }
                } else {
                    issue.days
                }
                if (nextCover != issue.coverFile || nextCoverIsArtwork != issue.coverIsArtwork ||
                    nextPolaroids != issue.polaroids || nextDays != issue.days
                ) {
                    issue.copy(
                        coverFile = nextCover,
                        coverIsArtwork = nextCoverIsArtwork,
                        polaroids = nextPolaroids,
                        days = nextDays,
                    )
                } else {
                    issue
                }
            }
            // 调用方会在返回后删除外部文件，归档引用必须先落盘。
            edits.persist(cur.copy(issues = nextIssues), synchronous = true)
            true
        } catch (error: Exception) {
            createdFiles.forEach(::deleteFileAndEvict)
            throw error
        }
    }

    private fun writeWeekImage(prefix: String, weekId: String, bytes: ByteArray): String {
        dir.mkdirs()
        val tmp = File.createTempFile("$prefix-$weekId-", ".tmp", dir)
        val target = File(dir, tmp.name.removeSuffix(".tmp") + ".jpg")
        try {
            tmp.outputStream().use { stream ->
                stream.write(bytes)
                stream.flush()
                runCatching { stream.fd.sync() }
            }
            if (!target.exists() && tmp.renameTo(target)) return target.name
            val fallback = File.createTempFile("$prefix-$weekId-", ".jpg", dir)
            try {
                if (!tmp.renameTo(fallback)) {
                    fallback.writeBytes(bytes)
                }
                return fallback.name
            } catch (error: Exception) {
                fallback.delete()
                throw error
            } finally {
                tmp.delete()
            }
        } catch (error: Exception) {
            tmp.delete()
            throw error
        }
    }

    private companion object {
        private const val MAX_COVER_EDGE = 1600
    }
}
