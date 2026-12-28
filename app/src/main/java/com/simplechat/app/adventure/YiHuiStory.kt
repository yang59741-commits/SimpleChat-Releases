package com.simplechat.app.adventure

internal val AdventureBlueprint.isYiHui: Boolean get() = builtIn && id == YiHuiStory.ID

internal data class AdventureOption(val text: String, val nodeId: String)
internal data class AdventureChoice(val title: String, val options: List<AdventureOption>)
internal data class YiHuiSuggestions(val title: String, val lines: List<String>)
internal data class YiHuiMoment(val thought: String, val suggestions: YiHuiSuggestions? = null)

/** 书页与演出提示共用故事原稿。场景只由当前分支的完整对话推进。 */
internal object YiHuiStory {
    const val ID = "builtin_yi_hui"
    const val GIFT = "把珍藏的中奖瓶盖送给荟"
    const val WISH = "如果我们重新认识一次，荟还会喜欢上我吗？"
    const val VOICE = "情感伊始，回忆之初。"

    val blueprint = AdventureBlueprint(
        id = ID,
        genre = AdventureGenre.HEALING,
        genreLabel = "入书奇遇",
        title = "回忆",
        hook = "如果我们重新认识一次，你还会喜欢上我吗？",
        background = "你和同行的人翻开《回忆》，被卷进了书页。书里，兽人伊和荟从一瓶中奖的气泡水开始，在小溪边成为恋人。" +
            "你扮演伊，同行的人扮演荟。新年的山顶，伊对着流星许了一个愿望。等他再睁开眼，日历往回翻了三天，荟看他的眼神却像在看一个陌生人。",
        goal = "陪荟走过这三天，在下一场流星雨里找到答案。",
        firstStepExample = "一起看看这本书吧。",
        scenes = listOf("山顶寺庙", "咖啡厅", "小溪边", "家里的书架", "第二场流星雨"),
        nodes = listOf(
            AdventureNodeDef("opening", AdventureNodeKind.OPENING, "翻开《回忆》", "从书外走进伊和荟的故事。"),
            AdventureNodeDef("explore", AdventureNodeKind.EXPLORE, "第一天的咖啡厅", "时间倒退三天，荟已经认不出伊。", listOf("opening")),
            AdventureNodeDef("branch_a", AdventureNodeKind.BRANCH, "讲起从前", "伊说起从前常来这里的日子。", listOf("explore")),
            AdventureNodeDef("branch_b", AdventureNodeKind.BRANCH, "听听现在", "伊想听听今天的荟怎么想。", listOf("explore")),
            AdventureNodeDef("core_event", AdventureNodeKind.CORE_EVENT, "第二场流星雨", "溪边的告白、书架上的瓶盖，都没唤回记忆。荟却又一次约伊上山。", listOf("branch_a", "branch_b")),
            AdventureNodeDef("ending_a", AdventureNodeKind.ENDING, "欠你一瓶气泡水", "荟想起了中奖的约定。在记起从前之前，他就已经又一次喜欢上了伊。", listOf("core_event")),
            AdventureNodeDef("ending_hidden", AdventureNodeKind.ENDING, "书页之外", "荟叫出了书外的称呼。纸上的字褪去，一起读书的两个人认出了彼此。", listOf("core_event"), isHidden = true),
        ),
        homeTitle = "合上《回忆》以后",
        ticketFooter = "第二次约你看流星雨时，我还没想起那瓶气泡水。",
        spineColorHex = 0xFFB4CADC,
        coverArtId = "yi_hui",
        builtIn = true,
    )

    val rewindPage = """
        旁白：我还牵着荟的手。那句「我爱你」说给了他，闭上眼许的愿，只有我自己知道。
        旁白：可就在那一刻，我心里竟响起了一个声音。
        旁白：「$VOICE」
        旁白：一阵天旋地转。我下意识握紧手，攥住的却是自家的被角。窗外天已经亮了。
        旁白：我把手机上的日期看了好几遍。荟约我去看流星雨的那一晚……分明刚刚才过去，怎么又隔着整整三天？
        旁白：我赶去找荟。远远看见他时，我才松了口气。可他迎面走来，目光从我脸上掠过，就像看着一个陌生人。
    """.trimIndent()

