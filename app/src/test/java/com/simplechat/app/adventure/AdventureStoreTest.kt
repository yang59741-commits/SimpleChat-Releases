package com.simplechat.app.adventure

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AdventureStoreTest {

    private lateinit var tempDir: File
    private lateinit var store: AdventureStore

    private val zombieStory: AdventureBlueprint =
        AdventureCatalog.builtInById("builtin_zombie_normal")!!
    private val apocalypseStory: AdventureBlueprint =
        AdventureCatalog.builtInById("builtin_apocalypse_7h")!!

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("adventure-store-test").toFile()
        store = AdventureStore(tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun registerNewRunSetsInProgressStatusAndRecordsInitialOpeningVisit() {
        val initial = store.progressFor(zombieStory.id)
        assertEquals(AdventureBookStatus.UNPLAYED, initial.status(hasActiveUnfinishedRun = false))
        assertNull(initial.activeConversationId)
        assertNull(initial.latestConversationId)
        assertTrue(initial.conversationIds.isEmpty())

        store.registerNewRun(
            story = zombieStory,
            conversationId = "conv-1",
            openingMessageId = "msg-open-1",
            now = 1_000L,
        )

        val progress = store.progressFor(zombieStory.id)
        assertEquals(AdventureBookStatus.IN_PROGRESS, progress.status(hasActiveUnfinishedRun = true))
        assertEquals(AdventureBookStatus.IN_PROGRESS, progress.status(hasActiveUnfinishedRun = false))
        assertEquals("conv-1", progress.activeConversationId)
        assertEquals("conv-1", progress.latestConversationId)
        assertEquals(listOf("conv-1"), progress.conversationIds)
        assertEquals(1_000L, progress.updatedAt)

        val visits = progress.visitsFor("conv-1")
        assertEquals(1, visits.size)
        val openingVisit = visits.single()
        assertEquals("opening", openingVisit.nodeId)
        assertEquals(zombieStory.openingNode()!!.title, openingVisit.title)
        assertEquals(AdventureNodeKind.OPENING, openingVisit.kind)
        assertEquals("msg-open-1", openingVisit.anchorMessageId)
        assertEquals(1_000L, openingVisit.reachedAt)

        assertEquals(zombieStory.id, store.storyForConversation("conv-1").id)
        assertEquals(progress, store.state.value.progressByStory[zombieStory.id])
    }

    @Test
    fun recordNodeVisitsAppendsNonDuplicateVisitsWithoutStoringMessageText() {
        store.registerNewRun(zombieStory, "conv-1", "msg-1", now = 1_000L)

        val exploreNode = zombieStory.exploreNode()!!
        val branchA = zombieStory.nodeById("branch_a")!!

        val exploreVisit = AdventureNodeVisit(
            nodeId = exploreNode.id,
            title = exploreNode.title,
            kind = exploreNode.kind,
            anchorMessageId = "msg-2",
            reachedAt = 2_000L,
        )
        val branchVisit = AdventureNodeVisit(
            nodeId = branchA.id,
            title = branchA.title,
            kind = branchA.kind,
            anchorMessageId = "msg-3",
            reachedAt = 3_000L,
        )

        store.recordNodeVisits(zombieStory.id, "conv-1", listOf(exploreVisit, branchVisit), now = 3_000L)
        // Re-recording identical visit must not duplicate
        store.recordNodeVisits(zombieStory.id, "conv-1", listOf(exploreVisit), now = 3_500L)
        // Empty list is a no-op
        store.recordNodeVisits(zombieStory.id, "conv-1", emptyList(), now = 3_600L)

        var visits = store.progressFor(zombieStory.id).visitsFor("conv-1")
        assertEquals(listOf("opening", "explore", "branch_a"), visits.map { it.nodeId })

        // Updating an existing node with a newer anchor updates in-place instead of duplicating
        val retriedBranchVisit = branchVisit.copy(anchorMessageId = "msg-3-retry", reachedAt = 4_000L)
        store.recordNodeVisits(zombieStory.id, "conv-1", listOf(retriedBranchVisit), now = 4_000L)

        visits = store.progressFor(zombieStory.id).visitsFor("conv-1")
        assertEquals(3, visits.size)
        assertEquals("msg-3-retry", visits.last().anchorMessageId)
        assertEquals(setOf("opening", "explore", "branch_a"), store.progressFor(zombieStory.id).allVisitedNodeIds())

        // Latest visit lookup across multiple conversations picks the most recent timestamp
        store.registerNewRun(zombieStory, "conv-2", "msg-2-open", now = 5_000L)
        val newerExplore = exploreVisit.copy(anchorMessageId = "msg-2-explore", reachedAt = 6_000L)
        store.recordNodeVisits(zombieStory.id, "conv-2", listOf(newerExplore), now = 6_000L)
        val latestExplore = store.progressFor(zombieStory.id).latestVisitForNode("explore")
        assertEquals("conv-2" to newerExplore, latestExplore)

        // Persisted JSON only stores node metadata & anchor IDs, never raw chat transcript content
        val persistedJson = File(tempDir, "adventure_store.json").readText()
        assertTrue(persistedJson.contains("msg-3-retry"))
        assertTrue(persistedJson.contains("branch_a"))
        assertFalse(persistedJson.contains("\"content\""))
        assertFalse(persistedJson.contains("\"messages\""))
    }

    @Test
    fun markRunCompletedTransitionsStatusUnlocksEndingsAndTracksAllEndingsUnlocked() {
        val endingA = zombieStory.nodeById("ending_a")!!
        val endingB = zombieStory.nodeById("ending_b")!!
        val endingHidden = zombieStory.nodeById("ending_hidden")!!

        // Run 1 -> ending_a
        store.registerNewRun(zombieStory, "conv-1", "msg-1-open", now = 1_000L)
        store.markRunCompleted(
            storyId = zombieStory.id,
            conversationId = "conv-1",
            endingNode = endingA,
            anchorMessageId = "msg-1-end",
            now = 2_000L,
        )

        var progress = store.progressFor(zombieStory.id)
        assertEquals(AdventureBookStatus.COMPLETED, progress.status(hasActiveUnfinishedRun = false))
        assertNull(progress.activeConversationId)
        assertEquals("conv-1", progress.latestConversationId)
        assertEquals(setOf("ending_a"), progress.unlockedEndingIds)
        assertEquals("ending_a", progress.latestEndingId)
        assertEquals("ending_a", store.endingIdForConversation("conv-1"))
        assertFalse(progress.allEndingsUnlocked(zombieStory))
        assertTrue(
            progress.visitsFor("conv-1").any {
                it.nodeId == "ending_a" && it.anchorMessageId == "msg-1-end" && !it.isHidden
            },
        )

        // Run 2 -> ending_b
        store.registerNewRun(zombieStory, "conv-2", "msg-2-open", now = 3_000L)
        store.markRunCompleted(zombieStory.id, "conv-2", endingB, "msg-2-end", now = 4_000L)
        progress = store.progressFor(zombieStory.id)
        assertEquals(setOf("ending_a", "ending_b"), progress.unlockedEndingIds)
        assertFalse(progress.allEndingsUnlocked(zombieStory))

        // Run 3 -> ending_hidden (all endings now unlocked)
        store.registerNewRun(zombieStory, "conv-3", "msg-3-open", now = 5_000L)
        store.markRunCompleted(zombieStory.id, "conv-3", endingHidden, "msg-3-end", now = 6_000L)
        progress = store.progressFor(zombieStory.id)
        assertNull(progress.activeConversationId)
        assertEquals("conv-3", progress.latestConversationId)
        assertEquals(setOf("ending_a", "ending_b", "ending_hidden"), progress.unlockedEndingIds)
        assertEquals("ending_hidden", progress.latestEndingId)
        assertEquals("ending_hidden", store.endingIdForConversation("conv-3"))
        assertTrue(progress.allEndingsUnlocked(zombieStory))
        assertTrue(
            progress.visitsFor("conv-3").any {
                it.nodeId == "ending_hidden" && it.isHidden && it.anchorMessageId == "msg-3-end"
            },
        )
    }

    @Test
    fun yiHuiBottleCapRequiresBothBranchesAndBothEndingsAndSurvivesRunCleanup() {
        val book = YiHuiStory.blueprint
        fun visit(run: String, id: String) {
            val node = requireNotNull(book.nodeById(id))
            store.recordNodeVisits(book.id, run, listOf(AdventureNodeVisit(id, node.title, node.kind, "$run-$id")))
        }
        fun progress() = store.progressFor(book.id)

        store.registerNewRun(book, "first", "open-1")
        visit("first", "explore")
        assertEquals(0, progress().collectionPercent(book))
        visit("first", "branch_a")
        assertEquals(25, progress().collectionPercent(book))
        visit("first", "core_event")
        store.markRunCompleted(book.id, "first", book.nodeById("ending_a"), "end-1")
        assertEquals(50, progress().collectionPercent(book))

        store.registerNewRun(book, "second", "open-2")
        visit("second", "branch_a")
        assertEquals(50, progress().collectionPercent(book))
        store.markRunCompleted(book.id, "second", book.nodeById("ending_hidden"), "end-2")
        assertEquals(75, progress().collectionPercent(book))
        assertTrue(progress().allEndingsUnlocked(book))
        assertFalse(progress().isFullyCollected(book))

        store.registerNewRun(book, "third", "open-3")
        visit("third", "branch_b")
        assertEquals(100, progress().collectionPercent(book))
        assertTrue(progress().isFullyCollected(book))
        store.registerNewRun(book, "fourth", "open-4")
        store.removeConversations(listOf("first", "second", "third"))
        val restored = AdventureStore(tempDir).progressFor(book.id)
        assertEquals(100, restored.collectionPercent(book))
        assertTrue(restored.isFullyCollected(book))
    }

    @Test
    fun customBooksStillOnlyRequireEveryEndingForFullCollection() {
        val custom = store.addOrUpdateCustomStory(YiHuiStory.blueprint.copy(id = "custom_local"))
        store.markRunCompleted(custom.id, "first", custom.nodeById("ending_a"), "end-1")
        assertFalse(store.progressFor(custom.id).isFullyCollected(custom))
        store.markRunCompleted(custom.id, "second", custom.nodeById("ending_hidden"), "end-2")
        assertTrue(store.progressFor(custom.id).isFullyCollected(custom))
    }

    @Test
    fun successfulTurnConsumesOnlyItsOwnHintEvenWithoutANewNode() {
        val visit = AdventureNodeVisit("branch_b", "B", AdventureNodeKind.BRANCH, "msg-2")
        store.registerSilentBranch(zombieStory.id, "one", emptyList(), "branch_b")
        store.registerSilentBranch(zombieStory.id, "two", listOf(visit), "core_event")
        store.registerSilentBranch(zombieStory.id, "three", emptyList(), "branch_a")

        store.recordNodeVisits(zombieStory.id, "one", listOf(visit), consumePendingHint = true)
        store.recordNodeVisits(zombieStory.id, "two", listOf(visit), consumePendingHint = true)
        assertEquals("branch_a", store.pendingBranchHintFor("three"))
        store.recordNodeVisits(zombieStory.id, "three", emptyList(), consumePendingHint = true)

        val saved = AdventureStore(tempDir)
        assertTrue(saved.read().pendingBranchHintByConversation.isEmpty())
        assertEquals(listOf(visit), saved.progressFor(zombieStory.id).visitsFor("one"))
        assertEquals(listOf(visit), saved.progressFor(zombieStory.id).visitsFor("two"))
        assertTrue(saved.progressFor(zombieStory.id).visitsFor("three").isEmpty())
    }

    @Test
    fun failedTurnSaveLeavesBothVisitAndHintUntouched() {
        val visit = AdventureNodeVisit("branch_a", "A", AdventureNodeKind.BRANCH, "msg-1")
        store.registerSilentBranch(zombieStory.id, "one", emptyList(), "branch_a")
        val before = store.read()
        // 用目录占住临时文件名，模拟设备无法写入下一份存档。
        assertTrue(File(tempDir, "adventure_store.json.tmp").mkdir())
        val failure = runCatching {
            store.recordNodeVisits(zombieStory.id, "one", listOf(visit), consumePendingHint = true)
        }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertEquals(before, store.read())
        assertEquals(before, AdventureStore(tempDir).read())
    }

    @Test
    fun registerSilentBranchPreservesInheritedVisitsSetsHintAndKeepsCompletedEndings() {
        val openingVisit = AdventureNodeVisit(
            nodeId = "opening",
            title = zombieStory.openingNode()!!.title,
            kind = AdventureNodeKind.OPENING,
            anchorMessageId = "msg-1",
            reachedAt = 1_000L,
        )
        val exploreVisit = AdventureNodeVisit(
            nodeId = "explore",
            title = zombieStory.exploreNode()!!.title,
            kind = AdventureNodeKind.EXPLORE,
            anchorMessageId = "msg-2",
            reachedAt = 2_000L,
        )
        val branchAVisit = AdventureNodeVisit(
            nodeId = "branch_a",
            title = zombieStory.nodeById("branch_a")!!.title,
            kind = AdventureNodeKind.BRANCH,
            anchorMessageId = "msg-3",
            reachedAt = 3_000L,
        )

        // Finish first run on branch_a -> ending_a
        store.registerNewRun(zombieStory, "conv-1", "msg-1", now = 1_000L)
        store.recordNodeVisits(zombieStory.id, "conv-1", listOf(exploreVisit, branchAVisit), now = 3_000L)
        store.markRunCompleted(
            storyId = zombieStory.id,
            conversationId = "conv-1",
            endingNode = zombieStory.nodeById("ending_a"),
            anchorMessageId = "msg-4",
            now = 4_000L,
        )

        // Branch silently from explore toward branch_b
        val inherited = listOf(openingVisit, exploreVisit)
        store.registerSilentBranch(
            storyId = zombieStory.id,
            newConversationId = "conv-branch-b",
            inheritedVisits = inherited,
            pendingBranchNodeId = "branch_b",
            now = 5_000L,
        )

        val progress = store.progressFor(zombieStory.id)
        assertEquals("conv-branch-b", progress.activeConversationId)
        assertEquals("conv-branch-b", progress.latestConversationId)
        assertEquals(listOf("conv-1", "conv-branch-b"), progress.conversationIds)
        assertEquals(inherited, progress.visitsFor("conv-branch-b"))
        assertEquals(
            listOf("opening", "explore", "branch_a", "ending_a"),
            progress.visitsFor("conv-1").map { it.nodeId },
        )
        assertEquals(setOf("ending_a"), progress.unlockedEndingIds)
        assertEquals(AdventureBookStatus.IN_PROGRESS, progress.status(hasActiveUnfinishedRun = true))
        assertEquals("branch_b", store.pendingBranchHintFor("conv-branch-b"))
        assertEquals(zombieStory.id, store.storyForConversation("conv-branch-b").id)

        // Explicitly clearing the branch hint works
        store.clearPendingBranchHint("conv-branch-b")
        assertNull(store.pendingBranchHintFor("conv-branch-b"))

        // Completing a branched run also auto-clears any pending branch hint and preserves prior endings
        store.registerSilentBranch(
            storyId = zombieStory.id,
            newConversationId = "conv-branch-hidden",
            inheritedVisits = inherited,
            pendingBranchNodeId = "ending_hidden",
            now = 6_000L,
        )
        assertEquals("ending_hidden", store.pendingBranchHintFor("conv-branch-hidden"))

        store.markRunCompleted(
            storyId = zombieStory.id,
            conversationId = "conv-branch-hidden",
            endingNode = zombieStory.nodeById("ending_hidden"),
            anchorMessageId = "msg-hidden-end",
            now = 7_000L,
        )
        assertNull(store.pendingBranchHintFor("conv-branch-hidden"))
        assertNull(store.progressFor(zombieStory.id).activeConversationId)
        assertEquals(setOf("ending_a", "ending_hidden"), store.progressFor(zombieStory.id).unlockedEndingIds)
    }

    @Test
    fun persistsAcrossNewStoreInstanceAndHandlesCorruptFileGracefully() {
        val custom = store.addOrUpdateCustomStory(
            AdventureBlueprint(
                id = "custom_persist_test",
                genre = AdventureGenre.HEALING,
                title = "屋顶温室里的风铃",
                hook = "城市屋顶有一座只对失眠者开放的发光温室。",
                background = "夏夜失眠的你们沿着老式消防梯爬上屋顶，发现原本空旷的天台多出一座挂满玻璃风铃的透明温室，里面开着只在深夜盛放的蓝白色花朵。",
                goal = "听完风铃里藏着的愿望，在黎明前回到天台出口。",
                npcs = listOf(AdventureNpc("阿青", "给夜花浇水的园丁")),
                scenes = listOf("天台铁门", "发光玻璃温室"),
            ),
        )
        store.registerNewRun(zombieStory, "conv-1", "msg-1", now = 1_000L)
        store.markRunCompleted(zombieStory.id, "conv-1", zombieStory.nodeById("ending_a"), "msg-2", now = 2_000L)
        store.registerSilentBranch(
            storyId = zombieStory.id,
            newConversationId = "conv-2",
            inheritedVisits = listOf(
                AdventureNodeVisit("opening", "故事开端", AdventureNodeKind.OPENING, "msg-1", 1_000L),
            ),
            pendingBranchNodeId = "branch_b",
            now = 3_000L,
        )

        val expectedSnapshot = store.read()

        val reloaded = AdventureStore(tempDir)
        assertEquals(expectedSnapshot, reloaded.read())
        assertEquals(custom, reloaded.storyById(custom.id))
        assertEquals(setOf("ending_a"), reloaded.progressFor(zombieStory.id).unlockedEndingIds)
        assertEquals("ending_a", reloaded.endingIdForConversation("conv-1"))
        assertEquals("conv-2", reloaded.progressFor(zombieStory.id).activeConversationId)
        assertEquals("branch_b", reloaded.pendingBranchHintFor("conv-2"))
        assertEquals(zombieStory.id, reloaded.storyForConversation("conv-2").id)

        // Corrupted JSON file should fall back cleanly to an empty state instead of throwing
        val corruptDir = Files.createTempDirectory("adventure-store-corrupt").toFile()
        try {
            File(corruptDir, "adventure_store.json").writeText("{corrupted-json")
            val recovered = AdventureStore(corruptDir)
            assertEquals(AdventureStoreState(), recovered.read())
            recovered.registerNewRun(zombieStory, "new", "first")
            assertEquals("{corrupted-json", corruptDir.listFiles()!!.single {
                it.name.startsWith("adventure_unreadable_")
            }.readText())
            assertEquals("new", AdventureStore(corruptDir).progressFor(zombieStory.id).activeConversationId)
        } finally {
            corruptDir.deleteRecursively()
        }
    }

    @Test
    fun importingTemplateAndGeneratedStoriesCannotRewriteLiveOrArchivedRuns() {
        val template = zombieStory.copy(id = "custom_template", builtIn = false)
        val first = store.importCustomStories(listOf(template)).single()
        store.registerNewRun(first, "first", "opening")
        store.markRunCompleted(first.id, "first", first.nodeById("ending_a"), "last")
        val incoming = template.copy(title = "第二本", npcs = listOf(AdventureNpc("船长", "领航")))
        val ai = requireNotNull(AdventureCatalog.parseAiGenerated(AdventureCatalog.exportJson(incoming)))
        val (second, repeated) = store.importCustomStories(listOf(ai, ai.copy(createdAt = 100L)))
        assertEquals(second.id, repeated.id)
        assertFalse(first.id == second.id)
        assertEquals(first, store.storyForConversation("first"))
        assertEquals("ending_a", store.endingIdForConversation("first"))
        assertTrue(store.deleteCustomStory(first.id))
        val third = store.importCustomStories(listOf(template.copy(title = "第三本"))).single()
        assertFalse(first.id == third.id)
        assertTrue(store.isArchivedRun("first"))
        assertEquals(first, store.storyForConversation("first"))
        assertEquals(setOf(second.id, third.id), store.backupShelf().map { it.id }.toSet())
        assertTrue(store.importCustomStories(listOf(template.copy(nodes = template.endingNodes()))).isEmpty())
    }

    @Test
    fun restoringIdenticalBooksWithDifferentIdsDoesNotMergeTheirRunHistories() {
        val one = zombieStory.copy(id = "edition_one", builtIn = false)
        val two = one.copy(id = "edition_two")
        store.restoreBackupRun("first", one, true, "ending_a", 1L, archived = true)
        store.restoreBackupRun("second", two, false, null, 2L)
        store.restoreBackupShelf(listOf(two))
        assertEquals(listOf(two.id), store.read().customStories.map { it.id })
        assertEquals(one.id, store.storyForConversation("first").id)
        assertTrue(store.isArchivedRun("first"))
        assertEquals(setOf("ending_a"), store.progressFor(one.id).unlockedEndingIds)
        assertTrue(store.progressFor(two.id).unlockedEndingIds.isEmpty())
    }

    @Test
    fun archivedRunStaysOffTheShelfWhenRestoredOrReplacedWithoutABlueprint() {
        val book = zombieStory.copy(id = "local", builtIn = false)
        store.restoreBackupRun("run", book, true, "ending_a", 42L, archived = true)
        assertTrue(store.isArchivedRun("run"))
        assertTrue(store.backupShelf().isEmpty())
        store.resetMappedRun("run", completed = false, updatedAt = 45L)
        val reopened = AdventureStore(tempDir)
        assertEquals(book.title, reopened.storyForConversation("run", "改名").title)
        assertTrue(reopened.isArchivedRun("run"))
        assertTrue(reopened.backupShelf().isEmpty())
        assertNull(reopened.endingIdForConversation("run"))
        assertTrue(reopened.progressFor(book.id).visitsFor("run").isEmpty())
    }

    @Test
    fun backupRestoresOnlyTheMappedRunAndPreservesConflictingLocalStories() {
        val local = store.addOrUpdateCustomStory(zombieStory.copy(id = "custom_game", title = "原版"))
        val incoming = local.copy(title = "另一本", customCoverFile = "/local/cover.png")
        store.restoreBackupRun("run-1", incoming, true, "ending_b", 1L)
        store.restoreBackupRun("run-2", incoming, false, "ending_hidden", 2L)
        val restored = store.storyForConversation("run-1", "我改过标题")
        assertTrue(restored.id != local.id)
        assertEquals(local, store.storyById(local.id))
        assertEquals(restored, store.storyForConversation("run-2"))
        assertEquals(2, store.read().customStories.size)
        assertNull(restored.customCoverFile)
        assertEquals("ending_b", store.endingIdForConversation("run-1"))
        assertNull(store.endingIdForConversation("run-2"))
        assertEquals(setOf("ending_b"), store.progressFor(restored.id).unlockedEndingIds)
        assertTrue(store.progressFor(restored.id).visitsFor("run-1").isEmpty())
        assertEquals(restored, store.backupBlueprint("run-2"))
        assertNull(store.backupBlueprint("unknown"))
    }

    @Test
    fun oldRunsRestoreTheirOwnRouteAndCastWithoutPuttingBooksBackOnTheShelf() {
        val book = AdventureCatalog.builtInStories.single()
        val custom = store.addOrUpdateCustomStory(zombieStory.copy(id = "custom_local", title = "我的故事"))
        store.restoreBackupRun("old", zombieStory, true, "ending_hidden", 1L)
        val reopened = AdventureStore(tempDir)
        assertEquals(listOf(book, custom), reopened.allStories())
        assertNull(reopened.storyById(zombieStory.id))
        assertEquals(book, reopened.storyById(book.id))
        val old = reopened.storyForConversation("old", book.title)
        assertEquals("最后两个正常人", old.title)
        assertEquals(listOf("老周", "小陈"), old.npcs.map { it.name })
        assertEquals("ending_hidden", reopened.endingIdForConversation("old"))
        assertEquals("隐藏结局 · 老周的保温杯", old.nodeById("ending_hidden")?.title)
        assertEquals(old.id, reopened.backupBlueprint("old")?.id)
        assertTrue(reopened.progressFor(book.id).unlockedEndingIds.isEmpty())
    }

    @Test
    fun builtinBackupsUseOnlyInstalledDefinitionAndValidateEndings() {
        store.restoreBackupRun("known", zombieStory.copy(title = "changed"), true, "branch_a", 1L)
        assertEquals(zombieStory, store.storyForConversation("known"))
        assertNull(store.endingIdForConversation("known"))
        store.restoreBackupRun("unknown", zombieStory.copy(id = "fake_builtin"), true, "ending_a", 2L)
        assertNull(store.backupBlueprint("unknown"))
        assertTrue(store.read().customStories.isEmpty())
    }

    @Test
    fun missingBlueprintNeverBorrowsTheCloudTrainOrAnotherRunsProgress() {
        val first = store.storyForConversation("one", "失落的小镇")
        val second = store.storyForConversation("two", "失落的小镇")
        assertEquals("失落的小镇", first.title)
        assertFalse(first.id == second.id)
        assertEquals(AdventureCatalog.legacyCloudStory(), store.storyForConversation("old", "The Last Train to Cloud Castle"))
    }

    @Test
    fun orphanSweepKeepsRunsRegisteredAfterItsSnapshot() {
        store.registerNewRun(zombieStory, "gone", "old")
        val candidates = store.read().storyIdByConversation.keys
        store.registerNewRun(apocalypseStory, "new", "first")
        store.pruneOrphans(emptySet(), candidates)
        assertEquals(mapOf("new" to apocalypseStory.id), store.read().storyIdByConversation)
        assertEquals(zombieStory, store.storyForConversation("copy", zombieStory.title + "（副本 2）"))
    }

    @Test
    fun removeConversationsAndPruneOrphansCleanUpDeadState() {
        // Story 1: completed conv-1 (ending_a) + active silent branch conv-2 (hint branch_b)
        store.registerNewRun(zombieStory, "conv-1", "msg-1", now = 1_000L)
        store.markRunCompleted(zombieStory.id, "conv-1", zombieStory.nodeById("ending_a"), "msg-2", now = 2_000L)
        store.registerSilentBranch(
            storyId = zombieStory.id,
            newConversationId = "conv-2",
            inheritedVisits = listOf(
                AdventureNodeVisit("opening", "故事开端", AdventureNodeKind.OPENING, "msg-1", 1_000L),
            ),
            pendingBranchNodeId = "branch_b",
            now = 3_000L,
        )

        // Story 2: live active run conv-3
        store.registerNewRun(apocalypseStory, "conv-3", "msg-3", now = 4_000L)

        // Removing active branch conv-2 clears activeConversationId & hint, falls back latestConversationId to conv-1
        store.removeConversations(listOf("conv-2"))

        val zombieAfterRemove = store.progressFor(zombieStory.id)
        assertNull(zombieAfterRemove.activeConversationId)
        assertEquals("conv-1", zombieAfterRemove.latestConversationId)
        assertEquals(listOf("conv-1"), zombieAfterRemove.conversationIds)
        assertTrue(zombieAfterRemove.visitsFor("conv-2").isEmpty())
        assertEquals(setOf("ending_a"), zombieAfterRemove.unlockedEndingIds)
        assertNull(store.pendingBranchHintFor("conv-2"))
        assertNull(store.read().storyIdByConversation["conv-2"])
        assertEquals(apocalypseStory.id, store.read().storyIdByConversation["conv-3"])

        // Pruning orphans when only conv-3 is live cleans up conv-1 while keeping conv-3 intact
        store.pruneOrphans(liveConversationIds = setOf("conv-3"))

        val zombieAfterPrune = store.progressFor(zombieStory.id)
        assertNull(zombieAfterPrune.activeConversationId)
        assertNull(zombieAfterPrune.latestConversationId)
        assertTrue(zombieAfterPrune.conversationIds.isEmpty())
        assertTrue(zombieAfterPrune.visitsByConversation.isEmpty())
        assertEquals(setOf("ending_a"), zombieAfterPrune.unlockedEndingIds)
        assertNull(store.read().storyIdByConversation["conv-1"])
        assertNull(store.endingIdForConversation("conv-1"))

        val apocalypseAfterPrune = store.progressFor(apocalypseStory.id)
        assertEquals("conv-3", apocalypseAfterPrune.activeConversationId)
        assertEquals("conv-3", apocalypseAfterPrune.latestConversationId)
        assertEquals(listOf("conv-3"), apocalypseAfterPrune.conversationIds)
        assertEquals(1, apocalypseAfterPrune.visitsFor("conv-3").size)
        assertEquals(apocalypseStory.id, store.storyForConversation("conv-3").id)
    }
}
