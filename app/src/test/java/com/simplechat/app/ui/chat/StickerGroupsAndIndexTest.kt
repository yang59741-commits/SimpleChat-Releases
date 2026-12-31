package com.simplechat.app.ui.chat

import com.simplechat.app.stickers.buildRecentRank
import java.io.File
import java.util.Base64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StickerGroupsAndIndexTest {
    @get:Rule val temp = TemporaryFolder()

    private val previousCustom = AlieStickers.customFlow.value
    private val onePxPng = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
    )

    @After
    fun restoreRegistry() {
        AlieStickers.setCustomStickers(previousCustom)
    }

    // ── 1. StickerTab 模型、顺序、编码与回退 ──────────────────────────────

    @Test
    fun buildStickerTabsOrdersBuiltInsThenCustomGroupsInOrderAndDeduplicates() {
        assertEquals(
            listOf(StickerTab.Recent, StickerTab.Daily, StickerTab.Custom),
            buildStickerTabs(emptyList()),
        )

        val tabs = buildStickerTabs(listOf("猫猫", "  摸鱼  ", "", "   ", "猫猫", "工作", "a\nb"))
        assertEquals(
            listOf(
                StickerTab.Recent,
                StickerTab.Daily,
                StickerTab.Custom,
                StickerTab.CustomGroup("猫猫"),
                StickerTab.CustomGroup("摸鱼"),
                StickerTab.CustomGroup("工作"),
            ),
            tabs,
        )

        // 圆圈加号在最后，不再占用标签的首个滚动位置。
        assertEquals(0, stickerTabListIndex(StickerTab.Recent, tabs))
        assertEquals(1, stickerTabListIndex(StickerTab.Daily, tabs))
        assertEquals(2, stickerTabListIndex(StickerTab.Custom, tabs))
        assertEquals(3, stickerTabListIndex(StickerTab.CustomGroup("猫猫"), tabs))
        assertEquals(5, stickerTabListIndex(StickerTab.CustomGroup("工作"), tabs))
    }

    @Test
    fun fourCharacterPreviewPreservesCompleteCharactersAndDistinctGroupNames() {
        assertEquals("节日", stickerGroupTabText("节日"))
        assertEquals("开心🥳呀", stickerGroupTabText("开心🥳呀"))
        assertEquals("开心🥳呀", stickerGroupTabText("开心🥳呀又放假"))
        assertEquals("Café", stickerGroupTabText("Café time"))
        assertEquals("Cafe\u0301", stickerGroupTabText("Cafe\u0301 time"))
        val names = listOf("今天也要开心", "今天也要努力")
        val tabs = buildStickerTabs(names).filterIsInstance<StickerTab.CustomGroup>()
        assertEquals(listOf("今天也要", "今天也要"), tabs.map { stickerGroupTabText(it.name) })
        assertEquals(names, tabs.map { (decodeStickerTab(encodeStickerTab(it)) as StickerTab.CustomGroup).name })
    }

    @Test
    fun resolveStickerTabFallsBackGracefullyWhenSelectedGroupDisappears() {
        val tabs = buildStickerTabs(listOf("猫猫", "摸鱼"))
        assertEquals(StickerTab.CustomGroup("猫猫"), resolveStickerTab(StickerTab.CustomGroup("猫猫"), tabs))
        assertEquals(StickerTab.Custom, resolveStickerTab(StickerTab.CustomGroup("已删除分组"), tabs))
        assertEquals(StickerTab.Daily, resolveStickerTab(StickerTab.CustomGroup("已删除分组"), listOf(StickerTab.Recent, StickerTab.Daily)))
    }

    @Test
    fun encodeAndDecodeStickerTabRoundTripsIncludingReservedGroupNames() {
        val cases = listOf(
            StickerTab.Recent,
            StickerTab.Daily,
            StickerTab.Custom,
            StickerTab.CustomGroup("猫猫"),
            StickerTab.CustomGroup("recent"),
            StickerTab.CustomGroup("daily"),
            StickerTab.CustomGroup("group:nested"),
        )
        for (tab in cases) {
            assertEquals(tab, decodeStickerTab(encodeStickerTab(tab)))
        }
        assertEquals(StickerTab.Custom, decodeStickerTab("custom_all"))
        assertEquals(StickerTab.Custom, decodeStickerTab("ungrouped"))
        assertEquals(StickerTab.CustomGroup("ungrouped"), decodeStickerTab("group:ungrouped"))
        assertEquals(StickerTab.Custom, decodeStickerTab("group:   "))
        assertEquals(StickerTab.Daily, decodeStickerTab("unknown_token"))
    }

    // ── 2. AlieSticker.group 透传、实时同步与防提示词泄露 ─────────────────

    @Test
    fun customStickerGroupFlowsIntoAlieStickerAndCatalogIndexWithoutLeakingToSystemInstruction() {
        val store = CustomStickerStore(temp.root)
        val first = store.saveProcessedPng("打盹", onePxPng, addOutline = false)
        val second = store.saveProcessedPng("喝茶", onePxPng, addOutline = false)

        // 初始未分组
        assertEquals("", first.toAlieSticker().group)
        assertEquals(listOf(first.id, second.id), AlieStickers.catalogIndex.stickersForGroup("").map { it.id })

        // createGroup 带 stickerId 立即重建索引
        val secretGroup = "私密猫窝分组"
        store.createGroup(secretGroup, first.id)
        assertEquals(secretGroup, AlieStickers.byId.getValue(first.id).group)
        assertEquals(listOf(first.id), AlieStickers.catalogIndex.stickersForGroup(secretGroup).map { it.id })
        assertEquals(listOf(second.id), AlieStickers.catalogIndex.stickersForGroup("").map { it.id })

        // moveToGroup 立即重建索引
        val beforeEmptyGroup = AlieStickers.catalogIndex
        store.createGroup("摸鱼特供")
        assertSame(beforeEmptyGroup, AlieStickers.catalogIndex)
        store.moveToGroup(first.id, "摸鱼特供")
        assertEquals("摸鱼特供", AlieStickers.byId.getValue(first.id).group)
        assertTrue(AlieStickers.catalogIndex.stickersForGroup(secretGroup).isEmpty())
        assertEquals(listOf(first.id), AlieStickers.catalogIndex.stickersForGroup("摸鱼特供").map { it.id })

        // 分组名绝不泄露进系统提示词目录
        for (enabled in listOf(true, false)) {
            for (privacy in listOf(true, false)) {
                val prompt = AlieStickers.systemInstruction(enabled = enabled, privacyEnabled = privacy)
                assertFalse("Group name leaked into systemInstruction: $prompt", prompt.contains(secretGroup))
                assertFalse("Group name leaked into systemInstruction: $prompt", prompt.contains("摸鱼特供"))
            }
        }
        assertTrue(AlieStickers.systemInstruction(enabled = true).contains("${first.id}=打盹"))

        // delete 立即同步索引
        store.delete(first.id)
        assertTrue(AlieStickers.catalogIndex.stickersForGroup("摸鱼特供").isEmpty())
        assertEquals(listOf(second.id), AlieStickers.catalogIndex.customAll.map { it.id })

        // restore 与重新打开 store（ensureLoaded）同步索引
        val restoreDir = temp.newFolder("restored")
        val restoredStore = CustomStickerStore(restoreDir)
        restoredStore.dir.mkdirs()
        File(restoredStore.dir, "custom_cat1.png").writeBytes(onePxPng)
        val restoredRecord = CustomStickerRecord(
            id = "custom_cat1",
            label = "伸懒腰",
            file = "custom_cat1.png",
            sceneHint = "午休",
            group = "猫猫",
        )
        assertEquals(1, restoredStore.restore(BackupCustomStickers(listOf(restoredRecord), listOf("猫猫"))))
        assertEquals("猫猫", AlieStickers.byId.getValue("custom_cat1").group)
        assertEquals(listOf("custom_cat1"), AlieStickers.catalogIndex.stickersForGroup("猫猫").map { it.id })

        AlieStickers.setCustomStickers(emptyList())
        assertTrue(AlieStickers.catalogIndex.customAll.isEmpty())
        val reopened = CustomStickerStore(restoreDir)
        reopened.read() // 触发 ensureLoaded
        assertEquals(listOf("custom_cat1"), AlieStickers.catalogIndex.stickersForGroup("猫猫").map { it.id })
    }

    // ── 3. StickerCatalogIndex 分组分区 O(1) 查表 ────────────────────────

    @Test
    fun stickersForGroupReturnsExactPartitionedLists() {
        val c1 = AlieSticker("custom_1", "发呆", "Blank", customFile = "c1.png", group = "摸鱼")
        val c2 = AlieSticker("custom_2", "喝咖啡", "Coffee", customFile = "c2.png", group = "摸鱼")
        val c3 = AlieSticker("custom_3", "蜷缩", "Curl", customFile = "c3.png", group = "猫猫")
        val c4 = AlieSticker("custom_4", "随手画", "Doodle", customFile = "c4.png", group = "")

        val index = StickerCatalogIndex.build(AlieStickers.builtIn + listOf(c1, c2, c3, c4))

        assertEquals(AlieStickers.builtIn, index.builtIn)
        assertEquals(listOf(c1, c2, c3, c4), index.customAll)
        assertEquals(listOf(c1, c2), index.stickersForGroup("摸鱼"))
        assertEquals(listOf(c1, c2), index.stickersForGroup("  摸鱼  "))
        assertEquals(listOf(c3), index.stickersForGroup("猫猫"))
        assertEquals(listOf(c4), index.stickersForGroup(""))
        assertTrue(index.stickersForGroup("不存在的分组").isEmpty())
    }

    // ── 4. 全部内置贴纸中英文标签与同义词召回 ───────────────────────

    @Test
    fun suggestMatchesAllBuiltInStickersViaChineseAndEnglishLabelsAndSynonyms() {
        val index = StickerCatalogIndex.build(AlieStickers.builtIn)

        val cases = listOf(
            "alie_hug" to listOf("抱抱", "Hug", "求抱抱", "辛苦啦", "cuddle"),
            "alie_happy" to listOf("开心", "Happy", "哈哈哈", "好耶", "yay"),
            "alie_pat" to listOf("摸摸头", "Head pat", "顺毛", "乖乖", "pat pat"),
            "alie_cheer" to listOf("加油", "Cheering", "冲鸭", "太棒了", "awesome"),
            "alie_confused" to listOf("疑惑", "Puzzled", "怎么回事", "懵了", "huh"),
            "alie_smug" to listOf("得意", "Smug", "拿捏", "小意思", "nailed it"),
            "alie_shy" to listOf("害羞", "Shy", "不好意思", "脸红", "blush"),
            "alie_sweat" to listOf("流汗", "Awkward", "社死", "无语", "oops"),
            "alie_sad" to listOf("委屈", "Hurt", "呜呜呜", "破防", "crying"),
            "alie_shock" to listOf("震惊", "Shocked", "离大谱", "天呐", "OMG"),
            "alie_angry" to listOf("超凶", "Fierce", "气死了", "好烦", "furious"),
            "alie_love" to listOf("喜欢", "Love", "比心", "好可爱", "adorable"),
            "alie_sleepy" to listOf("晚安", "Good night", "好困", "打哈欠", "sleepy"),
            "alie_thinking" to listOf("思考", "Thinking", "让我想想", "记下来", "ponder"),
            "alie_ok" to listOf("收到", "Got it", "没问题", "点赞", "roger"),
            "alie_eat" to listOf("干饭", "Mealtime", "好饿", "恰饭", "hungry"),
            "alie_mischief" to listOf("使坏", "Mischief", "坏笑", "搞怪", "mischievous"),
            "alie_silly" to listOf("笨笨", "Silly", "笨蛋", "小笨蛋", "silly goose"),
            "alie_proud" to listOf("神气", "Cool shades", "墨镜", "耍帅", "looking cool"),
            "alie_bashful" to listOf("难为情", "Bashful", "扭捏", "不好意思", "shyly"),
            "alie_bonk" to listOf("敲头", "Bonk", "敲脑袋", "敲一下", "boop"),
            "alie_defeat" to listOf("惨败", "Defeated", "输惨", "输了", "i lost"),
            "alie_xmas_hug" to listOf("圣诞抱抱", "Christmas hug", "圣诞节", "圣诞快乐", "christmas"),
            "alie_xmas_heart" to listOf("圣诞比心", "Christmas heart", "圣诞爱心", "圣诞快乐", "christmas"),
            "alie_delighted" to listOf("美滋滋", "Delighted", "乐滋滋", "心里美", "bliss"),
            "alie_salute" to listOf("遵命", "交给我吧", "🫡"),
            "alie_flower" to listOf("送你一朵花", "献花", "💐"),
            "alie_yawn" to listOf("打哈欠", "yawning", "🥱"),
            "alie_peek" to listOf("偷偷看一眼", "peek", "👀"),
            "alie_tears" to listOf("委屈巴巴", "泪汪汪", "🥹"),
            "alie_cake" to listOf("好险", "差点掉了", "🍰"),
            "alie_boba" to listOf("想喝奶茶", "milk tea", "🧋"),
            "alie_facepalm" to listOf("绷不住了", "捂脸", "😂"),
            "alie_eyeroll" to listOf("翻白眼", "我真服了", "🙄"),
            "alie_sigh" to listOf("唉", "叹口气", "😮‍💨"),
            "alie_nope" to listOf("打咩", "才不要", "🙅"),
            "alie_please" to listOf("拜托啦", "求求你", "🙏"),
            "alie_kiss" to listOf("亲一口", "mua", "😘"),
            "alie_clap" to listOf("鼓掌", "bravo", "👏"),
            "alie_party" to listOf("恭喜你", "撒花", "🎉"),
            "alie_melon" to listOf("吃瓜", "前排围观", "🍉"),
            "alie_waiting" to listOf("敲碗", "催更啦", "🥣"),
            "alie_morning" to listOf("早上好", "咖啡", "☕"),
            "alie_typing" to listOf("疯狂打字", "敲键盘", "💻"),
        )

        assertEquals(AlieStickers.builtIn.map { it.id }, cases.map { it.first })
        for ((expectedId, queries) in cases) {
            for (q in queries) {
                val hits = index.suggest(q).map { it.id }
                assertTrue("Query '$q' should suggest '$expectedId', got $hits", expectedId in hits)
            }
        }

        // 精确标签应排在第一位
        for (sticker in AlieStickers.builtIn) {
            assertEquals("Exact ZH label failed for ${sticker.id}", sticker.id, index.suggest(sticker.label).first().id)
            assertEquals("Exact EN label failed for ${sticker.id}", sticker.id, index.suggest(sticker.englishLabel).first().id)
        }
    }

    @Test
    fun customNamesAndGroupsBorrowActionsAndMatchMiddleWordsLocally() {
        val tea = AlieSticker("custom_tea", "小熊捧奶茶", "Boba", customFile = "a.png")
        val wave = AlieSticker("custom_wave", "小狼探班", "Welcome", customFile = "b.png", group = "挥手问好")
        val rest = AlieSticker("custom_rest", "小狼摸鱼中", "Book", customFile = "c.png")
        val upset = AlieSticker("custom_upset", "不开心", "Upset", customFile = "d.png")
        val index = StickerCatalogIndex.build(AlieStickers.builtIn + listOf(tea, wave, rest, upset))
        assertEquals(tea, index.suggest("🧋", buildRecentRank(listOf(tea.id))).first())
        assertTrue(tea in index.suggest("下午茶"))
        assertEquals("alie_yawn", index.suggest("打哈欠").first().id)
        assertEquals("alie_morning", index.suggest("咖啡").first().id)
        assertTrue(wave in index.suggest("你好呀"))
        assertEquals(wave, index.suggest("👋").single())
        assertEquals(rest, index.suggest("摸鱼").single())
        assertTrue(index.suggest("摸").isEmpty())
        assertFalse(rest in index.suggest("ok"))
        assertFalse(upset in index.suggest("开心"))
        assertTrue(upset in index.suggest("伤心"))
        for (text in listOf("pancake", "counterparty", "prototyping", "https://ok.com", "/抱抱", "晚安\n早安")) {
            assertTrue(text, index.suggest(text).isEmpty())
        }
    }

    @Test
    fun suggestRespectsAsciiWordBoundariesWhileSupportingMixedZhEn() {
        val index = StickerCatalogIndex.build(AlieStickers.builtIn)

        // 防止 ASCII 短词在普通英文单词内部误触发
        assertTrue("book should not trigger ok", index.suggest("book").none { it.id == "alie_ok" })
        assertTrue("weather should not trigger eat", index.suggest("weather").none { it.id == "alie_eat" })
        assertTrue("salad should not trigger sad", index.suggest("salad").none { it.id == "alie_sad" })
        assertTrue("pattern should not trigger pat", index.suggest("pattern").none { it.id == "alie_pat" })
        assertTrue("huge should not trigger hug", index.suggest("huge").none { it.id == "alie_hug" })

        // 中英混输边界放行
        assertTrue("alie_ok" in index.suggest("好ok").map { it.id })
        assertTrue("alie_happy" in index.suggest("太happy了").map { it.id })

        // 中文复合词防误触发：「好困难」「太困扰」「好困惑」不应误召回 alie_sleepy，「好困呀」仍正常召回
        assertTrue(index.suggest("这个问题好困难").isEmpty())
        assertTrue(index.suggest("最近好困扰").isEmpty())
        val puzzled = index.suggest("让人太困惑").map { it.id }
        assertTrue("alie_confused" in puzzled)
        assertFalse("alie_sleepy" in puzzled)
        assertTrue("alie_sleepy" in index.suggest("好困呀").map { it.id })
    }

    @Test
    fun shortEnglishPrefixesDoNotHideTheComposerControls() {
        val index = StickerCatalogIndex.build(AlieStickers.builtIn)
        for (text in listOf("go", "he", "th", "so ha", "HE")) {
            assertTrue(text, index.suggest(text).isEmpty())
        }
        assertEquals("alie_ok", index.suggest("ok").first().id)
        assertEquals("alie_happy", index.suggest("hi").first().id)
        assertEquals("alie_happy", index.suggest("hap").first().id)
        assertEquals("alie_pat", index.suggest("摸摸").first().id)
    }

    @Test
    fun negationOnlyAffectsTheNearbyEmotion() {
        val index = StickerCatalogIndex.build(AlieStickers.builtIn)
        for (text in listOf("我不太开心", "不快乐", "高兴不起来", "不高兴", "不怎么开心", "not happy", "not very happy")) {
            assertTrue(text, index.suggest(text).none { it.id == "alie_happy" })
        }
        for (text in listOf("我不喜欢", "不喜欢你", "不太喜欢", "I don't love it")) {
            assertTrue(text, index.suggest(text).none { it.id == "alie_love" })
        }
        assertEquals("alie_sad", index.suggest("我不太开心").first().id)
        assertTrue(index.suggest("不喜欢茶，喜欢咖啡").any { it.id == "alie_love" })
        assertTrue(index.suggest("我不困，今天很开心").any { it.id == "alie_happy" })
    }

    // ── 5. 自制贴纸按 label / sceneHint / 自定义 group 名召回与排序 ──────

    @Test
    fun suggestRecallsCustomStickersByLabelSceneHintAndGroupName() {
        val catSleep = AlieSticker(
            id = "custom_cat_nap",
            label = "呼呼大睡",
            englishLabel = "呼呼大睡",
            customFile = "cat_nap.png",
            sceneHint = "午休 摆烂",
            group = "猫猫",
        )
        val slacking = AlieSticker(
            id = "custom_tea",
            label = "续命美式",
            englishLabel = "续命美式",
            customFile = "tea.png",
            sceneHint = "下午茶 提神",
            group = "摸鱼",
        )
        val workMode = AlieSticker(
            id = "custom_code",
            label = "疯狂敲键盘",
            englishLabel = "疯狂敲键盘",
            customFile = "code.png",
            sceneHint = "加班 赶需求",
            group = "工作 日常",
        )

        val index = StickerCatalogIndex.build(AlieStickers.builtIn + listOf(catSleep, slacking, workMode))

        // 即使贴纸 label 和 sceneHint 都不含「猫猫」，输入分组名也能直接召回
        assertEquals(listOf("custom_cat_nap"), index.suggest("猫猫").map { it.id })
        assertTrue("custom_cat_nap" in index.suggest("发个猫猫").map { it.id })

        // 摸鱼分组召回
        assertEquals(listOf("custom_tea"), index.suggest("摸鱼").map { it.id })
        assertTrue("custom_tea" in index.suggest("上班想摸鱼了").map { it.id })

        // 多词分组名的子词召回
        assertTrue("custom_code" in index.suggest("工作").map { it.id })

        // 按自制 label 精确 / 包含召回
        assertEquals("custom_tea", index.suggest("续命美式").first().id)
        assertTrue("custom_tea" in index.suggest("来杯续命美式").map { it.id })

        // 按 sceneHint 召回
        assertTrue("custom_cat_nap" in index.suggest("想摆烂了").map { it.id })
        assertTrue("custom_code" in index.suggest("今晚要加班").map { it.id })

        // 排序优先级：精确标签 > 精确分组 > sceneHint
        val exactLabelSticker = AlieSticker("custom_a", "探险", "探险", customFile = "a.png")
        val exactGroupSticker = AlieSticker("custom_b", "背包客", "背包客", customFile = "b.png", group = "探险")
        val sceneHintSticker = AlieSticker("custom_c", "指南针", "指南针", customFile = "c.png", sceneHint = "探险 露营")
        val rankIndex = StickerCatalogIndex.build(listOf(sceneHintSticker, exactGroupSticker, exactLabelSticker))
        assertEquals(
            listOf("custom_a", "custom_b", "custom_c"),
            rankIndex.suggest("探险").map { it.id },
        )
    }

    // ── 6. recentRank 打破同分平局 ───────────────────────────────────────

    @Test
    fun suggestBreaksTiesByPreBuiltRecentRank() {
        val m1 = AlieSticker("custom_m1", "发呆一", "发呆一", customFile = "m1.png", group = "摸鱼")
        val m2 = AlieSticker("custom_m2", "发呆二", "发呆二", customFile = "m2.png", group = "摸鱼")
        val m3 = AlieSticker("custom_m3", "发呆三", "发呆三", customFile = "m3.png", group = "摸鱼")
        val index = StickerCatalogIndex.build(listOf(m1, m2, m3))

        // 无最近记录时按目录顺序
        assertEquals(listOf("custom_m1", "custom_m2", "custom_m3"), index.suggest("摸鱼").map { it.id })

        // 传入 pre-built recentRank（重复 ID 保留最靠前位次）
        val recentRank = buildRecentRank(listOf("custom_m3", "custom_m2", "custom_m3"))
        assertEquals(0, recentRank["custom_m3"])
        assertEquals(1, recentRank["custom_m2"])
        assertEquals(listOf("custom_m3", "custom_m2", "custom_m1"), index.suggest("摸鱼", recentRank = recentRank).map { it.id })
    }

    // ── 7. 15 字（含 Emoji 代理对）边界校验 ──────────────────────────────

    @Test
    fun suggestEnforcesFifteenCodePointLimitIncludingEmojis() {
        val index = StickerCatalogIndex.build(AlieStickers.builtIn)

        assertTrue(index.suggest("").isEmpty())
        assertTrue(index.suggest("   ").isEmpty())

        // 恰好 15 个汉字：允许联想
        val exact15Zh = "今天真是太棒了我要抱抱你呀呀呀"
        assertEquals(15, exact15Zh.codePointCount(0, exact15Zh.length))
        assertTrue("alie_hug" in index.suggest(exact15Zh).map { it.id })

        // 16 个汉字：拒绝联想
        val over16Zh = exact15Zh + "！"
        assertEquals(16, over16Zh.codePointCount(0, over16Zh.length))
        assertTrue(index.suggest(over16Zh).isEmpty())

        // 含 Emoji 代理对：13 个 emoji + "抱抱" = 15 code points（虽然 length = 28）→ 必须允许！
        val exact15Emoji = "😀".repeat(13) + "抱抱"
        assertEquals(15, exact15Emoji.codePointCount(0, exact15Emoji.length))
        assertTrue("alie_hug" in index.suggest(exact15Emoji).map { it.id })

        // 14 个 emoji + "抱抱" = 16 code points → 必须拒绝！
        val over16Emoji = "😀".repeat(14) + "抱抱"
        assertEquals(16, over16Emoji.codePointCount(0, over16Emoji.length))
        assertTrue(index.suggest(over16Emoji).isEmpty())
    }

    // ── 8. 大规模自制贴纸集（100 张 × 15 分组）准确度与截断 ──────────────

    @Test
    fun largeCustomCatalogAcrossFifteenGroupsPartitionsAndSuggestsCleanly() {
        val groups = (1..15).map { "主题组$it" }
        val custom = (0 until 100).map { i ->
            val groupName = groups[i % groups.size]
            AlieSticker(
                id = "custom_bulk_$i",
                label = "编号贴纸$i",
                englishLabel = "Sticker$i",
                customFile = "bulk_$i.png",
                sceneHint = "场景${i % 10} 专属关键词$i",
                group = groupName,
            )
        }

        val index = StickerCatalogIndex.build(AlieStickers.builtIn + custom)

        assertEquals(AlieStickers.builtIn, index.builtIn)
        assertEquals(100, index.customAll.size)

        // 验证每个分组 O(1) 分区数量与内容完全一致
        for (g in groups) {
            val expected = custom.filter { it.group == g }
            assertEquals(expected, index.stickersForGroup(g))
        }

        // 输入特定分组名「主题组7」，结果全部来自该分组且按 maxResults 截断
        val group7Hits = index.suggest("主题组7", maxResults = 6)
        assertEquals(6, group7Hits.size)
        assertTrue(group7Hits.all { it.group == "主题组7" })

        // 数字边界校验：「主题组12」不应误召回「主题组1」
        val group12Hits = index.suggest("主题组12", maxResults = 6)
        assertEquals(6, group12Hits.size)
        assertTrue(group12Hits.all { it.group == "主题组12" })

        // 结合 recentRank 把该组最末一张提升到第一位
        val lastInGroup7 = index.stickersForGroup("主题组7").last()
        val boosted = index.suggest("主题组7", recentRank = buildRecentRank(listOf(lastInGroup7.id)), maxResults = 6)
        assertEquals(lastInGroup7.id, boosted.first().id)

        // 输入单张专属 sceneHint 精确召回该贴纸
        val uniqueHits = index.suggest("专属关键词83")
        assertEquals(listOf("custom_bulk_83"), uniqueHits.map { it.id })

        // 内置贴纸在 100 张自制贴纸存在时仍保持首位精确命中
        assertEquals("alie_sleepy", index.suggest("晚安").first().id)
    }
}