    val reunion = YiHuiMoment(
        "他连我也不记得了吗？可我连他告白那天的水声都记得。要是带他回到我们一起去过的地方，他会不会也想起一点什么？",
    )
    val familiarPlace = YiHuiMoment(
        "「$VOICE」那声音又在我心里响了一遍。只靠我说，他想不起来。要是再坐到我们常去的那扇窗边呢？",
        YiHuiSuggestions("熟悉的地方", listOf("“荟，陪我去街角那家咖啡厅坐坐，好吗？”")),
    )
    val creek = YiHuiMoment(
        "同一张桌子，同一扇窗。他看我的眼神还是和从前不一样。\n" +
            "「情感伊始」……我们是从哪一天开始做恋人的？我忽然想起了水声。那年在小溪边，先说喜欢我的人，是荟。",
        YiHuiSuggestions("明天去哪里", listOf("“明天陪我去一趟小溪边吧。我想让你看看那个地方。”")),
    )
    val comfort = YiHuiMoment(
        "刚才有一瞬间，我真以为他想起来了。可他只是见不得我难过。\n" +
            "如果连这条小溪都唤不回他，那我们第一次一起去过的那些地方呢？总还有哪里是我漏掉的吧。",
    )
    val bottle = YiHuiMoment(
        "昨晚翻来覆去想的都是那句话。开始，开始……我怎么总想着告白那天？\n" +
            "书架上那枚瓶盖，背面还印着「再来一瓶」。喜欢上荟这件事，明明比那条小溪还要早啊。",
    )
    val invitation = YiHuiMoment(
        "他还没想起那瓶气泡水。可这句话，连问我时的神情，都和那晚一模一样。\n" +
            "我一直想知道，重新认识一次，他还会不会喜欢我。原来在他又一次约我上山的时候，我就已经听到了答案。",
        YiHuiSuggestions("今晚的流星雨", listOf("“好啊，荟。我们一起去山顶的寺庙吧。”")),
    )

    // 旧版已经落座的书签没有随回复生成的两条台词，保留当时可选的分支。
    val cafe = AdventureChoice(
        "咖啡厅 · 窗边的老位置",
        listOf(
            AdventureOption("“荟，想听听我们以前来这里时的事吗？”", "branch_a"),
            AdventureOption("“荟，先说说你现在怎么想吧。”", "branch_b"),
        ),
    )

    fun summit(memory: YiHuiMemory): AdventureChoice? {
        val recognition = memory.line ?: return null
        return AdventureChoice(
            "流星划过之前",
            listOf(AdventureOption(GIFT, "ending_a"), AdventureOption(recognition, "ending_hidden")),
        )
    }

    /** 让开场及之后的每次演出都能读到前因后果。这里不放真实的书外经历。 */
    val story = """
        《回忆》是两人一起读的书。同行者先在读，伊和荟是翻入书页后才有的身份。
        那一页上写着「如果我们重新认识一次……」。一枚硬币大小的圆书签从书脊滚出来，纸页竟把两个人一起卷了进去。

        序章是两人共同的旧回忆，只在翻页时用简短旁白带过。高中体育课后，两个兽人伊和荟因一瓶中奖的气泡水相识。
        两人互生情愫。伊答应分荟一瓶，留下了那枚印着「再来一瓶」的瓶盖。后来在小溪边，是荟向伊告白，两人成了恋人。伊还欠荟那瓶气泡水。

        书中第一幕是成为恋人后的第一个新年。荟约伊到山顶寺庙看流星雨。空气清冽，视野开阔，荟果然很会挑地方。此时两个人都记得从前。
        第一场流星雨划过天边，伊牵着荟的手说「我爱你」，闭上眼，默默许下心愿「$WISH」
        只有伊听见心底那个声音「$VOICE」一阵眩晕，再睁眼，他在自己家中，时间倒退到流星雨的三天前。
        重逢时，伊仍记得他们相爱，荟却已经认不出伊。

        第一天，伊不相信荟忘了自己。那句提示让他想试试熟悉的地方能否唤回记忆，先想到他们常去的咖啡厅。窗边那张桌只够放两杯咖啡。
        可以说起以往挤在窗边的日子，也可以先听听眼前的荟怎么想。无论哪条路，荟没有想起过去，
        但今天相处中的某个细节打动了他，让他想明天再见到伊。
        伊琢磨「情感伊始」，以为说的是成为恋人的地方。第二天回到小溪边，溪水依旧，当初荟先说喜欢，如今换伊向荟告白。
        荟诧异又迟疑，「我们才相处没有多久，我不想要这么早就……」伊失落又害怕。荟像从前那样安慰伊，伊一度以为他恢复了。
        荟摇头，他也不明白为什么看到伊难过，自己也跟着难过。两人又走过几处第一次一起去过的地方，荟依然想不起来。

        第三天，伊因为琢磨那句话熬到深夜，早上赖了床。瞥见书架上那枚旧瓶盖，才想到「开始」或许是比溪边告白更早的相识。
        荟看了也没认出它。伊快绝望时，荟主动抱住他，相信若他们真的曾是恋人，这一次也一定会走到一起。
        荟约伊去山顶寺庙看今晚的流星雨，说不定许个愿明天就实现了。两次邀请来自同一个人，
        第二次他还没想起从前，已经凭自己的心再次走向伊。愿望在这一刻就有了答案。
        第三天夜里，两人再到山顶等第二场流星雨。荟听伊讲以前的甜蜜往事，听自己那时有多可爱。等到流星再次划过，瓶盖还在伊手里。白天是展示，此时才有送出的意义。

        原著结局：伊将珍藏的瓶盖送给荟，希望这份最初的见证能唤回回忆。伊闭眼许愿，还没睁眼就被荟从身后抱住。
        荟笑中带泪地讨那瓶还欠着的气泡水，回答伊最初的愿望，「肯定啊，你还是那个伊，我还是那个荟。」
        书外结局：若伊在山顶说出属于两位读者的真实线索，荟先认出这件事，才发现当时对方并不叫伊。
        书外的称呼和身份随相认回来，字迹一点点褪去，两人又看见手边摊着的书。
    """.trimIndent()
}
