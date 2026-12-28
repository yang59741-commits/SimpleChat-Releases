package com.simplechat.app.zine

import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

// ZineStore holds its monitor across each read / edit / persist transaction.
internal class ZineIssueEdits(
    val store: ZineStore,
    private val write: (ZineState, List<File>, Boolean) -> Unit,
    val deleteFiles: (List<File>) -> Unit,
) {
    fun persist(state: ZineState, filesToDelete: List<File> = emptyList(), synchronous: Boolean = false) {
        write(state, filesToDelete, synchronous)
    }

    internal fun clipExcerpt(
        text: String,
        note: String,
        color: Int,
        now: Long = System.currentTimeMillis(),
        source: ZineExcerptSource? = null,
    ) {
        require(text.isNotBlank() && text.length <= 2000 && note.length <= 160 && color in 0..3)
        val date = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val week = ZineCompiler.weekWindow(date).id
        val entry = ZineExcerpt(java.util.UUID.randomUUID().toString(), week, text.trim(), note.trim(), color, now, source)
        val state = store.read()
        val current = state.issues.firstOrNull { it.id == week }
        // 手账允许继续摘录。已定稿的周刊只保留装订时收录的内容。
        persist(if (current != null && !current.isFinalized()) {
            state.copy(issues = state.issues.map { if (it.id == week) it.copy(excerpts = listOf(entry) + it.excerpts) else it })
        } else {
            state.copy(pendingExcerpts = listOf(entry) + state.pendingExcerpts)
        }, synchronous = true)
    }

    internal fun removeExcerpt(entry: ZineExcerpt) {
        val state = store.read()
        val current = state.issues.firstOrNull { it.id == entry.weekId }
        if (current != null && current.isFinalized() && current.excerpts.any { it.id == entry.id }) {
            throw ZineFinalizedException()
        }
        persist(state.copy(
            issues = state.issues.map { issue ->
                if (issue.id == entry.weekId) issue.copy(excerpts = issue.excerpts.filterNot { it.id == entry.id }) else issue
            },
            pendingExcerpts = state.pendingExcerpts.filterNot { it.id == entry.id },
        ), synchronous = true)
    }

    fun saveIssue(issue: ZineIssue): ZineIssue {
        val cur = store.read()
        val existing = cur.issues.firstOrNull { it.id == issue.id }
        val now = System.currentTimeMillis()
        // 装订可能跨过截止时间。只回收未被引用的候选封面，不能用迟到的结果替换定稿。
        if (existing != null && existing.isFinalized(now)) {
            val pending = cur.pendingCovers[issue.id]
            val next = if (pending == null) cur else cur.copy(pendingCovers = cur.pendingCovers - issue.id)
            val discarded = listOfNotNull(pending, issue.coverFile).distinct().mapNotNull { unusedCoverFile(next, it) }
            if (pending != null) persist(next, discarded, synchronous = true) else deleteFiles(discarded)
            return existing
        }
        val oldCover = existing?.coverFile?.takeIf { store.coverFile(it)?.isFile == true }
        val keepOldCover = oldCover != null && (issue.autoBound || store.coverFile(issue.coverFile)?.isFile != true)
        val manualCover = cur.pendingCovers[issue.id]?.takeIf { store.coverFile(it)?.isFile == true }
        val nextCover = when {
            existing != null && existing.isCoverLocked(now) -> existing.coverAfterCheckIns(issue.days)
            manualCover != null -> manualCover
            keepOldCover -> oldCover
            else -> issue.coverFile
        }
        val clips = cur.clippedPolaroids.filter { it.weekId == issue.id }.sortedByDescending { it.createdAt }.map { it.toPolaroid() }
        val nextMagazine = existing?.magazineForCover(nextCover)
        val saved = issue.copy(
            createdAt = issue.createdAt.takeIf { it > 0L } ?: now,
            firstBoundAt = existing?.firstBoundAt ?: existing?.createdAt ?: issue.firstBoundAt,
            coverLockedByUser = existing?.coverLockedByUser ?: issue.coverLockedByUser,
            coverCaption = if (existing?.isCoverLocked(now) == true) existing.coverCaption else issue.coverCaption,
            excerpts = existing?.excerpts ?: (cur.excerptsFor(issue.id) + issue.excerpts).distinctBy { it.id },
            coverFile = nextCover,
            coverIsArtwork = when {
                nextCover == null -> false
                nextCover == existing?.coverFile -> existing.coverIsArtwork
                nextCover == manualCover -> true
                else -> issue.coverIsArtwork || clips.any { it.imageFile == nextCover }
            },
            magazineCoverFile = nextMagazine,
            magazineCoverIsFull = nextMagazine != null && existing.magazineCoverIsFull,
            magazineDesign = issue.magazineDesign ?: existing?.magazineDesign,
            polaroids = if (clips.isEmpty()) issue.polaroids else
                (clips + issue.polaroids).distinctBy { it.imageFile }.take(6),
            autoBound = issue.autoBound || existing?.autoBound == true,
            capsuleSealed = issue.capsuleSealed || existing?.capsuleSealed == true,
            sealed = issue.sealed && existing?.sealed != false,
        ).keepEditorialFrom(existing, scheduled = issue.autoBound)
        val nextIssues = (cur.issues.filterNot { it.id == saved.id } + saved)
            .sortedWith(compareByDescending<ZineIssue> { it.weekStartIso }.thenByDescending { it.vol })
        val nextState = cur.copy(
            issues = nextIssues, pendingCovers = cur.pendingCovers - issue.id,
            pendingExcerpts = cur.pendingExcerpts.filterNot { it.weekId == issue.id },
        )
        val toDelete = buildList {
            unusedCoverFile(nextState, oldCover)?.let(::add)
            unusedCoverFile(nextState, existing?.magazineCoverFile)?.let(::add)
            unusedCoverFile(nextState, manualCover)?.let(::add)
            if (issue.coverFile != saved.coverFile) unusedCoverFile(nextState, issue.coverFile)?.let(::add)
        }.distinct()
        persist(nextState, toDelete, synchronous = true)
        return saved
    }

    internal fun setIssueLocks(issueId: String, fields: Set<ZineEditorialField>, cover: Boolean) {
        val state = store.read()
        val updated = state.issues.map { issue ->
            if (issue.id != issueId || issue.isFinalized()) issue else issue.copy(
                lockedFields = fields,
                coverLockedByUser = cover,
                pendingCloudRetry = issue.pendingCloudRetry && (issue.editedFields + fields).size < ZineEditorialField.entries.size,
            )
        }
        if (updated != state.issues) persist(state.copy(issues = updated))
    }

    internal fun updateWeeklyCost(original: ZineIssue, cost: ZineWeeklyCost) {
        val state = store.readOrThrow()
        val current = state.issues.firstOrNull { it.id == original.id } ?: return
        if (current.isFinalized() || current.createdAt != original.createdAt || current.weeklyCost != original.weeklyCost) return
        persist(state.copy(issues = state.issues.map {
            if (it.id == original.id) it.copy(weeklyCost = cost) else it
        }))
    }

    fun updateEditorial(issueId: String, title: String, epigraph: String, letterText: String) {
        val state = store.readOrThrow()
        if (title.isBlank()) return
        val current = state.issues.firstOrNull { it.id == issueId } ?: throw IOException("Journal issue no longer exists")
        if (current.isFinalized()) throw ZineFinalizedException()
        persist(state.copy(issues = state.issues.map { issue ->
            if (issue.id != issueId) issue else issue.editText(title, epigraph, letterText)
        }), synchronous = true)
    }

    internal fun finishCloudRetry(issueId: String) {
        val state = store.read()
        persist(state.copy(issues = state.issues.map { if (it.id == issueId) it.copy(pendingCloudRetry = false) else it }))
    }

    internal fun applyPolishedEditorial(original: ZineIssue, polished: ZineIssue, scheduled: Boolean): ZineIssue? {
        val state = store.read()
        val current = state.issues.firstOrNull { it.id == original.id } ?: return null
        if (current.isFinalized() || current.title != original.title ||
            current.epigraph != original.epigraph || current.letter != original.letter
        ) return null
        val edited = current.copy(
            title = polished.title, epigraph = polished.epigraph, moods = polished.moods,
            magazineDesign = polished.magazineDesign ?: current.magazineDesign,
            letter = polished.letter, editorialSource = polished.editorialSource, pendingCloudRetry = false,
        ).keepEditorialFrom(current, scheduled)
        persist(state.copy(issues = state.issues.map { if (it.id == current.id) edited else it }))
        return edited
    }

    fun unsealIssue(issueId: String) {
        val cur = store.read()
        val next = cur.issues.map { if (it.id == issueId) it.copy(sealed = false) else it }
        if (next != cur.issues) persist(cur.copy(issues = next))
    }

    fun sealCapsule(issueId: String) {
        val cur = store.read()
        val next = cur.issues.map { if (it.id == issueId && !it.isFinalized()) it.copy(capsuleSealed = true) else it }
        if (next != cur.issues) persist(cur.copy(issues = next))
    }

    internal fun attachMagazineCover(
        issueId: String,
        sourceName: String,
        fileName: String,
        design: String? = null,
        fullCover: Boolean = false,
        replaceExisting: Boolean = false,
    ): Boolean {
        val state = store.read()
        val issue = state.issues.firstOrNull { it.id == issueId }
        val hasExistingMagazine = issue != null && store.coverFile(issue.magazineCoverFile)?.isFile == true
        if (issue == null || issue.isFinalized() || issue.coverFile != sourceName || !PersonalArchive.isSafeName(sourceName) ||
            sourceName == fileName || store.coverFile(fileName)?.isFile != true ||
            (!replaceExisting && hasExistingMagazine)
        ) {
            unusedCoverFile(state, fileName)?.let { deleteFiles(listOf(it)) }
            return false
        }
        val nextDesign = design?.takeIf { it.isNotBlank() }
        val previousMagazine = issue.magazineCoverFile.takeIf { it != fileName }
        val nextState = state.copy(issues = state.issues.map {
            if (it.id == issueId) it.copy(
                magazineCoverFile = fileName,
                magazineCoverIsFull = fullCover,
                magazineDesign = nextDesign ?: it.magazineDesign,
            ) else it
        })
        val toDelete = listOfNotNull(unusedCoverFile(nextState, previousMagazine))
        // 月份书架的杂志封面可补画或重画，内页原画、锁状态与定稿时间均保持不变。
        persist(nextState, toDelete)
        return true
    }

    internal fun saveMagazineDesign(issueId: String, design: String) {
        if (design.isBlank()) return
        val state = store.read()
        val updated = state.issues.map { issue ->
            if (issue.id == issueId && !issue.isFinalized() && issue.magazineDesign != design) issue.copy(magazineDesign = design) else issue
        }
        if (updated != state.issues) persist(state.copy(issues = updated))
    }

    internal fun discardUnusedCover(fileName: String) {
        val state = store.read()
        unusedCoverFile(state, fileName)?.let { deleteFiles(listOf(it)) }
    }

    fun updateIssueCover(issueId: String, coverFile: String, caption: String? = null): Boolean {
        val cur = store.read()
        val old = cur.issues.firstOrNull { it.id == issueId }
        // 画图期间可能刚好跨过定稿时间，写入前再按当前这期判断。
        if (old == null || old.isCoverLocked()) {
            unusedCoverFile(cur, coverFile)?.let { deleteFiles(listOf(it)) }
            return false
        }
        val next = cur.issues.map {
            if (it.id == issueId) {
                val nextMagazine = it.magazineForCover(coverFile)
                it.copy(
                    coverFile = coverFile,
                    coverIsArtwork = ZineStore.isCoverName(coverFile),
                    magazineCoverFile = nextMagazine,
                    magazineCoverIsFull = nextMagazine != null && it.magazineCoverIsFull,
                    coverCaption = caption?.takeIf { c -> c.isNotBlank() } ?: it.coverCaption,
                )
            } else it
        }
        val nextState = cur.copy(issues = next, pendingCovers = cur.pendingCovers - issueId)
        val toDelete = listOfNotNull(
            unusedCoverFile(nextState, old.coverFile),
            unusedCoverFile(nextState, old.magazineCoverFile),
            unusedCoverFile(nextState, cur.pendingCovers[issueId]),
        ).distinct()
        persist(nextState, toDelete)
        return true
    }

    fun unusedCoverFile(state: ZineState, name: String?): File? =
        if (name != null && name !in state.pendingCovers.values &&
            state.issues.none { it.coverFile == name || it.magazineCoverFile == name }
        ) {
            store.coverFile(name)
        } else {
            null
        }

    fun unusedClipFiles(state: ZineState, candidates: List<String>): List<File> {
        if (candidates.isEmpty()) return emptyList()
        val retained = state.clippedPolaroids.mapTo(HashSet()) { it.imageFile }
        state.issues.forEach { issue ->
            issue.coverFile?.let(retained::add)
            issue.polaroids.mapNotNullTo(retained) { it.imageFile }
            issue.days.forEach { day ->
                day.photoFile?.let(retained::add)
                day.rewardFile?.let(retained::add)
            }
        }
        return candidates.filterNot(retained::contains).distinct().mapNotNull { store.clipFile(it) }
    }

    fun syncMemoryPinned(memoryId: String, pinned: Boolean) {
        val cur = store.read()
        var changed = false
        val next = cur.issues.map { issue ->
            if (issue.isFinalized() || issue.memories.none { it.id == memoryId }) {
                issue
            } else {
                changed = true
                issue.copy(
                    memories = issue.memories.map { if (it.id == memoryId) it.copy(pinned = pinned) else it },
                )
            }
        }
        if (changed) persist(cur.copy(issues = next))
    }

    fun syncMedication(
        medicationState: MedicationState,
        rewardState: RewardState,
        day: LocalDate? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val cur = store.read()
        if (cur.issues.isEmpty()) return false
        val targetWeekIds = if (day != null) {
            setOf(ZineCompiler.weekWindow(day, zone).id)
        } else {
            val today = LocalDate.now(zone)
            setOf(
                ZineCompiler.weekWindow(today, zone).id,
                ZineCompiler.weekWindow(today.minusWeeks(1), zone).id,
            )
        }
        var changed = false
        val droppedMagazines = mutableListOf<String>()
        val nextIssues = cur.issues.map { issue ->
            if (issue.id !in targetWeekIds) {
                issue
            } else {
                val synced = ZineCompiler.syncIssueWithMedication(
                    issue = issue,
                    medicationState = medicationState,
                    rewardState = rewardState,
                    clippedPolaroids = cur.clippedPolaroids,
                    zone = zone,
                )
                if (synced != issue) {
                    changed = true
                    if (synced.magazineCoverFile == null) issue.magazineCoverFile?.let(droppedMagazines::add)
                    synced
                } else {
                    issue
                }
            }
        }
        if (changed) {
            val next = cur.copy(issues = nextIssues)
            persist(next, droppedMagazines.mapNotNull { unusedCoverFile(next, it) })
        }
        return changed
    }

    fun deleteIssue(issueId: String) {
        val cur = store.read()
        val target = cur.issues.firstOrNull { it.id == issueId } ?: return
        val removed = cur.clippedPolaroids.filter { it.weekId == issueId }
        val nextState = cur.copy(
            issues = cur.issues.filterNot { it.id == issueId },
            clippedPolaroids = cur.clippedPolaroids.filterNot { it.weekId == issueId },
            pendingCovers = cur.pendingCovers - issueId,
        )
        val toDelete = buildList {
            unusedCoverFile(nextState, target.coverFile)?.let(::add)
            unusedCoverFile(nextState, target.magazineCoverFile)?.let(::add)
            unusedCoverFile(nextState, cur.pendingCovers[issueId])?.let(::add)
            val clips = removed.map { it.imageFile } + target.polaroids.mapNotNull { it.imageFile } +
                listOfNotNull(target.coverFile) + target.days.flatMap { listOfNotNull(it.photoFile, it.rewardFile) }
            addAll(unusedClipFiles(nextState, clips))
        }.distinct()
        persist(nextState, toDelete)
    }

}
