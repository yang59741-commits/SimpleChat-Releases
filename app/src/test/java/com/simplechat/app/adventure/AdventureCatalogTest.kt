package com.simplechat.app.adventure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureCatalogTest {

    @Test
    fun oldIdsAndGenresRemainResolvableOnlyForExistingRuns() {
        val stories = AdventureLegacyStories.stories
        assertEquals(11, stories.size)
        for (old in stories) {
            assertEquals(old, AdventureCatalog.builtInById(old.id))
            assertTrue(AdventureCatalog.builtInStories.none { it.id == old.id })
        }

        val expectedBrainHoleGenres = setOf(
            AdventureGenre.ZOMBIE,
            AdventureGenre.APOCALYPSE,
            AdventureGenre.SPACE,
            AdventureGenre.COMEDY,
            AdventureGenre.HORROR,
            AdventureGenre.MYSTERY,
            AdventureGenre.FUNNY,
            AdventureGenre.SCIFI,
            AdventureGenre.HEALING,
            AdventureGenre.ABSURD,
        )
        val presentGenres = stories.map { it.genre }.toSet()
        for (genre in expectedBrainHoleGenres) {
            assertTrue("Missing built-in genre: $genre", genre in presentGenres)
        }

        val classic = AdventureCatalog.builtInById(AdventureBlueprint.LEGACY_CLOUD_ID)
        assertNotNull("Classic cloud train story must exist", classic)
        assertEquals(AdventureCatalog.legacyCloudStory(), classic)
        assertEquals(AdventureGenre.CLASSIC, classic!!.genre)
        assertNull(AdventureCatalog.builtInById("non_existent_story_id"))
    }

    @Test
    fun onlyTheNewBookAppearsInTheBuiltInCatalog() {
        val stories = AdventureCatalog.builtInStories
        assertEquals("builtin_yi_hui", stories.single().id)
        assertEquals("回忆", stories.single().title)

        val ids = (stories + AdventureLegacyStories.stories).map { it.id }
        assertEquals("Built-in story IDs must be unique", ids.size, ids.distinct().size)

        for (story in stories) {
            assertTrue("Built-in flag should be true for ${story.id}", story.builtIn)
            assertTrue("ID must be non-blank", story.id.isNotBlank())
            assertTrue("Title must be non-blank for ${story.id}", story.title.isNotBlank())
            assertTrue("Hook must be non-blank for ${story.id}", story.hook.isNotBlank())
            assertTrue("Goal must be non-blank for ${story.id}", story.goal.isNotBlank())
            assertTrue("First step example must be non-blank for ${story.id}", story.firstStepExample.isNotBlank())
            assertTrue("Home title must be non-blank for ${story.id}", story.homeTitle.isNotBlank())
            assertTrue("Ticket footer must be non-blank for ${story.id}", story.ticketFooter.isNotBlank())
            assertFalse("Built-in coverArtId should be set for ${story.id}", story.coverArtId.isNullOrBlank())
            assertEquals(story, AdventureCatalog.builtInById(story.id))
        }
    }

    @Test
    fun allBuiltInStoriesObeyScaleAndDiamondGraphContract() {
        for (story in AdventureCatalog.builtInStories) {
            val tag = "${story.id} (${story.title})"

            assertTrue(
                "$tag background length ${story.background.length} must be in 100..300",
                story.background.length in 100..300,
            )
            assertTrue(
                "$tag npcs.size=${story.npcs.size} must be in 0..3",
                story.npcs.size in 0..3,
            )
            for (npc in story.npcs) {
                assertTrue("$tag NPC name must be non-blank", npc.name.isNotBlank())
                assertTrue(
                    "$tag NPC name '${npc.name}' length ${npc.name.length} must be <= 6",
                    npc.name.length <= 6,
                )
                assertTrue("$tag NPC role for '${npc.name}' must be non-blank", npc.role.isNotBlank())
            }

            assertTrue(
                "$tag scenes.size=${story.scenes.size} must be in 2..5",
                story.scenes.size in 2..5,
            )
            assertTrue("$tag scenes must all be non-blank", story.scenes.all { it.isNotBlank() })
            assertEquals("$tag default turn budget", AdventureBlueprint.DEFAULT_TURNS, story.turns)

            val nodeIds = story.nodes.map { it.id }
            assertEquals("$tag node IDs must be unique", nodeIds.size, nodeIds.distinct().size)
            val nodeIdSet = nodeIds.toSet()

            for (node in story.nodes) {
                assertTrue("$tag node id must be non-blank", node.id.isNotBlank())
                assertTrue("$tag node ${node.id} title must be non-blank", node.title.isNotBlank())
                assertTrue("$tag node ${node.id} summary must be non-blank", node.summary.isNotBlank())
                for (parentId in node.parentIds) {
                    assertTrue(
                        "$tag node ${node.id} parentId '$parentId' must exist in $nodeIdSet",
                        parentId in nodeIdSet,
                    )
                    assertFalse(
                        "$tag node ${node.id} must not reference itself",
                        parentId == node.id,
                    )
                }
            }

            val openings = story.nodes.filter { it.kind == AdventureNodeKind.OPENING }
            val explores = story.nodes.filter { it.kind == AdventureNodeKind.EXPLORE }
            val branches = story.nodes.filter { it.kind == AdventureNodeKind.BRANCH }
            val coreEvents = story.nodes.filter { it.kind == AdventureNodeKind.CORE_EVENT }
            val endings = story.nodes.filter { it.kind == AdventureNodeKind.ENDING }

            assertEquals("$tag must have exactly 1 OPENING node", 1, openings.size)
            assertEquals("$tag must have exactly 1 EXPLORE node", 1, explores.size)
            assertTrue("$tag must have 2..3 BRANCH nodes, got ${branches.size}", branches.size in 2..3)
            assertEquals("$tag must have exactly 1 CORE_EVENT node", 1, coreEvents.size)
            assertTrue("$tag must have 2..4 ENDING nodes, got ${endings.size}", endings.size in 2..4)
            assertTrue(
                "$tag must have at least 1 hidden ending",
                endings.any { it.isHidden },
            )

            val opening = openings.single()
            val explore = explores.single()
            val coreEvent = coreEvents.single()

            assertTrue("$tag opening should have no parents", opening.parentIds.isEmpty())
            assertTrue("$tag explore should link to opening", opening.id in explore.parentIds)
            for (branch in branches) {
                assertTrue("$tag branch ${branch.id} should link to explore", explore.id in branch.parentIds)
            }
            for (branch in branches) {
                assertTrue(
                    "$tag core event should converge branch ${branch.id}",
                    branch.id in coreEvent.parentIds,
                )
            }
            for (ending in endings) {
                assertTrue("$tag ending ${ending.id} should link to core event", coreEvent.id in ending.parentIds)
            }

            assertEquals(opening, story.openingNode())
            assertEquals(explore, story.exploreNode())
            assertEquals(branches, story.branchNodes())
            assertEquals(coreEvent, story.coreEventNode())
            assertEquals(endings, story.endingNodes())
            assertEquals(coreEvent, story.nodeById(coreEvent.id))
        }
    }

    @Test
    fun exportJsonAndParseImportedRoundtripPreservesFieldsAndMarksCustom() {
        val builtIn = AdventureCatalog.builtInStories.single()
        val exportedBuiltIn = AdventureCatalog.exportJson(builtIn)
        val reimportedBuiltIn = AdventureCatalog.parseImported(exportedBuiltIn)

        assertEquals(1, reimportedBuiltIn.size)
        val imported = reimportedBuiltIn.single()
        assertFalse(imported.builtIn)
        assertNull(imported.coverArtId)
        assertNull(imported.customCoverFile)
        assertTrue(
            "Re-importing a built-in story should allocate a custom ID to avoid collision",
            imported.id.startsWith("custom_"),
        )
        assertTrue(imported.createdAt > 0L)
        assertEquals(builtIn.genre, imported.genre)
        assertEquals(builtIn.genreLabel, imported.genreLabel)
        assertEquals(builtIn.title, imported.title)
        assertEquals(builtIn.hook, imported.hook)
        assertEquals(builtIn.background, imported.background)
        assertEquals(builtIn.goal, imported.goal)
        assertEquals(builtIn.firstStepExample, imported.firstStepExample)
        assertEquals(builtIn.npcs, imported.npcs)
        assertEquals(builtIn.scenes, imported.scenes)
        assertEquals(builtIn.nodes, imported.nodes)
        assertEquals(builtIn.turns, imported.turns)
        assertEquals(builtIn.estimatedMinutes, imported.estimatedMinutes)
        assertEquals(builtIn.homeTitle, imported.homeTitle)
        assertEquals(builtIn.ticketFooter, imported.ticketFooter)
        assertEquals(builtIn.spineColorHex, imported.spineColorHex)

        val customOriginal = AdventureBlueprint(
            id = "my_custom_story_42",
            genre = AdventureGenre.MYSTERY,
            genreLabel = "悬疑",
            title = "凌晨三点的旧书店",
            hook = "每到凌晨三点，书架最底层都会多出一本写着你们名字的新书。",
            background = "暴雨把你们困在了老街转角那家二十四小时旧书店里。店里没有店员，只有一台嗡嗡作响的旧电扇。凌晨三点钟声刚过，书架底层凭空多出一本墨迹未干的精装书，扉页上赫然印着你们两人的名字和今晚的日期。",
            goal = "在天亮书店重新开门前，弄清这本神秘新书的来历。",
            firstStepExample = "“翻开第一页看看，里面写的怎么和刚才一模一样？”",
            npcs = listOf(AdventureNpc("老周", "总在门口打盹的守夜猫主人")),
            scenes = listOf("旧书店正厅", "二楼阁楼阅览室"),
            nodes = AdventureBlueprint.defaultDiamondNodes("凌晨三点的旧书店"),
            turns = 14,
            homeTitle = "从旧书店回来以后",
            ticketFooter = "书签还夹在最后一页。",
            spineColorHex = 0xFFD9C7B8,
            builtIn = false,
            createdAt = 123456789L,
        )
        val reimportedCustom = AdventureCatalog.parseImported(AdventureCatalog.exportJson(customOriginal)).single()
        assertEquals("my_custom_story_42", reimportedCustom.id)
        assertFalse(reimportedCustom.builtIn)
        assertEquals(customOriginal.title, reimportedCustom.title)
        assertEquals(customOriginal.background, reimportedCustom.background)
        assertEquals(customOriginal.npcs, reimportedCustom.npcs)
        assertEquals(customOriginal.scenes, reimportedCustom.scenes)
        assertEquals(customOriginal.nodes, reimportedCustom.nodes)
        assertEquals(customOriginal.turns, reimportedCustom.turns)
        assertEquals(customOriginal.homeTitle, reimportedCustom.homeTitle)
        assertEquals(customOriginal.ticketFooter, reimportedCustom.ticketFooter)
        assertEquals(123456789L, reimportedCustom.createdAt)

        val sampleParsed = AdventureCatalog.parseImported(AdventureCatalog.sampleTemplateJson())
        assertEquals(1, sampleParsed.size)
        assertFalse(sampleParsed.single().builtIn)
    }

    @Test
    fun parseImportedSupportsSingleJsonArrayFencedJsonAndMarkdown() {
        val storyA = AdventureCatalog.builtInById("builtin_space_third")!!
        val storyB = AdventureCatalog.builtInById("builtin_comedy_hero")!!

        // 1. Single JSON object
        val singleJson = AdventureCatalog.exportJson(storyA)
        val fromSingle = AdventureCatalog.parseImported(singleJson)
        assertEquals(1, fromSingle.size)
        assertEquals(storyA.title, fromSingle.single().title)
        assertFalse(fromSingle.single().builtIn)

        // 2. JSON array
        val arrayJson = "[\n${AdventureCatalog.exportJson(storyA)},\n${AdventureCatalog.exportJson(storyB)}\n]"
        val fromArray = AdventureCatalog.parseImported(arrayJson)
        assertEquals(2, fromArray.size)
        assertEquals(listOf(storyA.title, storyB.title), fromArray.map { it.title })
        assertTrue(fromArray.none { it.builtIn })

        // 3. Fenced ```json block
        val fencedJson = "```json\n$singleJson\n```"
        val fromFenced = AdventureCatalog.parseImported(fencedJson)
        assertEquals(1, fromFenced.size)
        assertEquals(storyA.title, fromFenced.single().title)
        assertFalse(fromFenced.single().builtIn)

        // 4. Structured Markdown
        val markdown = """
            ```markdown
            标题：《午夜无人公交》
            题材：悬疑
            脑洞：末班无人公交会把乘客送回十年前的一条老街。
            背景：
            加班后你们赶上了最后一班夜间公交，车上空无一人，报站器却突然报出十年前早已拆除的旧站名。
            车窗外路灯变成了温暖的橘黄色，售票箱里掉出两张手写日期的旧车票。
            目标：在公交绕完环线前查清旧车票的秘密，决定要不要在旧站下车。
            NPC：
            - 老陈：戴着旧帽子的夜班调度员
            - 小林：拿着胶片相机的神秘乘客
            场景：夜班公交车厢、旧站台候车亭、巷口亮灯的小卖部
            分支：
            - 分支 A · 找调度员核对班次：顺着车厢前的班次表去问老陈
            - 分支 B · 跟着小林下车查探：在旧站台下车寻找相片里的老街角
            核心事件：最后一班回程铃：午夜零点的回程铃响起，车门只再开最后三分钟。
            结局：
            - 结局 A · 准点回到今夜：握着旧车票跳上回程车，迎着微风回到熟悉街头。
            - 结局 B · 慢逛十年前的夜市：多留一刻看完老街烟火，再沿着天桥走回当下。
            - 隐藏结局 · 留给过去的纸条：若把善意提醒塞进候车亭邮箱，十年后的街角多了一句温暖回信。
            ```
        """.trimIndent()

        val fromMarkdown = AdventureCatalog.parseImported(markdown)
        assertEquals(1, fromMarkdown.size)
        val mdStory = fromMarkdown.single()
        assertFalse(mdStory.builtIn)
        assertEquals("午夜无人公交", mdStory.title)
        assertEquals(AdventureGenre.MYSTERY, mdStory.genre)
        assertEquals("悬疑", mdStory.genreLabel)
        assertTrue(mdStory.background.contains("夜间公交"))
        assertTrue(mdStory.background.contains("旧车票"))
        assertEquals("末班无人公交会把乘客送回十年前的一条老街。", mdStory.hook)
        assertEquals(2, mdStory.npcs.size)
        assertEquals("老陈", mdStory.npcs[0].name)
        assertEquals("小林", mdStory.npcs[1].name)
        assertEquals(listOf("夜班公交车厢", "旧站台候车亭", "巷口亮灯的小卖部"), mdStory.scenes)

        assertNotNull(mdStory.openingNode())
        assertNotNull(mdStory.exploreNode())
        assertEquals(2, mdStory.branchNodes().size)
        assertEquals("最后一班回程铃", mdStory.coreEventNode()?.title)
        assertEquals(listOf("branch_a", "branch_b"), mdStory.coreEventNode()?.parentIds)
        assertEquals(3, mdStory.endingNodes().size)
        val hiddenEnding = mdStory.endingNodes().firstOrNull { it.isHidden }
        assertNotNull("Markdown hidden ending should be marked isHidden=true", hiddenEnding)
        assertEquals("ending_hidden", hiddenEnding!!.id)

        val mdNodeIds = mdStory.nodes.map { it.id }.toSet()
        for (node in mdStory.nodes) {
            assertTrue(node.parentIds.all { it in mdNodeIds })
        }
    }

    @Test
    fun parseImportedRejectsInvalidAndIncompleteInputsCleanly() {
        assertTrue(AdventureCatalog.parseImported("").isEmpty())
        assertTrue(AdventureCatalog.parseImported("   \n\t  ").isEmpty())
        assertTrue(AdventureCatalog.parseImported("今天天气不错，随便聊聊晚饭吃什么。").isEmpty())
        assertTrue(AdventureCatalog.parseImported("{not valid json").isEmpty())
        assertTrue(AdventureCatalog.parseImported("[1, 2, 3]").isEmpty())
        assertTrue(AdventureCatalog.parseImported("""{"title":"只有标题没有背景"}""").isEmpty())
        assertTrue(AdventureCatalog.parseImported("""{"background":"只有背景没有标题"}""").isEmpty())
        assertTrue(AdventureCatalog.parseImported("# 只有标题\n题材：科幻").isEmpty())
    }

    @Test
    fun explicitNodeGraphsMustBeConnectedAndUseUniqueRecognizableIds() {
        val base = AdventureCatalog.legacyCloudStory()
        val start = base.openingNode()!!
        val end = base.endingNodes().first().copy(parentIds = listOf(start.id))
        val branch = base.branchNodes().first().copy(parentIds = listOf(start.id))
        for (nodes in listOf(
            listOf(end),
            listOf(start, end.copy(id = "终点")),
            listOf(start, end, end.copy(id = end.id.uppercase())),
            listOf(start, end.copy(parentIds = listOf("unknown"))),
            listOf(start, end.copy(parentIds = emptyList())),
            listOf(start, branch.copy(parentIds = listOf(end.id)), end.copy(parentIds = listOf(branch.id))),
            listOf(start, branch, end),
        )) {
            val json = AdventureCatalog.exportJson(base.copy(nodes = nodes))
            assertTrue(AdventureCatalog.parseImported(json).isEmpty())
            assertNull(AdventureCatalog.parseAiGenerated(json))
        }
        val shorthand = """{"title":"小镇","background":"下雨了"}"""
        assertEquals(8, AdventureCatalog.parseImported(shorthand).single().nodes.size)
        for (nodes in listOf("[]", "null", "[{}]", """[{"kind":"UNKNOWN"}]""")) {
            val bad = shorthand.dropLast(1) + ""","nodes":$nodes}"""
            assertTrue(AdventureCatalog.parseImported(bad).isEmpty())
        }
        val minimal = AdventureCatalog.exportJson(base.copy(nodes = listOf(start, end)))
        assertEquals(listOf(start, end), AdventureCatalog.parseImported(minimal).single().nodes)
    }

    @Test
    fun templateAndReservedStoryIdsCannotClaimBuiltInIdentities() {
        val template = AdventureCatalog.sampleTemplateJson()
        assertEquals("", AdventureJson.decodeFromString(AdventureBlueprint.serializer(), template).id)
        for (reserved in listOf(" builtin_zombie_normal ", " classic_cloud_train ", "../story")) {
            val json = AdventureCatalog.exportJson(AdventureCatalog.legacyCloudStory().copy(id = reserved))
            assertTrue(AdventureCatalog.parseImported(json).single().id.startsWith("custom_"))
        }
    }

    @Test
    fun parseAiGeneratedParsesModelJsonAndFallsBackCleanly() {
        val prompt = AdventureCatalog.aiGeneratorSystemPrompt()
        assertTrue(prompt.contains("OPENING"))
        assertTrue(prompt.contains("EXPLORE"))
        assertTrue(prompt.contains("BRANCH"))
        assertTrue(prompt.contains("CORE_EVENT"))
        assertTrue(prompt.contains("ENDING"))

        // Matches the exact schema requested by aiGeneratorSystemPrompt (no "id" field)
        val validAiJson = """
            ```json
            {
              "genreLabel": "科幻",
              "title": "电梯停在负四层",
              "hook": "写字楼电梯多出一个发光的负四层按钮，门开后是一座装满星空的水族馆。",
              "background": "下班后你们踏进空荡荡的写字楼电梯，却发现按键板上多出一枚泛着幽蓝微光的「B4」按钮。好奇按下后，电梯轻晃两秒缓缓停稳，金属门向两侧滑开——眼前根本不是地下车库，而是一条悬浮在星海中的透明玻璃隧道，头顶游过发出风铃声的荧光鲸鱼。",
              "goal": "在写字楼末班供电切换前，弄清负四层星空馆的来历并安全返回一楼。",
              "firstStepExample": "“先挡住电梯门别让它关上——你看头顶游过去的那条鲸鱼尾巴上有门牌号！”",
              "npcs": [
                {"name": "阿陆", "role": "穿着保安服却拿着星图手电的夜班管理员"}
              ],
              "scenes": ["发光的 B4 电梯口", "星海玻璃隧道", "馆长控制台"],
              "nodes": [
                {"id": "opening", "kind": "OPENING", "title": "故事开端", "summary": "误按 B4 按钮踏入星空隧道", "parentIds": [], "isHidden": false, "triggerHint": ""},
                {"id": "explore", "kind": "EXPLORE", "title": "初次探索", "summary": "遇见阿陆并观察荧光鲸鱼", "parentIds": ["opening"], "isHidden": false, "triggerHint": ""},
                {"id": "branch_a", "kind": "BRANCH", "title": "分支 A · 查控制台", "summary": "去查电梯供电记录", "parentIds": ["explore"], "isHidden": false, "triggerHint": "查控制台"},
                {"id": "branch_b", "kind": "BRANCH", "title": "分支 B · 追荧光鲸", "summary": "跟着荧光鲸游向隧道深处", "parentIds": ["explore"], "isHidden": false, "triggerHint": "追荧光鲸"},
                {"id": "core_event", "kind": "CORE_EVENT", "title": "核心事件 · 零点切电", "summary": "隧道灯光闪烁，电梯准备返航", "parentIds": ["branch_a", "branch_b"], "isHidden": false, "triggerHint": ""},
                {"id": "ending_a", "kind": "ENDING", "title": "结局 A · 准点回大厅", "summary": "赶在切电前乘电梯回到一楼大堂", "parentIds": ["core_event"], "isHidden": false, "triggerHint": ""},
                {"id": "ending_b", "kind": "ENDING", "title": "结局 B · 星空纪念票", "summary": "阿陆赠予两张可以再次按亮 B4 的星光卡片", "parentIds": ["core_event"], "isHidden": false, "triggerHint": ""},
                {"id": "ending_hidden", "kind": "ENDING", "title": "隐藏结局 · 鲸歌护航", "summary": "因轻声回应鲸歌而收到星尘钥匙扣", "parentIds": ["core_event"], "isHidden": true, "triggerHint": "温柔回应荧光鲸"}
              ],
              "homeTitle": "从负四层星空馆回来以后",
              "ticketFooter": "下次加班坐电梯，记得看看按键板最下面。"
            }
            ```
        """.trimIndent()

        val generated = AdventureCatalog.parseAiGenerated(validAiJson)
        assertNotNull("Valid AI JSON output should parse into a blueprint", generated)
        generated!!
        assertFalse(generated.builtIn)
        assertTrue(generated.id.startsWith("custom_"))
        assertEquals(AdventureGenre.SCIFI, generated.genre)
        assertEquals("科幻", generated.genreLabel)
        assertEquals("电梯停在负四层", generated.title)
        assertEquals(1, generated.npcs.size)
        assertEquals("阿陆", generated.npcs.single().name)
        assertEquals(3, generated.scenes.size)
        assertEquals(8, generated.nodes.size)
        assertTrue(generated.endingNodes().any { it.isHidden && it.id == "ending_hidden" })

        assertNull(AdventureCatalog.parseAiGenerated(""))
        assertNull(AdventureCatalog.parseAiGenerated("抱歉，我现在无法生成剧本。"))
        assertNull(AdventureCatalog.parseAiGenerated("""{"title":"缺少背景字段"}"""))
        assertNull(AdventureCatalog.parseAiGenerated("{{{invalid"))
    }

    @Test
    fun resolveForTitleAndMatchGenreHandleBuiltInCustomAndFallback() {
        val custom = AdventureBlueprint(
            id = "custom_cafe",
            genre = AdventureGenre.HEALING,
            title = "雨夜猫咪咖啡馆",
            hook = "雨夜猫咪会替人写信。",
            background = "下着细雨的深夜，你们推开街角猫咪咖啡馆的木门，发现柜台上的橘猫正蘸着墨水在明信片上认真画脚印。",
            goal = "帮橘猫寄出最后一封明信片。",
        )

        assertEquals(
            "builtin_zombie_normal",
            AdventureCatalog.resolveForTitle("最后两个正常人", listOf(custom)).id,
        )
        assertEquals(
            "custom_cafe",
            AdventureCatalog.resolveForTitle("雨夜猫咪咖啡馆", listOf(custom)).id,
        )
        assertEquals(
            AdventureBlueprint.LEGACY_CLOUD_ID,
            AdventureCatalog.resolveForTitle("不存在的书名", listOf(custom)).id,
        )
        assertEquals(
            AdventureBlueprint.LEGACY_CLOUD_ID,
            AdventureCatalog.resolveForTitle(null, listOf(custom)).id,
        )

        assertEquals(AdventureGenre.ZOMBIE, AdventureCatalog.matchGenre("丧尸"))
        assertEquals(AdventureGenre.SPACE, AdventureCatalog.matchGenre("space"))
        assertEquals(AdventureGenre.ABSURD, AdventureCatalog.matchGenre("ABSURD"))
        assertEquals(AdventureGenre.CUSTOM, AdventureCatalog.matchGenre("赛博武侠"))
        assertEquals(AdventureGenre.CUSTOM, AdventureCatalog.matchGenre("  "))
    }
}
