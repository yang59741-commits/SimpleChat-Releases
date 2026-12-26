package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerAutoSuggestTest {
    private val builtIn = AlieStickers.builtIn
    private val customCoffee = AlieSticker(
        id = "custom_coffee01",
        label = "喝咖啡",
        englishLabel = "Coffee break",
        customFile = "custom_coffee01.png",
        sceneHint = "提神 下午茶 拿铁 espresso",
    )
    private val customCat = AlieSticker(
        id = "custom_cat02",
        label = "摸鱼猫",
        englishLabel = "Slacking cat",
        customFile = "custom_cat02.png",
        sceneHint = "下午茶 摸鱼 发呆",
    )
    private val catalog = builtIn + listOf(customCoffee, customCat)

    @Test
    fun timingAndLimitConstantsMatchRequirements() {
        assertEquals(15, StickerAutoSuggest.MAX_TRIGGER_CHARS)
        assertEquals(5_000L, StickerAutoSuggest.SUGGESTION_VISIBLE_MS)
        assertEquals(10_000L, StickerAutoSuggest.CAPSULES_COLLAPSED_MS)
        assertTrue(StickerAutoSuggest.CAPSULES_COLLAPSED_MS > StickerAutoSuggest.SUGGESTION_VISIBLE_MS)
    }

    @Test
    fun matchesAllBuiltInMoodsInChineseAndEnglish() {
        val cases = listOf(
            "alie_hug" to listOf("抱抱", "想要抱抱", "hug me"),
            "alie_happy" to listOf("开心", "今天好开心呀", "so happy"),
            "alie_pat" to listOf("摸摸头", "摸摸", "head pat"),
            "alie_cheer" to listOf("加油", "冲鸭", "you got this"),
            "alie_confused" to listOf("疑惑", "为什么呀", "puzzled"),
            "alie_smug" to listOf("得意", "拿捏了", "smug"),
            "alie_shy" to listOf("害羞", "好脸红", "blushing"),
            "alie_sweat" to listOf("流汗", "无语了", "awkward"),
            "alie_sad" to listOf("委屈", "好难过想哭", "so sad"),
            "alie_shock" to listOf("震惊", "天哪哇塞", "shocked"),
            "alie_angry" to listOf("超凶", "我生气了", "so angry"),
            "alie_love" to listOf("喜欢", "好喜欢你", "i love it"),
            "alie_sleepy" to listOf("晚安", "好困想睡", "good night"),
            "alie_thinking" to listOf("思考", "让我想一下", "hmm thinking"),
            "alie_ok" to listOf("收到", "好的没问题", "got it"),
            "alie_eat" to listOf("干饭", "好饿去吃饭", "so hungry"),
            "alie_mischief" to listOf("使坏", "又在打算搞怪啦", "prank"),
            "alie_silly" to listOf("笨笨", "小笨蛋呀", "so silly"),
            "alie_proud" to listOf("神气", "看我耍帅", "sunglasses"),
            "alie_bashful" to listOf("难为情", "害羞对手指", "bashful"),
            "alie_bonk" to listOf("敲头", "给你个脑瓜崩", "bonk"),
            "alie_defeat" to listOf("惨败", "这下输惨了", "i lost"),
            "alie_xmas_hug" to listOf("圣诞抱抱", "圣诞快乐呀", "xmas hug"),
            "alie_xmas_heart" to listOf("圣诞比心", "圣诞快乐呀", "xmas heart"),
            "alie_delighted" to listOf("美滋滋", "心里乐滋滋", "delighted"),
        )

        for ((expectedId, queries) in cases) {
            for (query in queries) {
                val results = StickerAutoSuggest.suggest(query, builtIn)
                assertTrue(
                    "Expected '$query' to suggest $expectedId, got ${results.map { it.id }}",
                    results.any { it.id == expectedId },
                )
            }
        }

        // Exact labels must rank first.
        for (sticker in builtIn) {
            assertEquals(
                "Exact Chinese label should rank first for ${sticker.id}",
                sticker.id,
                StickerAutoSuggest.suggest(sticker.label, builtIn).firstOrNull()?.id,
            )
            assertEquals(
                "Exact English label should rank first for ${sticker.id}",
                sticker.id,
                StickerAutoSuggest.suggest(sticker.englishLabel, builtIn).firstOrNull()?.id,
            )
        }
    }

    @Test
    fun matchesEmojisAndEnglishPrefixesWithoutFalsePositives() {
        assertEquals("alie_happy", StickerAutoSuggest.suggest("😂", builtIn).firstOrNull()?.id)
        assertEquals("alie_sleepy", StickerAutoSuggest.suggest("😴", builtIn).firstOrNull()?.id)
        assertEquals("alie_happy", StickerAutoSuggest.suggest("hap", builtIn).firstOrNull()?.id)
        assertEquals("alie_sleepy", StickerAutoSuggest.suggest("so sleep", builtIn).firstOrNull()?.id)

        // Common neutral phrases should not misfire on partial substrings.
        for (neutral in listOf(
            "明天天气怎么样",
            "这个问题好困难",
            "麻烦帮我查一下",
            "good book",
            "weather report",
            "a",
            "h",
            "   ",
        )) {
            assertTrue(
                "Expected no suggestions for neutral query '$neutral', got ${StickerAutoSuggest.suggest(neutral, builtIn).map { it.id }}",
                StickerAutoSuggest.suggest(neutral, builtIn).isEmpty(),
            )
        }

        // Negated positive should suggest sad, not happy.
        val negated = StickerAutoSuggest.suggest("我今天不开心", builtIn)
        assertEquals("alie_sad", negated.firstOrNull()?.id)
        assertFalse(negated.any { it.id == "alie_happy" })

        // "抱歉" should suggest awkward/sweat, not hug.
        val apology = StickerAutoSuggest.suggest("抱歉", builtIn)
        assertEquals("alie_sweat", apology.firstOrNull()?.id)
        assertFalse(apology.any { it.id == "alie_hug" })
    }

    @Test
    fun matchesCustomStickersByLabelEnglishLabelSceneHintAndRecentTieBreaker() {
        // Exact custom label outranks built-in synonym ("咖啡" in alie_eat).
        val exactCustom = StickerAutoSuggest.suggest("喝咖啡", catalog)
        assertEquals(customCoffee.id, exactCustom.firstOrNull()?.id)
        assertTrue(exactCustom.any { it.id == "alie_eat" })

        // Custom English label and sceneHint tokens match cleanly.
        assertEquals(customCoffee.id, StickerAutoSuggest.suggest("coffee break", catalog).firstOrNull()?.id)
        assertEquals(customCoffee.id, StickerAutoSuggest.suggest("来杯拿铁", catalog).firstOrNull()?.id)
        assertEquals(customCoffee.id, StickerAutoSuggest.suggest("espresso", catalog).firstOrNull()?.id)
        assertEquals(customCat.id, StickerAutoSuggest.suggest("今天摸鱼", catalog).firstOrNull()?.id)

        // Equal-score matches tie-break by recentStickerIds.
        val teaRecentCat = StickerAutoSuggest.suggest(
            query = "下午茶",
            stickers = catalog,
            recentIds = listOf(customCat.id, customCoffee.id),
        )
        assertEquals(listOf(customCat.id, customCoffee.id), teaRecentCat.take(2).map { it.id })

        val teaRecentCoffee = StickerAutoSuggest.suggest(
            query = "下午茶",
            stickers = catalog,
            recentIds = listOf(customCoffee.id, customCat.id),
        )
        assertEquals(listOf(customCoffee.id, customCat.id), teaRecentCoffee.take(2).map { it.id })

        // Built-in synonym tie ("贴贴" belongs to both hug and love) also respects recentStickerIds.
        val cuddleLoveFirst = StickerAutoSuggest.suggest("贴贴", builtIn, recentIds = listOf("alie_love"))
        assertEquals("alie_love", cuddleLoveFirst.firstOrNull()?.id)
        val cuddleHugFirst = StickerAutoSuggest.suggest("贴贴", builtIn, recentIds = listOf("alie_hug"))
        assertEquals("alie_hug", cuddleHugFirst.firstOrNull()?.id)

        // Results never exceed MAX_RESULTS and ignore duplicate IDs.
        val duplicated = catalog + catalog
        assertTrue(StickerAutoSuggest.suggest("下午茶", duplicated, maxResults = 2).size <= 2)
        assertEquals(
            StickerAutoSuggest.suggest("下午茶", duplicated).map { it.id }.distinct(),
            StickerAutoSuggest.suggest("下午茶", duplicated).map { it.id },
        )
    }

    @Test
    fun enforcesExactFifteenCharBoundaryLatchAndReset() {
        val exact15 = "今天真是太开心啦哈哈哈哇塞呀！"
        assertEquals(15, StickerAutoSuggest.countChars(exact15))
        val over16 = exact15 + "啊"
        assertEquals(16, StickerAutoSuggest.countChars(over16))

        // 15 chars triggers suggestions and collapses capsules.
        var state = StickerSuggestState().onTextEdited(
            text = exact15,
            canSuggest = true,
            allStickers = catalog,
        )
        assertTrue(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)
        assertFalse(state.exceededCharLimit)

        // Crossing to 16 chars immediately retracts suggestions and latches exceededCharLimit.
        state = state.onTextEdited(
            text = over16,
            canSuggest = true,
            allStickers = catalog,
        )
        assertFalse(state.showSuggestions)
        assertTrue(state.exceededCharLimit)
        assertTrue(state.capsulesCollapsed)

        // Backspacing from 16 -> 14 chars (or even down to "抱抱") must NOT re-trigger for this draft.
        state = state.onTextEdited(
            text = exact15.dropLast(1),
            canSuggest = true,
            allStickers = catalog,
        )
        assertFalse(state.showSuggestions)
        assertTrue(state.exceededCharLimit)

        state = state.onTextEdited(
            text = "抱抱",
            canSuggest = true,
            allStickers = catalog,
        )
        assertFalse(state.showSuggestions)
        assertTrue(state.exceededCharLimit)

        // Clearing the draft to blank resets exceededCharLimit so the next draft can trigger again.
        state = state.onTextEdited(
            text = "",
            canSuggest = true,
            allStickers = catalog,
        )
        assertFalse(state.exceededCharLimit)
        assertFalse(state.showSuggestions)

        state = state.onTextEdited(
            text = "抱抱",
            canSuggest = true,
            allStickers = catalog,
        )
        assertTrue(state.showSuggestions)
        assertEquals("alie_hug", state.suggestions.first().id)

        // Sending a long draft also resets exceededCharLimit for the next message.
        var longState = StickerSuggestState().onTextEdited(over16, canSuggest = true, allStickers = catalog)
        assertTrue(longState.exceededCharLimit)
        longState = longState.onMessageSent()
        assertFalse(longState.exceededCharLimit)
        longState = longState.onTextEdited("晚安", canSuggest = true, allStickers = catalog)
        assertTrue(longState.showSuggestions)
        assertEquals("alie_sleepy", longState.suggestions.first().id)
    }

    @Test
    fun restoredSharedAndDictatedDraftsLatchWithoutTriggeringNewSuggestions() {
        val short = "开心" + "😊".repeat(13)
        val long = short + "😊"
        val initial = StickerSuggestState()
        val active = initial.onTextEdited("开心", true, builtIn)
        assertFalse(initial.syncDraft(short).showSuggestions)
        assertFalse(initial.syncDraft(short).exceededCharLimit)
        assertEquals(active, active.syncDraft("开心"))
        assertFalse(active.syncDraft("晚安").showSuggestions)
        for (state in listOf(initial, active)) {
            val restored = state.syncDraft(long)
            assertTrue(restored.exceededCharLimit)
            assertFalse(restored.showSuggestions)
            assertFalse(restored.onTextEdited(short, true, builtIn).showSuggestions)
            assertEquals(state.capsuleCollapseGeneration, restored.capsuleCollapseGeneration)
        }
    }

    @Test
    fun blockedSendPreservesLengthLatchUntilTheSubmittedDraftIsActuallyCleared() {
        val long = "开心" + "字".repeat(14)
        val locked = StickerSuggestState().onTextEdited(long, true, builtIn)
        val attempted = locked.hideSuggestions()
        val retained = attempted.syncDraft(long).onTextEdited("开心", true, builtIn)
        assertFalse(retained.showSuggestions)
        assertTrue(retained.exceededCharLimit)
        val cleared = retained.syncDraft("")
        assertTrue(cleared.onTextEdited("开心", true, builtIn).showSuggestions)
    }

    @Test
    fun staleSuggestionCannotAttachAfterClearReplacementTimeoutOrRetrigger() {
        val active = StickerSuggestState().onTextEdited("开心", true, builtIn)
        val generation = active.suggestionGeneration
        val sticker = active.suggestions.first()
        assertTrue(active.canPick(sticker, "开心", generation))
        assertFalse(active.canPick(sticker, "", generation))
        assertFalse(active.canPick(sticker, "晚安", generation))
        assertFalse(active.canPick(customCat, "开心", generation))
        assertFalse(active.onSuggestionTimeout(generation).canPick(sticker, "开心", generation))
        val refreshed = active.onTextEdited("开心", true, builtIn)
        assertFalse(refreshed.canPick(sticker, "开心", generation))
        assertTrue(refreshed.canPick(sticker, "开心", refreshed.suggestionGeneration))
    }

    @Test
    fun countsEmojiSurrogatePairsByCodePoints() {
        val emoji15 = "开心" + "😊".repeat(13)
        assertEquals(28, emoji15.length)
        assertEquals(15, StickerAutoSuggest.countChars(emoji15))

        val emoji16 = "开心" + "😊".repeat(14)
        assertEquals(30, emoji16.length)
        assertEquals(16, StickerAutoSuggest.countChars(emoji16))

        var state = StickerSuggestState().onTextEdited(emoji15, canSuggest = true, allStickers = builtIn)
        assertTrue(state.showSuggestions)
        assertFalse(state.exceededCharLimit)

        state = state.onTextEdited(emoji16, canSuggest = true, allStickers = builtIn)
        assertFalse(state.showSuggestions)
        assertTrue(state.exceededCharLimit)
    }

    @Test
    fun stateMachineHandlesTimersGenerationsPickPanelSendAndConversationReset() {
        // 1. Trigger suggestion -> shows strip and collapses 3 capsules.
        var state = StickerSuggestState().onTextEdited("抱抱", canSuggest = true, allStickers = builtIn)
        assertTrue(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)
        assertEquals(1, state.suggestionGeneration)
        assertEquals(1, state.capsuleCollapseGeneration)

        // 2. Stale generation timeout is ignored.
        val ignoredStale = state.onSuggestionTimeout(generation = 0)
        assertEquals(state, ignoredStale)
        assertEquals(state, state.onCapsuleRestoreTimeout(generation = 0))

        // 3. Typing again refreshes both timers (generation 2).
        state = state.onTextEdited("抱抱你", canSuggest = true, allStickers = builtIn)
        assertTrue(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)
        assertEquals(2, state.suggestionGeneration)
        assertEquals(2, state.capsuleCollapseGeneration)

        // Generation 1 timeouts must be ignored after generation 2 took over.
        assertEquals(state, state.onSuggestionTimeout(generation = 1))
        assertEquals(state, state.onCapsuleRestoreTimeout(generation = 1))

        // 4. At t = 5s: suggestion retracts, while capsules stay collapsed.
        state = state.onSuggestionTimeout(generation = 2)
        assertFalse(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)

        // 5. At t = 10s: capsules restore.
        state = state.onCapsuleRestoreTimeout(generation = 2)
        assertFalse(state.showSuggestions)
        assertFalse(state.capsulesCollapsed)

        // 6. Picking a sticker hides suggestions immediately while keeping 10s capsule countdown running.
        state = state.onTextEdited("晚安", canSuggest = true, allStickers = builtIn)
        val genAfterNight = state.capsuleCollapseGeneration
        assertTrue(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)

        state = state.onStickerPicked()
        assertFalse(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)
        assertEquals(genAfterNight, state.capsuleCollapseGeneration)

        state = state.onCapsuleRestoreTimeout(genAfterNight)
        assertFalse(state.capsulesCollapsed)

        // 7. Opening a panel hides suggestions immediately without breaking capsule countdown.
        state = state.onTextEdited("开心", canSuggest = true, allStickers = builtIn)
        assertTrue(state.showSuggestions)
        state = state.onPanelOpened()
        assertFalse(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)

        // 8. canSuggest = false never triggers suggestions or collapses capsules.
        val blocked = StickerSuggestState().onTextEdited("抱抱", canSuggest = false, allStickers = builtIn)
        assertFalse(blocked.showSuggestions)
        assertFalse(blocked.capsulesCollapsed)

        // 9. Conversation change resets ALL state completely.
        val dirty = StickerSuggestState()
            .onTextEdited("抱抱", canSuggest = true, allStickers = builtIn)
            .onTextEdited("今天真是太开心啦哈哈哈哇塞呀！啊", canSuggest = true, allStickers = builtIn)
        assertTrue(dirty.capsulesCollapsed)
        assertTrue(dirty.exceededCharLimit)

        val reset = dirty.onConversationChanged()
        assertEquals(StickerSuggestState(), reset)
        assertFalse(reset.showSuggestions)
        assertFalse(reset.capsulesCollapsed)
        assertFalse(reset.exceededCharLimit)
        assertEquals(0, reset.suggestionGeneration)
        assertEquals(0, reset.capsuleCollapseGeneration)
    }

    @Test
    fun prebuiltIndexOverloadRecallsCustomStickersByGroupNameAndRecentRank() {
        val tea = AlieSticker(
            id = "custom_group_tea",
            label = "喝茶",
            englishLabel = "Tea",
            customFile = "custom_group_tea.png",
            group = "摸鱼",
        )
        val nap = AlieSticker(
            id = "custom_group_nap",
            label = "打盹",
            englishLabel = "Nap",
            customFile = "custom_group_nap.png",
            group = "摸鱼",
        )
        val index = StickerCatalogIndex.build(builtIn + listOf(tea, nap))
        val recentRank = StickerCatalogIndex.buildRecentRank(listOf(nap.id, tea.id))

        val state = StickerSuggestState().onTextEdited(
            text = "摸鱼",
            canSuggest = true,
            index = index,
            recentRank = recentRank,
        )
        assertTrue(state.showSuggestions)
        assertTrue(state.capsulesCollapsed)
        assertEquals(listOf(nap.id, tea.id), state.suggestions.take(2).map { it.id })
    }
}
